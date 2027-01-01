package com.m5devs.libreshare.shara

import com.m5devs.libreshare.transfer.TransferDirection
import com.m5devs.libreshare.transfer.TransferTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

data class SharaTransferResult(
    val bytesTransferred: Long,
    val elapsedMillis: Long,
    val speedBytesPerSec: Long,
    val streams: Int,
    val chunks: Int,
    val sha256Hex: String,
)

internal data class FetchedSegment(
    val data: ByteArray,
    val expectedCrc: Long?,
)

internal data class SharaRemoteMetadata(
    val size: Long?,
    val etag: String?,
)

internal interface SharaSegmentFetcher {
    fun fetch(segment: SharaSegment): FetchedSegment
    fun metadata(): SharaRemoteMetadata? = null
}

internal interface SharaChecksumProvider {
    fun crc32(data: ByteArray): Long
    fun sha256File(file: File): String?
}

private object NativeChecksumProvider : SharaChecksumProvider {
    override fun crc32(data: ByteArray): Long = SharaNative.crc32(data)
    override fun sha256File(file: File): String? = SharaNative.sha256File(file)
}

/**
 * Drives the native Shara scheduler with concurrent HTTP range requests.
 * Segment assignment, retry policy, completion accounting and ETA live in
 * shara-core; this class performs the byte transfer for assigned ranges and
 * persists resumable state when a state store is supplied.
 */
