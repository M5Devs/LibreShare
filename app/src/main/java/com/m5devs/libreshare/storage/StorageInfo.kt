package com.m5devs.libreshare.storage

import android.content.Context
import android.os.StatFs
import org.json.JSONObject
import java.util.Locale

data class StorageInfo(
    val totalBytes: Long,
    val availableBytes: Long,
) {
    val usedBytes: Long
        get() = (totalBytes - availableBytes).coerceAtLeast(0L)

    val usedFraction: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject()
        .put("totalBytes", totalBytes)
        .put("availableBytes", availableBytes)
        .put("usedBytes", usedBytes)
}

class StorageInfoProvider(private val context: Context) {

    fun snapshot(): StorageInfo {
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
            ?: return StorageInfo(totalBytes = 0L, availableBytes = 0L)
        val total = stat.totalBytes.coerceAtLeast(0L)
        val available = stat.availableBytes.coerceAtLeast(0L).coerceAtMost(total)
        return StorageInfo(totalBytes = total, availableBytes = available)
    }
}

object StorageFormat {

    private val units = arrayOf("KB", "MB", "GB", "TB")

    fun bytes(value: Long): String {
        if (value < UNIT) return "$value B"
        var scaled = value.toDouble()
        var unit = -1
        while (scaled >= UNIT && unit < units.lastIndex) {
            scaled /= UNIT
            unit++
        }
        return String.format(Locale.US, "%.1f %s", scaled, units[unit])
    }

    private const val UNIT = 1024.0
}
