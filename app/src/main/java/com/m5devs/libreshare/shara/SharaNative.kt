package com.m5devs.libreshare.shara

import java.io.File

/**
 * Thin JNI wrapper over the portable shara-core C ABI. The core owns all
 * planning, checksum, retry and progress logic; this file only marshals values.
 */
object SharaNative {

    private val loaded: Unit by lazy { System.loadLibrary("shara_jni") }

    private fun ensureLoaded() {
        loaded
    }

    fun autoTune(
        profile: SharaDeviceProfile,
        preset: SharaPreset,
        custom: SharaConfig? = null,
    ): SharaConfig {
        ensureLoaded()
        val customConfig = custom ?: SharaConfig(
            preset = SharaPreset.CUSTOM,
            concurrency = 4,
            chunkSizeBytes = 4L * 1024L * 1024L,
            bufferSizeBytes = 128L * 1024L,
            verifyChecksums = true,
        )
        val values = nativeAutoTune(
            profile.cpuCores,
            profile.totalRamBytes,
            profile.is64Bit,
            profile.isLowRam,
            profile.apiLevel,
            preset.nativeValue,
            customConfig.concurrency,
            customConfig.chunkSizeBytes,
            customConfig.bufferSizeBytes,
            customConfig.verifyChecksums,
        )
        require(values.size >= 4) { "shara_auto_tune returned an invalid result" }
        return SharaConfig(
            preset = preset,
            concurrency = values[0].toInt(),
            chunkSizeBytes = values[1],
            bufferSizeBytes = values[2],
            verifyChecksums = values[3] != 0L,
        )
    }

    fun planSegments(totalBytes: Long, chunkSizeBytes: Long): List<SharaSegment> {
        ensureLoaded()
        if (totalBytes <= 0L || chunkSizeBytes <= 0L) return emptyList()
        val values = nativePlanSegments(totalBytes, chunkSizeBytes)
        return values.asList().chunked(3).map { segment ->
            SharaSegment(
                index = segment[0].toInt(),
                start = segment[1],
                end = segment[2],
                state = SharaSegmentState.PENDING,
                crc32 = 0L,
                attempts = 0,
            )
        }
    }

    fun crc32(data: ByteArray): Long {
        ensureLoaded()
        return nativeCrc32(data)
    }

    fun sha256Hex(data: ByteArray): String {
        ensureLoaded()
        return nativeSha256Hex(data)
    }

    fun sha256File(file: File): String? {
        ensureLoaded()
        return nativeSha256File(file.absolutePath)
    }

