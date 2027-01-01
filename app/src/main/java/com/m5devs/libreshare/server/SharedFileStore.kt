package com.m5devs.libreshare.server

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.m5devs.libreshare.export.DownloadsExporter
import com.m5devs.libreshare.export.ExportResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class FileOrigin {
    SHARED,
    RECEIVED,
}

enum class TextSource {
    APP,
    BROWSER,
}

data class TextMessage(
    val id: String,
    val text: String,
    val source: TextSource,
    val at: Long,
)

data class SharedFile(
    val id: String,
    val name: String,
    val size: Long,
    val type: String,
    val uploadedAt: Long,
    val path: String,
    val origin: FileOrigin = FileOrigin.SHARED,
    val exportedPath: String? = null,
    val exportedUri: String? = null,
    val exportError: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("size", size)
        .put("type", type)
        .put("uploadedAt", isoTime(uploadedAt))
        .put("ownedByApp", false)
        .put("origin", origin.name.lowercase(Locale.US))
        .put("exportedPath", exportedPath ?: JSONObject.NULL)
        .put("exportedUri", exportedUri ?: JSONObject.NULL)
        .put("exportError", exportError ?: JSONObject.NULL)

    private fun isoTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(millis))
}

class OffsetMismatchException(val currentOffset: Long) : IOException()

class UploadTooLargeException(message: String) : IOException(message)

/**
 * Stores files shared by the host and resumable uploads received over HTTP.
 * Upload chunks may arrive out of order, so progress is tracked as byte ranges.
 */
class SharedFileStore(private val context: Context) {

    private class UploadSession(
        val id: String,
        val name: String,
        val totalBytes: Long,
        val partFile: File,
        val metaFile: File,
        val ranges: MutableList<LongArray>,
    )

    private val root = File(context.filesDir, "share").apply { mkdirs() }
    private val sharedDir = File(root, "files").apply { mkdirs() }
    private val uploadDir = File(root, "uploads").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val lock = Any()
    private val files = mutableListOf<SharedFile>()
    private val uploads = mutableMapOf<String, UploadSession>()
    private val messages = mutableListOf<TextMessage>()

    @Volatile
    var sharedText: String = ""

    /** Called after the listing changes so the service can refresh its UI state. */
    @Volatile
    var onChange: (() -> Unit)? = null

    /** Called for text sent by either the app or a browser. */
    @Volatile
    var onTextChange: ((TextMessage) -> Unit)? = null

    fun textHistory(): List<TextMessage> = synchronized(lock) { messages.toList() }

