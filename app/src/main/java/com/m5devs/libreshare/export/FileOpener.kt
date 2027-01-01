package com.m5devs.libreshare.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.m5devs.libreshare.server.SharedFile
import java.io.File

object FileOpener {

    fun open(context: Context, shared: SharedFile): Boolean {
        val file = File(shared.path)
        if (!file.isFile || !file.canRead() || !isInsideShareRoot(context, file)) return false
        return try {
            val uri = FileProvider.getUriForFile(context, authority(context), file)
            val mime = shared.type.ifBlank {
                context.contentResolver.getType(uri) ?: "application/octet-stream"
            }
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isInsideShareRoot(context: Context, file: File): Boolean = runCatching {
        val root = File(context.filesDir, "share/files").canonicalFile
        val target = file.canonicalFile
        target.path.startsWith(root.path + File.separator)
    }.getOrDefault(false)

    private fun authority(context: Context): String = "${context.packageName}.fileprovider"
}
