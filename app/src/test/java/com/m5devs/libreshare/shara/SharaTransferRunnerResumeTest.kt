package com.m5devs.libreshare.shara

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharaTransferRunnerResumeTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun freshRunnerResumesFromSavedStateAndSkipsCompletedSegments() = runBlocking {
        val payload = "abcdefghijklmno".toByteArray()
        val config = SharaConfig(
            preset = SharaPreset.CUSTOM,
            concurrency = 1,
            chunkSizeBytes = 5L,
            bufferSizeBytes = 128L * 1024L,
            verifyChecksums = true,
        )
        val output = File(temporaryFolder.root, "resume.bin")
        output.writeBytes(payload.copyOf(10) + ByteArray(5))
        val sha256 = sha256Hex(payload)
        val store = SharaTransferStateStore(temporaryFolder.root)
        val saved = store.save(
            SharaTransferState(
                transferId = "resume-file",
                sourceUrl = "http://127.0.0.1:8080/api/download/resume-file",
                destinationPath = output.absolutePath,
                totalBytes = payload.size.toLong(),
                chunkSizeBytes = config.chunkSizeBytes,
                verifyChecksums = true,
                expectedSha256 = sha256,
                completedSegments = listOf(
                    SharaTransferSegment(0, 0L, 4L, crc32(payload.copyOfRange(0, 5))),
                    SharaTransferSegment(1, 5L, 9L, crc32(payload.copyOfRange(5, 10))),
                ),
                status = SharaTransferStatus.PAUSED,
                createdAt = 100L,
                updatedAt = 100L,
                remoteSize = payload.size.toLong(),
            ),
        )

        val fetcher = FakeFetcher(payload)
        var seededSegments: List<Int> = emptyList()
        val runner = SharaTransferRunner(
            baseUrl = "http://127.0.0.1:8080",
            downloadId = "resume-file",
            stateStore = store,
            transferId = saved.transferId,
            expectedSha256 = sha256,
        )
        runner.segmentFetcher = fetcher
        runner.checksumProvider = FakeChecksums()
        runner.schedulerFactory = SharaSchedulerFactory { totalBytes, schedulerConfig, completed ->
            seededSegments = completed.map { it.index }
            FakeScheduler(totalBytes, schedulerConfig.chunkSizeBytes, completed)
        }

        val result = runner.resume(store.load(saved.transferId)!!, config)

        assertEquals(listOf(0, 1), seededSegments)
        assertEquals(listOf(2), fetcher.requestedSegments)
        assertEquals(payload.toList(), output.readBytes().toList())
        assertEquals(sha256, result.sha256Hex)
        assertEquals(3, result.chunks)
        assertNull(store.load(saved.transferId))
        assertTrue(!store.stateFile(saved.transferId)!!.exists())
    }

    @Test
    fun persistsCompletedSegmentsAfterFailureThenResumes() = runBlocking {
        val payload = "abcdefghijklmno".toByteArray()
        val config = SharaConfig(
            preset = SharaPreset.CUSTOM,
            concurrency = 1,
            chunkSizeBytes = 5L,
            bufferSizeBytes = 128L * 1024L,
            verifyChecksums = true,
        )
        val output = File(temporaryFolder.root, "partial.bin")
        val sha256 = sha256Hex(payload)
        val store = SharaTransferStateStore(temporaryFolder.root)
        val firstFetcher = FakeFetcher(payload).apply { failOnSegment = 1 }
        val firstRunner = SharaTransferRunner(
            baseUrl = "http://127.0.0.1:8080",
            downloadId = "partial-file",
            stateStore = store,
            expectedSha256 = sha256,
        ).apply {
            segmentFetcher = firstFetcher
            checksumProvider = FakeChecksums()
            schedulerFactory = SharaSchedulerFactory { totalBytes, schedulerConfig, completed ->
                FakeScheduler(totalBytes, schedulerConfig.chunkSizeBytes, completed)
            }
        }

        try {
            firstRunner.download(output, payload.size.toLong(), config)
            throw AssertionError("first transfer should have failed")
        } catch (_: IOException) {
            // Expected: the second segment could not be fetched.
        }

        val partial = store.load("shara-partial-file")
        assertEquals(listOf(0), partial!!.completedSegments.map { it.index })
        assertEquals(SharaTransferStatus.FAILED, partial.status)

        val secondFetcher = FakeFetcher(payload)
        var seeded: List<Int> = emptyList()
        val secondRunner = SharaTransferRunner(
            baseUrl = "http://127.0.0.1:8080",
            downloadId = "partial-file",
            stateStore = store,
            expectedSha256 = sha256,
        ).apply {
            segmentFetcher = secondFetcher
            checksumProvider = FakeChecksums()
            schedulerFactory = SharaSchedulerFactory { totalBytes, schedulerConfig, completed ->
                seeded = completed.map { it.index }
                FakeScheduler(totalBytes, schedulerConfig.chunkSizeBytes, completed)
            }
        }

        val result = secondRunner.resume(store.load("shara-partial-file")!!, config)

        assertEquals(listOf(0), seeded)
        assertEquals(listOf(1, 2), secondFetcher.requestedSegments)
        assertEquals(payload.toList(), output.readBytes().toList())
        assertEquals(sha256, result.sha256Hex)
        assertNull(store.load("shara-partial-file"))
    }

    private class FakeFetcher(private val payload: ByteArray) : SharaSegmentFetcher {
        var failOnSegment: Int? = null
        val requestedSegments = mutableListOf<Int>()

        override fun fetch(segment: SharaSegment): FetchedSegment {
            requestedSegments += segment.index
            if (segment.index == failOnSegment) {
                throw IOException("simulated segment failure")
            }
            return FetchedSegment(
                data = payload.copyOfRange(segment.start.toInt(), segment.end.toInt() + 1),
                expectedCrc = null,
            )
        }
    }

    private class FakeChecksums : SharaChecksumProvider {
        override fun crc32(data: ByteArray): Long = SharaTransferRunnerResumeTest.crc32(data)
        override fun sha256File(file: File): String = sha256Hex(file.readBytes())
    }

    private class FakeScheduler(
        private val totalBytes: Long,
        chunkSizeBytes: Long,
        seeded: List<SharaTransferSegment>,
    ) : SharaScheduler {
        private val segments = (0 until ((totalBytes + chunkSizeBytes - 1) / chunkSizeBytes).toInt())
            .map { index ->
                val start = index * chunkSizeBytes
                SharaSegment(
                    index = index,
                    start = start,
                    end = minOf(start + chunkSizeBytes - 1, totalBytes - 1),
                    state = SharaSegmentState.PENDING,
                    crc32 = 0L,
                    attempts = 0,
                )
            }
        private val completed = seeded.map { it.index }.toMutableSet()
        private val pending = segments.filter { it.index !in completed }.toMutableList()
        private var cursor = 0
        private var sha256 = ""
        private var cancelled = false

        override fun nextSegment(): SharaNextSegment {
            if (cancelled) return SharaNextSegment.Done
            if (cursor >= pending.size) return SharaNextSegment.Done
            return SharaNextSegment.Assigned(pending[cursor++])
        }

        override fun complete(index: Int, crc32: Long, checksumValid: Boolean): Boolean {
            if (!checksumValid || index !in completed) {
                completed += index
                return true
            }
            return false
        }

        override fun fail(index: Int): Boolean = false

        override fun pause() = Unit

        override fun resume() = Unit

        override fun cancel() {
            cancelled = true
        }

        override fun isDone(): Boolean = cursor >= pending.size

        override fun progress(): SharaProgress {
            val bytes = segments.filter { it.index in completed }.sumOf { it.length }
            return SharaProgress(
                bytesTransferred = bytes,
                totalBytes = totalBytes,
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                activeStreams = 0,
                completedSegments = completed.size,
                totalSegments = segments.size,
                status = if (completed.size == segments.size) {
                    SharaTransferStatus.COMPLETED
                } else {
                    SharaTransferStatus.RUNNING
                },
                sha256Hex = sha256,
            )
        }

        override fun setSha256(hex: String) {
            sha256 = hex
        }

        override fun close() = Unit
    }

    private companion object {
        fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

        fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data)
                .joinToString("") { "%02x".format(it) }
    }
}
