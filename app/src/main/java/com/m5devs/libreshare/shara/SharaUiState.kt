package com.m5devs.libreshare.shara

data class SharaUiState(
    val deviceProfile: SharaDeviceProfile,
    val preset: SharaPreset,
    val customConcurrency: Int,
    val customChunkBytes: Long,
    val customBufferBytes: Long,
    val verifyChecksums: Boolean,
    val resolved: SharaConfig?,
    val error: String?,
)
