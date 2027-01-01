package com.m5devs.libreshare.shara

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class SharaTransferSegment(
    val index: Int,
    val start: Long,
    val end: Long,
    val crc32: Long,
)

data class SharaTransferState(
    val transferId: String,
    val sourceUrl: String,
    val destinationPath: String,
    val totalBytes: Long,
    val chunkSizeBytes: Long,
    val verifyChecksums: Boolean,
    val expectedSha256: String?,
    val completedSegments: List<SharaTransferSegment>,
    val status: SharaTransferStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val remoteEtag: String? = null,
    val remoteSize: Long? = null,
)

/**
 * Durable state for interrupted transfers. Each record is a JSON document at
 * <root>/<id>.shara.state, written to a sibling temp file and fsynced before
 * rename so a crash cannot leave a half-written state file in place.
 */
class SharaTransferStateStore(private val rootDir: File) {

    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    private var lastUpdatedAt = 0L

    @Synchronized
    fun save(state: SharaTransferState): SharaTransferState {
        val id = requireNotNull(safeId(state.transferId)) {
            "Invalid transfer id: ${state.transferId}"
        }
        rootDir.mkdirs()
        // Keep ordering deterministic when several saves happen in one millisecond.
        val updated = state.copy(
            updatedAt = maxOf(System.currentTimeMillis(), lastUpdatedAt + 1L, state.updatedAt + 1L),
        )
        lastUpdatedAt = updated.updatedAt
        val target = File(rootDir, "$id$STATE_SUFFIX")
        val temp = File(rootDir, ".$id$STATE_SUFFIX.tmp")
        val bytes = toJson(updated).toString().toByteArray(Charsets.UTF_8)
        FileOutputStream(temp).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
        if (!temp.renameTo(target)) {
            // Some filesystems refuse rename-over-existing. The fallback still
            // completes in the same directory and never exposes a partial file.
            target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("Could not atomically save transfer state $id")
            }
        }
        return updated
    }

    fun load(transferId: String): SharaTransferState? {
        val id = safeId(transferId) ?: return null
        val file = File(rootDir, "$id$STATE_SUFFIX")
        if (!file.isFile) return null
        return runCatching {
            fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    fun listResumableTransfers(): List<SharaTransferState> {
        val files = rootDir.listFiles { file ->
            file.isFile && file.name.endsWith(STATE_SUFFIX) && !file.name.startsWith(".")
        } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { fromJson(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
        }.filter { state ->
            state.status == SharaTransferStatus.RUNNING ||
                state.status == SharaTransferStatus.PAUSED ||
                state.status == SharaTransferStatus.FAILED
        }.sortedByDescending { it.updatedAt }
    }

    fun discardTransfer(transferId: String): Boolean {
        val id = safeId(transferId) ?: return false
        val file = File(rootDir, "$id$STATE_SUFFIX")
        return file.delete()
    }

    fun stateFile(transferId: String): File? {
        val id = safeId(transferId) ?: return null
        return File(rootDir, "$id$STATE_SUFFIX")
    }

    private fun toJson(state: SharaTransferState): JSONObject = JSONObject()
        .put("version", 1)
        .put("transferId", state.transferId)
        .put("sourceUrl", state.sourceUrl)
        .put("destinationPath", state.destinationPath)
        .put("totalBytes", state.totalBytes)
        .put("chunkSizeBytes", state.chunkSizeBytes)
        .put("verifyChecksums", state.verifyChecksums)
        .put("expectedSha256", state.expectedSha256 ?: JSONObject.NULL)
        .put("status", state.status.name)
        .put("createdAt", state.createdAt)
        .put("updatedAt", state.updatedAt)
        .put("remoteEtag", state.remoteEtag ?: JSONObject.NULL)
        .put("remoteSize", state.remoteSize ?: JSONObject.NULL)
        .put(
            "completedSegments",
            JSONArray().apply {
                state.completedSegments.forEach { segment ->
                    put(
                        JSONObject()
                            .put("index", segment.index)
                            .put("start", segment.start)
                            .put("end", segment.end)
                            .put("crc32", segment.crc32),
                    )
                }
            },
        )

    private fun fromJson(json: JSONObject): SharaTransferState {
        val segmentsJson = json.optJSONArray("completedSegments") ?: JSONArray()
        val segments = buildList {
            for (index in 0 until segmentsJson.length()) {
                val segment = segmentsJson.getJSONObject(index)
                add(
                    SharaTransferSegment(
                        index = segment.getInt("index"),
                        start = segment.getLong("start"),
                        end = segment.getLong("end"),
                        crc32 = segment.getLong("crc32"),
                    ),
                )
            }
        }
        val status = runCatching {
            SharaTransferStatus.valueOf(json.getString("status"))
        }.getOrDefault(SharaTransferStatus.FAILED)
        return SharaTransferState(
            transferId = json.getString("transferId"),
            sourceUrl = json.getString("sourceUrl"),
            destinationPath = json.getString("destinationPath"),
            totalBytes = json.getLong("totalBytes"),
            chunkSizeBytes = json.getLong("chunkSizeBytes"),
            verifyChecksums = json.getBoolean("verifyChecksums"),
            expectedSha256 = json.nullableString("expectedSha256"),
            completedSegments = segments,
            status = status,
            createdAt = json.optLong("createdAt", 0L),
            updatedAt = json.optLong("updatedAt", 0L),
            remoteEtag = json.nullableString("remoteEtag"),
            remoteSize = if (json.isNull("remoteSize")) null else json.optLong("remoteSize"),
        )
    }

    private fun JSONObject.nullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun safeId(id: String): String? =
        id.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,128}")) }

    private companion object {
        const val DIRECTORY_NAME = "shara-transfers"
        const val STATE_SUFFIX = ".shara.state"
    }
}