    class Scheduler(
        totalBytes: Long,
        config: SharaConfig,
        completedSegments: List<SharaTransferSegment> = emptyList(),
    ) : SharaScheduler {

        private var handle: Long = 0L

        init {
            ensureLoaded()
            handle = nativeSchedulerCreate(
                totalBytes,
                config.concurrency,
                config.chunkSizeBytes,
                config.bufferSizeBytes,
                config.verifyChecksums,
                completedSegments.flatMap { segment ->
                    listOf(segment.index.toLong(), segment.start, segment.end, segment.crc32)
                }.toLongArray(),
            )
            require(handle != 0L) { "Unable to create shara scheduler" }
        }

        override fun nextSegment(): SharaNextSegment {
            if (handle == 0L) return SharaNextSegment.Done
            val values = nativeSchedulerNext(handle)
            return when {
                values.isEmpty() -> SharaNextSegment.Done
                values[0] == 1L && values.size >= 5 -> SharaNextSegment.Assigned(
                    SharaSegment(
                        index = values[1].toInt(),
                        start = values[2],
                        end = values[3],
                        state = SharaSegmentState.ACTIVE,
                        crc32 = 0L,
                        attempts = values[4].toInt(),
                    ),
                )
                values[0] == 0L -> SharaNextSegment.Wait
                else -> SharaNextSegment.Done
            }
        }

        override fun complete(index: Int, crc32: Long, checksumValid: Boolean): Boolean {
            if (handle == 0L) return false
            return nativeSchedulerComplete(handle, index, crc32, checksumValid)
        }

        override fun fail(index: Int): Boolean {
            if (handle == 0L) return false
            return nativeSchedulerFail(handle, index)
        }

        override fun pause() {
            if (handle != 0L) nativeSchedulerPause(handle)
        }

        override fun resume() {
            if (handle != 0L) nativeSchedulerResume(handle)
        }

        override fun cancel() {
            if (handle != 0L) nativeSchedulerCancel(handle)
        }

        override fun isDone(): Boolean = handle == 0L || nativeSchedulerIsDone(handle)

        override fun progress(): SharaProgress {
            if (handle == 0L) return emptyProgress()
            val values = nativeSchedulerProgress(handle)
            if (values.size < 8) return emptyProgress()
            return SharaProgress(
                bytesTransferred = values[0],
                totalBytes = values[1],
                speedBytesPerSec = values[2],
                etaSeconds = values[3],
                activeStreams = values[4].toInt(),
                completedSegments = values[5].toInt(),
                totalSegments = values[6].toInt(),
                status = SharaTransferStatus.fromNative(values[7].toInt()),
                sha256Hex = nativeSchedulerSha256(handle).orEmpty(),
            )
        }

        override fun setSha256(hex: String) {
            if (handle != 0L) nativeSchedulerSetSha256(handle, hex)
        }

        fun segmentCount(): Int = if (handle == 0L) 0 else nativeSchedulerSegmentCount(handle)

        fun segment(index: Int): SharaSegment? {
            if (handle == 0L) return null
            val values = nativeSchedulerGetSegment(handle, index)
            if (values.size < 6) return null
            return SharaSegment(
                index = values[0].toInt(),
                start = values[1],
                end = values[2],
                state = SharaSegmentState.fromNative(values[3].toInt()),
                crc32 = values[4],
                attempts = values[5].toInt(),
            )
        }

        override fun close() {
            if (handle != 0L) {
                nativeSchedulerDestroy(handle)
                handle = 0L
            }
        }

        private fun emptyProgress(): SharaProgress = SharaProgress(
            bytesTransferred = 0L,
            totalBytes = 0L,
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            activeStreams = 0,
            completedSegments = 0,
            totalSegments = 0,
            status = SharaTransferStatus.FAILED,
            sha256Hex = "",
        )
    }

    private external fun nativeAutoTune(
        cpuCores: Int,
        totalRamBytes: Long,
        is64Bit: Boolean,
        isLowRam: Boolean,
        apiLevel: Int,
        preset: Int,
        customConcurrency: Int,
        customChunkBytes: Long,
        customBufferBytes: Long,
        customVerify: Boolean,
    ): LongArray

    private external fun nativePlanSegments(totalBytes: Long, chunkBytes: Long): LongArray

    private external fun nativeCrc32(data: ByteArray): Long

    private external fun nativeSha256Hex(data: ByteArray): String

    private external fun nativeSha256File(path: String): String?

    private external fun nativeSchedulerCreate(
        totalBytes: Long,
        concurrency: Int,
        chunkBytes: Long,
        bufferBytes: Long,
        verifyChecksums: Boolean,
        completedSegments: LongArray,
    ): Long

    private external fun nativeSchedulerNext(handle: Long): LongArray

    private external fun nativeSchedulerComplete(
        handle: Long,
        index: Int,
        crc32: Long,
        checksumValid: Boolean,
    ): Boolean

    private external fun nativeSchedulerFail(handle: Long, index: Int): Boolean

    private external fun nativeSchedulerPause(handle: Long)

    private external fun nativeSchedulerResume(handle: Long)

    private external fun nativeSchedulerCancel(handle: Long)

    private external fun nativeSchedulerDestroy(handle: Long)

    private external fun nativeSchedulerIsDone(handle: Long): Boolean

    private external fun nativeSchedulerProgress(handle: Long): LongArray

    private external fun nativeSchedulerSha256(handle: Long): String

    private external fun nativeSchedulerSetSha256(handle: Long, sha256Hex: String)

    private external fun nativeSchedulerSegmentCount(handle: Long): Int

    private external fun nativeSchedulerGetSegment(handle: Long, index: Int): LongArray
}
