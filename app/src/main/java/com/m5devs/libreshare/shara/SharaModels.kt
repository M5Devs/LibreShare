package com.m5devs.libreshare.shara

enum class SharaPreset(val nativeValue: Int) {
    AUTO(0),
    ECO(1),
    BALANCED(2),
    TURBO(3),
    CUSTOM(4),
}

data class SharaConfig(
    val preset: SharaPreset,
    val concurrency: Int,
    val chunkSizeBytes: Long,
    val bufferSizeBytes: Long,
    val verifyChecksums: Boolean,
)

data class SharaServerConfig(
    val preset: String,
    val concurrency: Int,
    val chunkSizeBytes: Long,
    val verifyChecksums: Boolean,
)

enum class SharaSegmentState(val nativeValue: Int) {
    PENDING(0),
    ACTIVE(1),
    COMPLETED(2),
    FAILED(3),
    ;

    companion object {
        fun fromNative(value: Int): SharaSegmentState =
            entries.firstOrNull { it.nativeValue == value } ?: PENDING
    }
}

data class SharaSegment(
    val index: Int,
    val start: Long,
    val end: Long,
    val state: SharaSegmentState,
    val crc32: Long,
    val attempts: Int,
) {
    val length: Long
        get() = if (end >= start) end - start + 1 else 0
}

enum class SharaTransferStatus(val nativeValue: Int) {
    IDLE(0),
    RUNNING(1),
    PAUSED(2),
    COMPLETED(3),
    FAILED(4),
    CANCELLED(5),
    ;

    companion object {
        fun fromNative(value: Int): SharaTransferStatus =
            entries.firstOrNull { it.nativeValue == value } ?: FAILED
    }
}

data class SharaProgress(
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val activeStreams: Int,
    val completedSegments: Int,
    val totalSegments: Int,
    val status: SharaTransferStatus,
    val sha256Hex: String,
)

sealed interface SharaNextSegment {
    data class Assigned(val segment: SharaSegment) : SharaNextSegment
    data object Wait : SharaNextSegment
    data object Done : SharaNextSegment
}
