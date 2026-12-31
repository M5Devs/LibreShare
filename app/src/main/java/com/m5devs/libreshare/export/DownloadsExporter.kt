package com.m5devs.libreshare.export

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException

sealed interface ExportResult {
    data class Success(val displayName: String, val path: String?, val uri: String?) : ExportResult
    data class Failure(val message: String) : ExportResult
}

/**
 * Copies completed uploads into the public Downloads/LibreShare folder. The
 * private copy is never touched, so the web server keeps working even when the
 * export fails.
 */
object DownloadsExporter {

    fun export(context: Context, source: File, displayName: String, mimeType: String): ExportResult {
        if (!source.isFile) return ExportResult.Failure("Source file is missing")
        val mime = mimeType.ifBlank { FALLBACK_MIME }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                exportToMediaStore(context, source, displayName, mime)
            } else {
                exportToLegacyDownloads(context, source, displayName, mime)
            }
        } catch (e: Exception) {
            ExportResult.Failure(e.message ?: "Could not save to Downloads")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportToMediaStore(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
    ): ExportResult {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/"
        val name = ExportNaming.uniqueName(displayName, queryNames(resolver, relativePath))
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return ExportResult.Failure("Could not create a Downloads entry")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException("Could not open the Downloads entry")
            output.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            }
            val finalized = resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
            if (finalized <= 0) throw IOException("Could not finalize the Downloads entry")
            return ExportResult.Success(name, null, uri.toString())
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryNames(resolver: ContentResolver, relativePath: String): Set<String> {
        val names = mutableSetOf<String>()
        val projection = arrayOf(
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH,
        )
        val cursor = runCatching {
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, null, null, null)
        }.getOrNull() ?: return names

        cursor.use { c ->
            val nameIndex = c.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
            val pathIndex = c.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
            if (nameIndex < 0) return names
            while (c.moveToNext()) {
                val path = if (pathIndex >= 0) c.getString(pathIndex) else null
                if (path == null || path.trim('/') == relativePath.trim('/')) {
                    c.getString(nameIndex)?.let(names::add)
                }
            }
        }
        return names
    }

    @Suppress("DEPRECATION")
    private fun exportToLegacyDownloads(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
    ): ExportResult {
        if (!hasLegacyStorage(context)) {
            return ExportResult.Failure("Storage permission is required to save to Downloads")
        }
        val directory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            FOLDER,
        )
        val target = exportToDirectory(source, displayName, directory)
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(mimeType),
                null,
            )
        }
        return ExportResult.Success(target.name, target.absolutePath, null)
    }

    fun exportToDirectory(source: File, displayName: String, directory: File): File {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create ${directory.absolutePath}")
        }
        val existing = directory.list()?.toSet().orEmpty()
        val target = File(directory, ExportNaming.uniqueName(displayName, existing))
        try {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return target
    }

    private fun hasLegacyStorage(context: Context): Boolean =
        Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED

    private const val FOLDER = "LibreShare"
    private const val FALLBACK_MIME = "application/octet-stream"
}
