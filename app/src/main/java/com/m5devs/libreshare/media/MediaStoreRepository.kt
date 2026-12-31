package com.m5devs.libreshare.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

enum class MediaCategory {
    IMAGES,
    VIDEOS,
    AUDIO;

    val displayName: String
        get() = name.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
}

data class MediaItem(
    val id: Long,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAdded: Long,
    val contentUri: Uri,
    val category: MediaCategory,
)

class MediaStoreRepository(private val context: Context) {

    suspend fun load(category: MediaCategory): List<MediaItem> = withContext(Dispatchers.IO) {
        runCatching { query(category) }.getOrDefault(emptyList())
    }

    private fun query(category: MediaCategory): List<MediaItem> {
        val collection = collectionFor(category)
        val projection = arrayOf(
            BaseColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        val items = mutableListOf<MediaItem>()
        context.contentResolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val dateIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIndex)
                val mime = cursor.getString(mimeIndex) ?: fallbackMime(category)
                items += MediaItem(
                    id = id,
                    displayName = cursor.getString(nameIndex)
                        ?: "${category.name.lowercase(Locale.US)}_$id",
                    mimeType = mime,
                    sizeBytes = cursor.getLong(sizeIndex).coerceAtLeast(0L),
                    dateAdded = cursor.getLong(dateIndex).coerceAtLeast(0L),
                    contentUri = ContentUris.withAppendedId(collection, id),
                    category = category,
                )
            }
        }
        return items
    }

    private fun collectionFor(category: MediaCategory): Uri = when (category) {
        MediaCategory.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        MediaCategory.VIDEOS -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        MediaCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

    private fun fallbackMime(category: MediaCategory): String = when (category) {
        MediaCategory.IMAGES -> "image/*"
        MediaCategory.VIDEOS -> "video/*"
        MediaCategory.AUDIO -> "audio/*"
    }
}