class SharaTransferRunner(
    private val baseUrl: String,
    private val downloadId: String,
    private val authHeaders: Map<String, String> = emptyMap(),
    private val stateStore: SharaTransferStateStore? = null,
    private val transferId: String = "shara-$downloadId",
    private val expectedSha256: String? = null,
    private val expectedRemoteEtag: String? = null,
    private val transferTracker: TransferTracker? = null,
    private val trackingId: String = transferId,
) {

    internal var schedulerFactory: SharaSchedulerFactory = NativeSharaSchedulerFactory
    internal var checksumProvider: SharaChecksumProvider = NativeChecksumProvider
    internal var segmentFetcher: SharaSegmentFetcher =
        SharaHttpSegmentFetcher(baseUrl, downloadId, authHeaders)

    private val sourceUrl: String = "$baseUrl/api/download/$downloadId"
    private val stateLock = Any()

    @Volatile
    private var currentState: SharaTransferState? = null

    @Volatile
    private var activeScheduler: SharaScheduler? = null

    suspend fun download(
        outputFile: File,
        totalBytes: Long,
        config: SharaConfig,
        expectedSha256: String? = this.expectedSha256,
    ): SharaTransferResult = withContext(Dispatchers.IO) {
        require(totalBytes >= 0L) { "totalBytes must not be negative" }
        require(config.concurrency >= 1) { "concurrency must be positive" }
        require(config.chunkSizeBytes >= 1L) { "chunkSizeBytes must be positive" }

        transferTracker?.start(
            trackingId,
            outputFile.name,
            TransferDirection.INCOMING,
            totalBytes,
        )
        val destination = outputFile.absoluteFile
        val metadata = if (stateStore != null) {
            runCatching { segmentFetcher.metadata() }.getOrNull()
        } else {
            null
        }
        val saved = loadCompatibleState(destination, totalBytes, config, expectedSha256, metadata)
        if (saved == null) {
            destination.parentFile?.mkdirs()
            RandomAccessFile(destination, "rw").use { it.setLength(totalBytes) }
        }

        val now = System.currentTimeMillis()
        var state = saved ?: SharaTransferState(
            transferId = transferId,
            sourceUrl = sourceUrl,
            destinationPath = destination.path,
            totalBytes = totalBytes,
            chunkSizeBytes = config.chunkSizeBytes,
            verifyChecksums = config.verifyChecksums,
            expectedSha256 = expectedSha256,
            completedSegments = emptyList(),
            status = SharaTransferStatus.RUNNING,
            createdAt = now,
            updatedAt = now,
            remoteEtag = metadata?.etag,
            remoteSize = metadata?.size,
        )
        state = state.copy(
            expectedSha256 = expectedSha256 ?: state.expectedSha256,
            remoteEtag = metadata?.etag ?: state.remoteEtag,
            remoteSize = metadata?.size ?: state.remoteSize,
            status = SharaTransferStatus.RUNNING,
        )
        state = saveState(state) ?: state
        currentState = state

        val output = RandomAccessFile(destination, "rw")
        val writeLock = Any()
        val scheduler = schedulerFactory.create(totalBytes, config, state.completedSegments)
        activeScheduler = scheduler
        try {
            val startedNanos = System.nanoTime()
            coroutineScope {
                repeat(config.concurrency) {
                    launch {
                        runWorker(scheduler, output, writeLock) { segment, crc32 ->
                            persistSegment(segment, crc32)
                        }
                    }
                }
            }

            val progress = scheduler.progress()
            if (progress.status == SharaTransferStatus.CANCELLED) {
                persistTerminal(SharaTransferStatus.CANCELLED)
                throw CancellationException("Shara transfer cancelled")
            }
            if (progress.status == SharaTransferStatus.FAILED) {
                persistTerminal(SharaTransferStatus.FAILED)
                throw IOException("Shara transfer failed")
            }

            val elapsedMillis = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0L)
            val sha256 = progress.sha256Hex.ifEmpty {
                checksumProvider.sha256File(destination).orEmpty()
            }
            scheduler.setSha256(sha256)
            val expected = expectedSha256 ?: state.expectedSha256
            if (expected != null && !sha256.equals(expected, ignoreCase = true)) {
                persistTerminal(SharaTransferStatus.FAILED)
                throw IOException("Shara SHA-256 verification failed")
            }
            if (config.verifyChecksums && sha256.isEmpty()) {
                persistTerminal(SharaTransferStatus.FAILED)
                throw IOException("Shara could not compute the final SHA-256")
            }

            val speed = if (elapsedMillis > 0L) {
                (progress.bytesTransferred * 1000L) / elapsedMillis
            } else {
                progress.speedBytesPerSec
            }
            val result = SharaTransferResult(
                bytesTransferred = progress.bytesTransferred,
                elapsedMillis = elapsedMillis,
                speedBytesPerSec = speed,
                streams = config.concurrency,
                chunks = progress.totalSegments,
                sha256Hex = sha256,
            )
            stateStore?.discardTransfer(transferId)
            currentState = null
            transferTracker?.complete(
                trackingId,
                crcVerified = config.verifyChecksums && sha256.isNotEmpty(),
            )
            result
        } catch (cancelled: CancellationException) {
            runCatching {
                persistTerminal(
                    if (scheduler.progress().status == SharaTransferStatus.CANCELLED) {
                        SharaTransferStatus.CANCELLED
                    } else {
                        SharaTransferStatus.PAUSED
                    },
                )
            }
            transferTracker?.fail(trackingId, cancelled.message ?: "Transfer cancelled")
            throw cancelled
        } catch (error: Throwable) {
            runCatching { persistTerminal(SharaTransferStatus.FAILED) }
            transferTracker?.fail(trackingId, error.message ?: error.javaClass.simpleName)
            throw error
        } finally {
            output.close()
            scheduler.close()
            activeScheduler = null
        }
    }

    suspend fun resume(state: SharaTransferState, config: SharaConfig): SharaTransferResult =
        download(
            outputFile = File(state.destinationPath),
            totalBytes = state.totalBytes,
            config = config,
            expectedSha256 = state.expectedSha256,
        )

    fun pause() {
        activeScheduler?.pause()
        persistTerminal(SharaTransferStatus.PAUSED)
    }

    fun cancel() {
        activeScheduler?.cancel()
        persistTerminal(SharaTransferStatus.CANCELLED)
    }

    private suspend fun runWorker(
        scheduler: SharaScheduler,
        output: RandomAccessFile,
        writeLock: Any,
        onCompleted: (SharaSegment, Long) -> Unit,
    ) {
        while (true) {
            when (val next = scheduler.nextSegment()) {
                is SharaNextSegment.Assigned -> {
                    val segment = next.segment
                    try {
                        val fetched = segmentFetcher.fetch(segment)
                        if (fetched.data.size.toLong() != segment.length) {
                            throw IOException("Shara received ${fetched.data.size} bytes for segment ${segment.index}")
                        }
                        val crc32 = checksumProvider.crc32(fetched.data)
                        val checksumValid = fetched.expectedCrc == null ||
                            fetched.expectedCrc == crc32
                        synchronized(writeLock) {
                            output.seek(segment.start)
                            output.write(fetched.data)
                        }
                        val accepted = scheduler.complete(segment.index, crc32, checksumValid)
                        if (!accepted && checksumValid) {
                            throw IOException("Shara rejected completed segment ${segment.index}")
                        }
                        if (accepted) {
                            onCompleted(segment, crc32)
                            val transferProgress = scheduler.progress()
                            transferTracker?.update(
                                trackingId,
                                transferProgress.bytesTransferred,
                                transferProgress.totalBytes,
                            )
                        }
                    } catch (error: IOException) {
                        if (!scheduler.fail(segment.index)) throw error
                    }
                }

                SharaNextSegment.Wait -> {
                    if (scheduler.isDone()) return
                    delay(RETRY_POLL_MILLIS)
                }

                SharaNextSegment.Done -> return
            }
        }
    }

    private fun loadCompatibleState(
        destination: File,
        totalBytes: Long,
        config: SharaConfig,
        expectedSha256: String?,
        metadata: SharaRemoteMetadata?,
    ): SharaTransferState? {
        val store = stateStore ?: return null
        val state = store.load(transferId) ?: return null
        val destinationMatches = File(state.destinationPath).absoluteFile.path == destination.path
        val etagChanged = metadata?.etag != null &&
            state.remoteEtag != null &&
            metadata.etag != state.remoteEtag
        val expectedEtagChanged = expectedRemoteEtag != null &&
            state.remoteEtag != null &&
            expectedRemoteEtag != state.remoteEtag
        val remoteSizeChanged = metadata?.size != null &&
            state.remoteSize != null &&
            metadata.size != state.remoteSize
        val expectedShaChanged = expectedSha256 != null &&
            state.expectedSha256 != null &&
            !expectedSha256.equals(state.expectedSha256, ignoreCase = true)
        val compatible = state.sourceUrl == sourceUrl &&
            state.totalBytes == totalBytes &&
            destinationMatches &&
            state.chunkSizeBytes == config.chunkSizeBytes &&
            state.verifyChecksums == config.verifyChecksums &&
            state.status != SharaTransferStatus.COMPLETED &&
            !etagChanged &&
            !expectedEtagChanged &&
            !remoteSizeChanged &&
            !expectedShaChanged &&
            destination.isFile &&
            destination.length() == totalBytes
        if (!compatible) {
            store.discardTransfer(transferId)
            return null
        }
        return state
    }

    private fun saveState(state: SharaTransferState): SharaTransferState? {
        val store = stateStore ?: return state
        val saved = store.save(state)
        currentState = saved
        return saved
    }

    private fun persistSegment(segment: SharaSegment, crc32: Long) {
        val store = stateStore ?: return
        synchronized(stateLock) {
            val state = currentState ?: return
            val completed = state.completedSegments.toMutableList()
            if (completed.none { it.index == segment.index }) {
                completed.add(
                    SharaTransferSegment(
                        index = segment.index,
                        start = segment.start,
                        end = segment.end,
                        crc32 = crc32,
                    ),
                )
            }
            currentState = store.save(
                state.copy(
                    completedSegments = completed,
                    status = SharaTransferStatus.RUNNING,
                ),
            )
        }
    }

    private fun persistTerminal(status: SharaTransferStatus) {
        val store = stateStore ?: return
        synchronized(stateLock) {
            val state = currentState ?: return
            currentState = store.save(state.copy(status = status))
        }
    }

    companion object {
        fun fromState(
            state: SharaTransferState,
            authHeaders: Map<String, String> = emptyMap(),
            stateStore: SharaTransferStateStore,
        ): SharaTransferRunner {
            val marker = "/api/download/"
            val baseUrl = state.sourceUrl.substringBefore(marker)
            val downloadId = state.sourceUrl.substringAfterLast('/')
            return SharaTransferRunner(
                baseUrl = baseUrl,
                downloadId = downloadId,
                authHeaders = authHeaders,
                stateStore = stateStore,
                transferId = state.transferId,
                expectedSha256 = state.expectedSha256,
                expectedRemoteEtag = state.remoteEtag,
            )
        }

        private const val RETRY_POLL_MILLIS = 25L
    }
}