    fun setSharedText(text: String, source: TextSource): TextMessage? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val message = TextMessage(
            id = newId(),
            text = trimmed,
            source = source,
            at = System.currentTimeMillis(),
        )
        synchronized(lock) {
            sharedText = trimmed
            messages.add(message)
            while (messages.size > MAX_TEXT_MESSAGES) messages.removeAt(0)
        }
        onTextChange?.invoke(message)
        return message
    }

    init {
        synchronized(lock) { loadIndexLocked() }
        uploadDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") && !File(uploadDir, file.name.removeSuffix(".part") + ".json").exists()) {
                file.delete()
            }
        }
    }

    fun list(): List<SharedFile> = synchronized(lock) { files.toList() }

    fun find(id: String): SharedFile? = synchronized(lock) { files.firstOrNull { it.id == id } }

    fun addFromUri(uri: Uri): SharedFile? {
        val resolver = context.contentResolver
        val displayName = runCatching { queryDisplayName(uri) }.getOrNull()
            ?: "file_${System.currentTimeMillis()}"
        val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: guessMimeType(displayName)
        val safeName = sanitizeName(displayName)
        val target = synchronized(lock) { uniqueFile(safeName) }

        val copied = try {
            resolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            true
        } catch (_: Exception) {
            false
        }

        if (!copied) {
            target.delete()
            return null
        }

        val shared = SharedFile(
            id = newId(),
            name = safeName,
            size = target.length(),
            type = mime,
            uploadedAt = System.currentTimeMillis(),
            path = target.absolutePath,
            origin = FileOrigin.SHARED,
        )
        synchronized(lock) {
            files.add(0, shared)
            saveIndexLocked()
        }
        onChange?.invoke()
        return shared
    }

    fun remove(id: String): Boolean {
        var removed: SharedFile? = null
        synchronized(lock) {
            val index = files.indexOfFirst { it.id == id }
            if (index >= 0) {
                removed = files.removeAt(index)
                saveIndexLocked()
            }
        }
        val shared = removed ?: return false
        deleteStoredFile(shared.path)
        onChange?.invoke()
        return true
    }

    fun addFromFile(source: File, displayName: String, mimeType: String): SharedFile? {
        if (!source.isFile || !source.canRead()) return null
        val safeName = sanitizeName(displayName)
        val target = synchronized(lock) { uniqueFile(safeName) }
        val copied = runCatching {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            true
        }.getOrDefault(false)

        if (!copied) {
            target.delete()
            return null
        }

        val shared = SharedFile(
            id = newId(),
            name = safeName,
            size = target.length(),
            type = mimeType,
            uploadedAt = System.currentTimeMillis(),
            path = target.absolutePath,
            origin = FileOrigin.SHARED,
        )
        synchronized(lock) {
            files.add(0, shared)
            saveIndexLocked()
        }
        onChange?.invoke()
        return shared
    }

    fun initUpload(name: String, totalBytes: Long): String {
        if (totalBytes < 0 || totalBytes > MAX_UPLOAD_BYTES) {
            throw UploadTooLargeException("File exceeds the ${MAX_UPLOAD_BYTES / GIB} GiB limit")
        }
        val id = newId()
        val part = File(uploadDir, "$id.part")
        val meta = File(uploadDir, "$id.json")
        part.createNewFile()
        val session = UploadSession(id, name.take(255), totalBytes, part, meta, mutableListOf())
        synchronized(lock) {
            uploads[id] = session
            saveMetaLocked(session)
        }
        return id
    }

    fun uploadOffset(id: String): Long {
        if (!ID_PATTERN.matches(id)) return 0
        val session = synchronized(lock) { uploads[id] ?: loadSessionLocked(id) }
        if (session == null) {
            // A completed upload has no session left, but the web UI may still
            // poll its status after losing the final response.
            return synchronized(lock) { files.firstOrNull { it.id == id }?.size ?: 0 }
        }
        return synchronized(lock) { committedOffset(session.ranges) }
    }

    fun appendChunk(
        id: String,
        offset: Long,
        declaredTotal: Long,
        length: Long,
        input: InputStream,
    ): AppendResult {
        if (length < 0 || length > MAX_CHUNK_BYTES) {
            throw UploadTooLargeException("Chunk exceeds the ${MAX_CHUNK_BYTES / MIB} MiB limit")
        }
        val session = synchronized(lock) { uploads[id] ?: loadSessionLocked(id) }
            ?: throw OffsetMismatchException(0)

        val total = if (session.totalBytes > 0) session.totalBytes else declaredTotal
        if (offset < 0 || total <= 0 || offset > total || length > total - offset) {
            throw OffsetMismatchException(synchronized(lock) { committedOffset(session.ranges) })
        }

        RandomAccessFile(session.partFile, "rw").use { raf ->
            raf.seek(offset)
            copyExactly(input, raf, length)
        }

        val progress = synchronized(lock) {
            addRange(session.ranges, offset, offset + length)
            saveMetaLocked(session)
            committedOffset(session.ranges) to receivedBytes(session.ranges)
        }
        val committed = progress.first
        val received = progress.second

        if (committed >= total) {
            val shared = synchronized(lock) { finalizeUploadLocked(session, total) }
            onChange?.invoke()
            val exported = exportCompleted(shared)
            return AppendResult(committed, total, completed = true, file = exported, receivedBytes = received)
        }
        return AppendResult(committed, total, completed = false, file = null, receivedBytes = received)
    }

    fun cancelUpload(id: String) {
        if (!ID_PATTERN.matches(id)) return
        synchronized(lock) {
            val session = uploads.remove(id)
            session?.partFile?.delete()
            session?.metaFile?.delete()
            if (session == null) {
                File(uploadDir, "$id.part").delete()
                File(uploadDir, "$id.json").delete()
            }
        }
    }

    private fun finalizeUploadLocked(session: UploadSession, total: Long): SharedFile {
        files.firstOrNull { it.id == session.id }?.let { return it }
        val name = sanitizeName(session.name)
        val target = uniqueFile(name)
        if (!session.partFile.renameTo(target)) {
            session.partFile.copyTo(target, overwrite = true)
            session.partFile.delete()
        }
        session.metaFile.delete()
        uploads.remove(session.id)

        val shared = SharedFile(
            id = session.id,
            name = name,
            size = target.length().takeIf { it > 0 } ?: total,
            type = guessMimeType(session.name),
            uploadedAt = System.currentTimeMillis(),
            path = target.absolutePath,
            origin = FileOrigin.RECEIVED,
        )
        files.add(0, shared)
        saveIndexLocked()
        return shared
    }

    /**
     * Copies a finished upload into Downloads/LibreShare. The private copy is
     * kept untouched so serving, range requests and the ZIP stay available even
     * when the public export fails.
     */
    private fun exportCompleted(shared: SharedFile): SharedFile {
        if (shared.exportedPath != null || shared.exportedUri != null) return shared
        val result = DownloadsExporter.export(context, File(shared.path), shared.name, shared.type)
        val updated = when (result) {
            is ExportResult.Success -> shared.copy(
                exportedPath = result.path,
                exportedUri = result.uri,
                exportError = null,
            )
            is ExportResult.Failure -> shared.copy(exportError = result.message)
        }
        synchronized(lock) {
            val index = files.indexOfFirst { it.id == shared.id }
            if (index >= 0) files[index] = updated
            saveIndexLocked()
        }
        onChange?.invoke()
        return updated
    }

    private fun loadSessionLocked(id: String): UploadSession? {
        if (!ID_PATTERN.matches(id)) return null
        val meta = File(uploadDir, "$id.json")
        val part = File(uploadDir, "$id.part")
        if (!meta.exists() || !part.exists()) return null
        return try {
            val json = JSONObject(meta.readText())
            val ranges = mutableListOf<LongArray>()
            json.optJSONArray("ranges")?.let { array ->
                for (i in 0 until array.length()) {
                    val range = array.getJSONArray(i)
                    ranges.add(longArrayOf(range.getLong(0), range.getLong(1)))
                }
            }
            UploadSession(
                id = id,
                name = json.optString("name", "upload_$id"),
                totalBytes = json.optLong("total", 0),
                partFile = part,
                metaFile = meta,
                ranges = ranges,
            ).also { uploads[id] = it }
        } catch (e: Exception) {
            null
        }
    }

    private fun saveMetaLocked(session: UploadSession) {
        val ranges = JSONArray()
        session.ranges.forEach { ranges.put(JSONArray().put(it[0]).put(it[1])) }
        val json = JSONObject()
            .put("name", session.name)
            .put("total", session.totalBytes)
            .put("ranges", ranges)
        atomicWrite(session.metaFile, json.toString())
    }

    private fun loadIndexLocked() {
        if (!indexFile.exists()) return
        try {
            val array = JSONArray(indexFile.readText())
            for (i in 0 until array.length()) {
                val json = array.getJSONObject(i)
                val path = json.optString("path")
                val file = File(path)
                if (path.isEmpty() || !file.exists()) continue
                val exportedPath = json.optString("exportedPath").takeIf { it.isNotEmpty() }
                val exportedUri = json.optString("exportedUri").takeIf { it.isNotEmpty() }
                val origin = when (json.optString("origin").lowercase(Locale.US)) {
                    "received" -> FileOrigin.RECEIVED
                    "shared" -> FileOrigin.SHARED
                    // Older indexes predate origin tracking. Exported entries
                    // were completed browser uploads, so they are the closest
                    // safe migration signal available.
                    else -> if (exportedPath != null || exportedUri != null) {
                        FileOrigin.RECEIVED
                    } else {
                        FileOrigin.SHARED
                    }
                }
                files.add(
                    SharedFile(
                        id = json.getString("id"),
                        name = json.getString("name"),
                        size = json.optLong("size", file.length()),
                        type = json.optString("type", guessMimeType(file.name)),
                        uploadedAt = json.optLong("uploadedAt", file.lastModified()),
                        path = path,
                        origin = origin,
                        exportedPath = exportedPath,
                        exportedUri = exportedUri,
                        exportError = json.optString("exportError").takeIf { it.isNotEmpty() },
                    ),
                )
            }
        } catch (_: Exception) {
            // A corrupt index only loses the listing, not the files themselves.
        }
    }

    private fun saveIndexLocked() {
        val array = JSONArray()
        files.forEach { file ->
            array.put(
                JSONObject()
                    .put("id", file.id)
                    .put("name", file.name)
                    .put("size", file.size)
                    .put("type", file.type)
                    .put("uploadedAt", file.uploadedAt)
                    .put("path", file.path)
                    .put("origin", file.origin.name.lowercase(Locale.US))
                    .put("exportedPath", file.exportedPath ?: JSONObject.NULL)
                    .put("exportedUri", file.exportedUri ?: JSONObject.NULL)
                    .put("exportError", file.exportError ?: JSONObject.NULL),
            )
        }
        atomicWrite(indexFile, array.toString())
    }

    private fun atomicWrite(target: File, content: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(content)
        if (!temp.renameTo(target)) {
            target.writeText(content)
            temp.delete()
        }
    }

    private fun deleteStoredFile(path: String) {
        val root = runCatching { sharedDir.canonicalFile }.getOrNull() ?: return
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        val prefix = root.path + File.separator
        if (target.path.startsWith(prefix)) target.delete()
    }

    private fun uniqueFile(name: String): File {
        var candidate = File(sharedDir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists() && index < 10_000) {
            candidate = File(sharedDir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    private fun sanitizeName(name: String): String {
        val cleaned = name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(120)
        return when (cleaned) {
            "", ".", ".." -> "file_${System.currentTimeMillis()}"
            else -> cleaned
        }
    }

    private fun guessMimeType(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    private fun addRange(ranges: MutableList<LongArray>, start: Long, end: Long) {
        ranges.add(longArrayOf(start, end))
        ranges.sortBy { it[0] }
        val merged = mutableListOf<LongArray>()
        for (range in ranges) {
            val last = merged.lastOrNull()
            if (last != null && range[0] <= last[1]) {
                last[1] = maxOf(last[1], range[1])
            } else {
                merged.add(longArrayOf(range[0], range[1]))
            }
        }
        ranges.clear()
        ranges.addAll(merged)
    }

    private fun committedOffset(ranges: List<LongArray>): Long {
        var committed = 0L
        for (range in ranges) {
            if (range[0] > committed) break
            committed = maxOf(committed, range[1])
        }
        return committed
    }

    private fun receivedBytes(ranges: List<LongArray>): Long =
        ranges.sumOf { (it[1] - it[0]).coerceAtLeast(0L) }

    private fun copyExactly(input: InputStream, output: RandomAccessFile, length: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = length
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("Unexpected end of chunk")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun newId(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    data class AppendResult(
        val offset: Long,
        val total: Long,
        val completed: Boolean,
        val file: SharedFile?,
        val receivedBytes: Long,
    )

    companion object {
        private const val MIB = 1024L * 1024L
        private const val GIB = 1024L * MIB
        private const val MAX_CHUNK_BYTES = 64 * MIB
        private const val MAX_UPLOAD_BYTES = 8 * GIB
        private const val MAX_TEXT_MESSAGES = 100
        private val ID_PATTERN = Regex("[0-9a-f]{32}")
    }
}
