package com.m5devs.libreshare.transfer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ceil

enum class TransferDirection {
    INCOMING,
    OUTGOING,
}

enum class TransferStatus {
    ACTIVE,
    COMPLETED,
    FAILED,
}

data class ActiveTransfer(
    val id: String,
    val fileName: String,
    val direction: TransferDirection,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val status: TransferStatus,
    val crcVerified: Boolean,
    val updatedAt: Long,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) {
            0f
        } else {
            (bytesTransferred.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        }
}

/**
 * Thread-safe transfer metrics shared by socket I/O threads and Compose.
 *
 * Speed is an exponential moving average updated only when bytes arrive, so a
 * slow or idle transfer does not produce a burst of artificial speed from the
 * UI refresh rate.
 */
class TransferTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 48,
    private val speedSmoothing: Double = 0.35,
) {

    private class Sample(
        var lastBytes: Long,
        var lastAt: Long,
        var speed: Double,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, ActiveTransfer>()
    private val samples = mutableMapOf<String, Sample>()

    private val _state = MutableStateFlow<List<ActiveTransfer>>(emptyList())
    val state: StateFlow<List<ActiveTransfer>> = _state.asStateFlow()

    fun snapshot(): List<ActiveTransfer> = synchronized(lock) { entries.values.toList() }

    fun start(
        id: String,
        fileName: String,
        direction: TransferDirection,
        totalBytes: Long,
    ) {
        synchronized(lock) {
            val now = clock()
            entries[id] = ActiveTransfer(
                id = id,
                fileName = fileName,
                direction = direction,
                bytesTransferred = 0L,
                totalBytes = totalBytes.coerceAtLeast(0L),
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                status = TransferStatus.ACTIVE,
                crcVerified = false,
                updatedAt = now,
            )
            samples[id] = Sample(lastBytes = 0L, lastAt = now, speed = 0.0)
            trimLocked()
            publishLocked()
        }
    }

    fun update(
        id: String,
        bytesTransferred: Long,
        totalBytes: Long? = null,
        crcVerified: Boolean? = null,
    ) {
        synchronized(lock) {
            val existing = entries[id] ?: return
            val now = clock()
            val total = totalBytes?.coerceAtLeast(0L) ?: existing.totalBytes
            val bytes = bytesTransferred.coerceAtLeast(0L).coerceAtMost(
                if (total > 0L) total else Long.MAX_VALUE,
            )
            val sample = samples.getOrPut(id) { Sample(bytes, now, 0.0) }
            val elapsed = now - sample.lastAt
            val delta = bytes - sample.lastBytes
            if (elapsed > 0L && delta > 0L) {
                val instant = delta * 1000.0 / elapsed.toDouble()
                sample.speed = when {
                    sample.speed <= 0.0 -> instant
                    else -> sample.speed * (1.0 - speedSmoothing) + instant * speedSmoothing
                }
                sample.lastAt = now
                sample.lastBytes = bytes
            }
            val speed = sample.speed.coerceAtLeast(0.0)
            val eta = if (speed > 0.0 && total > bytes) {
                ceil((total - bytes) / speed).toLong().coerceAtLeast(0L)
            } else {
                0L
            }
            entries[id] = existing.copy(
                bytesTransferred = maxOf(existing.bytesTransferred, bytes),
                totalBytes = total,
                speedBytesPerSec = speed.toLong(),
                etaSeconds = eta,
                status = if (existing.status == TransferStatus.COMPLETED) {
                    TransferStatus.COMPLETED
                } else {
                    TransferStatus.ACTIVE
                },
                crcVerified = crcVerified ?: existing.crcVerified,
                updatedAt = now,
                error = null,
            )
            publishLocked()
        }
    }

    fun complete(id: String, crcVerified: Boolean? = null) {
        synchronized(lock) {
            val existing = entries[id] ?: return
            val now = clock()
            entries[id] = existing.copy(
                bytesTransferred = if (existing.totalBytes > 0L) {
                    existing.totalBytes
                } else {
                    existing.bytesTransferred
                },
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                status = TransferStatus.COMPLETED,
                crcVerified = crcVerified ?: existing.crcVerified,
                updatedAt = now,
                error = null,
            )
            samples.remove(id)
            publishLocked()
        }
    }

    fun fail(id: String, message: String? = null) {
        synchronized(lock) {
            val existing = entries[id] ?: return
            entries[id] = existing.copy(
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                status = TransferStatus.FAILED,
                updatedAt = clock(),
                error = message,
            )
            samples.remove(id)
            publishLocked()
        }
    }

    fun clearFinished() {
        synchronized(lock) {
            entries.entries.removeAll { it.value.status != TransferStatus.ACTIVE }
            publishLocked()
        }
    }

    private fun trimLocked() {
        while (entries.size > maxEntries) {
            val oldest = entries.keys.firstOrNull() ?: return
            entries.remove(oldest)
            samples.remove(oldest)
        }
    }

    private fun publishLocked() {
        _state.value = entries.values.toList()
    }
}
