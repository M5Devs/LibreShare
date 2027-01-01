package com.m5devs.libreshare.shara

import android.content.Context
import com.m5devs.libreshare.auth.AuthManager
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.server.LocalWebServer
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.server.SharedFileStore
import com.m5devs.libreshare.transfer.TransferTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Random

data class SharaSelfTestResult(
    val bytesTransferred: Long,
    val elapsedMillis: Long,
    val throughputBytesPerSec: Long,
    val streams: Int,
    val chunks: Int,
    val sha256Hex: String,
    val integrityPass: Boolean,
)

/**
 * Runs a 16 MiB segmented loopback transfer through LocalWebServer. The
 * temporary shared file, payload and output are removed after the run.
 */
class SharaSelfTestRunner(
    private val context: Context,
    private val store: SharedFileStore,
    private val server: LocalWebServer,
    private val auth: AuthManager,
    private val settings: SharaSettings,
    private val transferTracker: TransferTracker? = null,
) {

    suspend fun run(): SharaSelfTestResult = withContext(Dispatchers.IO) {
        if (!server.isRunning) {
            throw IllegalStateException("Start sharing before running the Shara self-test")
        }

        val payloadFile = File(context.cacheDir, "shara-selftest-payload-${System.currentTimeMillis()}.bin")
        val outputFile = File(context.cacheDir, "shara-selftest-output-${System.currentTimeMillis()}.bin")
        var shared: SharedFile? = null
        var sessionToken: String? = null

        try {
            writePayload(payloadFile, TEST_BYTES)
            shared = store.addFromFile(
                payloadFile,
                "shara-selftest.bin",
                "application/octet-stream",
            ) ?: throw IOException("Unable to stage the self-test payload")

            val headers = if (auth.mode == AuthMode.OPEN) {
                emptyMap()
            } else {
                val session = auth.issueLocalSession("Shara self-test", "127.0.0.1")
                sessionToken = session.token
                mapOf("Authorization" to "Bearer ${session.token}")
            }

            val base = settings.resolvedConfig()
            val testConfig = base.copy(
                concurrency = base.concurrency.coerceIn(2, 4),
                chunkSizeBytes = minOf(base.chunkSizeBytes, 4L * 1024L * 1024L),
            )
            val result = SharaTransferRunner(
                baseUrl = "http://127.0.0.1:${server.port}",
                downloadId = shared.id,
                authHeaders = headers,
                transferTracker = transferTracker,
            ).download(outputFile, shared.size, testConfig)

            val expected = SharaNative.sha256File(payloadFile)
                ?: throw IOException("Unable to hash the self-test payload")
            SharaSelfTestResult(
                bytesTransferred = result.bytesTransferred,
                elapsedMillis = result.elapsedMillis,
                throughputBytesPerSec = result.speedBytesPerSec,
                streams = result.streams,
                chunks = result.chunks,
                sha256Hex = result.sha256Hex,
                integrityPass = expected.equals(result.sha256Hex, ignoreCase = true),
            )
        } finally {
            sessionToken?.let { auth.revokeSession(it) }
            shared?.let { store.remove(it.id) }
            payloadFile.delete()
            outputFile.delete()
        }
    }

    private fun writePayload(file: File, size: Long) {
        val random = Random(0x5A17A)
        val buffer = ByteArray(PAYLOAD_BUFFER_BYTES)
        FileOutputStream(file).use { output ->
            var remaining = size
            while (remaining > 0L) {
                val count = minOf(buffer.size.toLong(), remaining).toInt()
                random.nextBytes(buffer)
                output.write(buffer, 0, count)
                remaining -= count
            }
        }
    }

    private companion object {
        const val TEST_BYTES = 16L * 1024L * 1024L
        const val PAYLOAD_BUFFER_BYTES = 1024 * 1024
    }
}
