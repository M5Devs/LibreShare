package com.m5devs.libreshare.shara

import android.content.Context

class SharaSettings(context: Context) {

    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    val deviceProfile: SharaDeviceProfile = DeviceProfile.detect(context)

    var preset: SharaPreset
        get() = runCatching {
            SharaPreset.valueOf(preferences.getString(KEY_PRESET, SharaPreset.AUTO.name).orEmpty())
        }.getOrDefault(SharaPreset.AUTO)
        set(value) {
            preferences.edit().putString(KEY_PRESET, value.name).apply()
        }

    var customConcurrency: Int
        get() = preferences.getInt(KEY_CONCURRENCY, DEFAULT_CONCURRENCY)
            .coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
        set(value) {
            preferences.edit()
                .putInt(KEY_CONCURRENCY, value.coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY))
                .apply()
        }

    var customChunkSizeBytes: Long
        get() = preferences.getLong(KEY_CHUNK_BYTES, DEFAULT_CHUNK_BYTES)
            .coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
        set(value) {
            preferences.edit()
                .putLong(KEY_CHUNK_BYTES, value.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES))
                .apply()
        }

    var customBufferSizeBytes: Long
        get() = preferences.getLong(KEY_BUFFER_BYTES, DEFAULT_BUFFER_BYTES)
            .coerceIn(MIN_BUFFER_BYTES, MAX_BUFFER_BYTES)
        set(value) {
            preferences.edit()
                .putLong(KEY_BUFFER_BYTES, value.coerceIn(MIN_BUFFER_BYTES, MAX_BUFFER_BYTES))
                .apply()
        }

    var verifyChecksums: Boolean
        get() = preferences.getBoolean(KEY_VERIFY, true)
        set(value) {
            preferences.edit().putBoolean(KEY_VERIFY, value).apply()
        }

    fun customConfig(): SharaConfig = SharaConfig(
        preset = SharaPreset.CUSTOM,
        concurrency = customConcurrency,
        chunkSizeBytes = customChunkSizeBytes,
        bufferSizeBytes = customBufferSizeBytes,
        verifyChecksums = verifyChecksums,
    )

    fun resolvedConfig(): SharaConfig =
        SharaNative.autoTune(deviceProfile, preset, customConfig())

    fun serverConfig(): SharaServerConfig {
        val config = resolvedConfig()
        return SharaServerConfig(
            preset = config.preset.name,
            concurrency = config.concurrency,
            chunkSizeBytes = config.chunkSizeBytes,
            verifyChecksums = config.verifyChecksums,
        )
    }

    private companion object {
        const val PREFERENCES_NAME = "shara_settings"
        const val KEY_PRESET = "preset"
        const val KEY_CONCURRENCY = "custom_concurrency"
        const val KEY_CHUNK_BYTES = "custom_chunk_bytes"
        const val KEY_BUFFER_BYTES = "custom_buffer_bytes"
        const val KEY_VERIFY = "verify_checksums"
        const val DEFAULT_CONCURRENCY = 4
        const val DEFAULT_CHUNK_BYTES = 4L * 1024L * 1024L
        const val DEFAULT_BUFFER_BYTES = 128L * 1024L
        const val MIN_CONCURRENCY = 1
        const val MAX_CONCURRENCY = 16
        const val MIN_CHUNK_BYTES = 1L * 1024L * 1024L
        const val MAX_CHUNK_BYTES = 32L * 1024L * 1024L
        const val MIN_BUFFER_BYTES = 16L * 1024L
        const val MAX_BUFFER_BYTES = 4L * 1024L * 1024L
    }
}
