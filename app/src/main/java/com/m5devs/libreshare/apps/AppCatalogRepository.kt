package com.m5devs.libreshare.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class AppEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val apkSizeBytes: Long,
    val sourceDir: String,
    val isSystemApp: Boolean,
    val splitCount: Int,
    val icon: Bitmap?,
)

class AppCatalogRepository(private val context: Context) {

    @Volatile
    private var cachedApps: List<AppEntry>? = null

    suspend fun load(includeSystem: Boolean): List<AppEntry> = withContext(Dispatchers.IO) {
        val apps = cachedApps ?: queryLaunchableApps().also { cachedApps = it }
        if (includeSystem) apps else apps.filterNot { it.isSystemApp }
    }

    private fun queryLaunchableApps(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val activities = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        val packages = activities.mapNotNull { it.activityInfo?.packageName }.distinct()
        return packages.mapNotNull { packageName -> runCatching { readApp(pm, packageName) }.getOrNull() }
            .sortedBy { it.label.lowercase(Locale.US) }
    }

    private fun readApp(pm: PackageManager, packageName: String): AppEntry? {
        val info = pm.getApplicationInfo(packageName, 0)
        val source = info.sourceDir ?: return null
        val version = runCatching { pm.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        return AppEntry(
            label = pm.getApplicationLabel(info).toString(),
            packageName = packageName,
            versionName = version,
            apkSizeBytes = File(source).length(),
            sourceDir = source,
            isSystemApp = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            splitCount = info.splitSourceDirs?.size ?: 0,
            icon = loadIcon(pm, info),
        )
    }

    private fun loadIcon(pm: PackageManager, info: ApplicationInfo): Bitmap? = runCatching {
        val drawable = pm.getApplicationIcon(info)
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, ICON_PX, ICON_PX)
        drawable.draw(canvas)
        bitmap
    }.getOrNull()

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        private const val ICON_PX = 96
    }
}
