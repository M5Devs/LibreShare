package com.m5devs.libreshare

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.m5devs.libreshare.media.MediaCategory

object SharePermissions {

    fun wifi(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        }

    fun all(): Array<String> = buildList {
        addAll(wifi())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }.toTypedArray()

    fun missing(context: Context): List<String> = all().filterNot { isGranted(context, it) }

    fun hasWifi(context: Context): Boolean = wifi().all { isGranted(context, it) }

    fun hasCamera(context: Context): Boolean =
        isGranted(context, Manifest.permission.CAMERA)

    fun hasNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)

    fun hasLegacyStorage(context: Context): Boolean =
        Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
            isGranted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    fun mediaFor(category: MediaCategory): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (category == MediaCategory.IMAGES || category == MediaCategory.VIDEOS) -> arrayOf(
            if (category == MediaCategory.IMAGES) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_MEDIA_VIDEO
            },
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            when (category) {
                MediaCategory.IMAGES -> Manifest.permission.READ_MEDIA_IMAGES
                MediaCategory.VIDEOS -> Manifest.permission.READ_MEDIA_VIDEO
                MediaCategory.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
            },
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun hasMedia(context: Context, category: MediaCategory): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (category == MediaCategory.IMAGES || category == MediaCategory.VIDEOS)
        ) {
            val full = if (category == MediaCategory.IMAGES) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_MEDIA_VIDEO
            }
            return isGranted(context, full) ||
                isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
        return mediaFor(category).all { isGranted(context, it) }
    }

    /**
     * A denial is permanent when the permission is still missing and Android no
     * longer offers a rationale. Call this only after a permission result, or it
     * can report a not-yet-requested permission as permanent.
     */
    fun permanentlyDenied(activity: Activity, permissions: Array<String>): Boolean =
        permissions.any { permission ->
            !isGranted(activity, permission) &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