internal class SharaHttpSegmentFetcher(
    private val baseUrl: String,
    private val downloadId: String,
    private val authHeaders: Map<String, String>,
) : SharaSegmentFetcher {

    private val sourceUrl = "$baseUrl/api/download/$downloadId"

    override fun metadata(): SharaRemoteMetadata? {
        val connection = (URL(sourceUrl).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.instanceFollowRedirects = false
            authHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (connection.responseCode !in 200..299) return null
            val length = connection.getHeaderField("Content-Length")?.toLongOrNull()
            return SharaRemoteMetadata(
                size = length?.takeIf { it >= 0L },
                etag = connection.getHeaderField("ETag"),
            )
        } catch (_: IOException) {
            return null
        } finally {
            connection.disconnect()
        }
    }

    override fun fetch(segment: SharaSegment): FetchedSegment {
        val length = segment.length
        if (length > Int.MAX_VALUE) {
            throw IOException("Segment is too large: $length bytes")
        }
        val connection = (URL(sourceUrl).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Range", "bytes=${segment.start}-${segment.end}")
            authHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }

            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("HTTP $code while fetching segment ${segment.index}")
            }
            val expectedCrc = connection.getHeaderField("X-Chunk-CRC32")?.let { raw ->
                raw.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            }

            connection.inputStream.use { input ->
                if (code == HttpURLConnection.HTTP_OK && segment.start > 0L) {
                    input.skipFully(segment.start)
                }
                val data = ByteArray(length.toInt())
                input.readFully(data)
                return FetchedSegment(data, expectedCrc)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun InputStream.readFully(target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = read(target, offset, target.size - offset)
            if (read < 0) throw IOException("Unexpected end of HTTP range")
            offset += read
        }
    }

    private fun InputStream.skipFully(count: Long) {
        var remaining = count
        while (remaining > 0L) {
            val skipped = skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else if (read() < 0) {
                throw IOException("Unexpected end of HTTP response")
            } else {
                remaining--
            }
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 30_000
    }
}
