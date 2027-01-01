package com.m5devs.libreshare.shara

import android.app.ActivityManager
import android.content.Context
import android.os.Build

data class SharaDeviceProfile(
    val cpuCores: Int,
    val totalRamBytes: Long,
    val is64Bit: Boolean,
    val isLowRam: Boolean,
    val apiLevel: Int,
)

object DeviceProfile {

    fun detect(context: Context): SharaDeviceProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return SharaDeviceProfile(
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            totalRamBytes = memoryInfo.totalMem.coerceAtLeast(0L),
            is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty(),
            isLowRam = activityManager.isLowRamDevice,
            apiLevel = Build.VERSION.SDK_INT,
        )
    }
}
