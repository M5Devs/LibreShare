package com.m5devs.libreshare.shara

/**
 * Minimal scheduler surface used by SharaTransferRunner. The native
 * implementation is SharaNative.Scheduler; tests can provide a deterministic
 * fake without loading JNI.
 */
interface SharaScheduler : AutoCloseable {
    fun nextSegment(): SharaNextSegment
    fun complete(index: Int, crc32: Long, checksumValid: Boolean = true): Boolean
    fun fail(index: Int): Boolean
    fun pause()
    fun resume()
    fun cancel()
    fun isDone(): Boolean
    fun progress(): SharaProgress
    fun setSha256(hex: String)
    override fun close()
}

internal fun interface SharaSchedulerFactory {
    fun create(
        totalBytes: Long,
        config: SharaConfig,
        completedSegments: List<SharaTransferSegment>,
    ): SharaScheduler
}

internal object NativeSharaSchedulerFactory : SharaSchedulerFactory {
    override fun create(
        totalBytes: Long,
        config: SharaConfig,
        completedSegments: List<SharaTransferSegment>,
    ): SharaScheduler = SharaNative.Scheduler(totalBytes, config, completedSegments)
}
