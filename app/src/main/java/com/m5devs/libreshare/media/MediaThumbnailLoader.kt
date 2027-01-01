package com.m5devs.libreshare.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Small, dependency-free thumbnail cache for MediaStore items. Only image and
 * video thumbnails are cached; audio and failed decodes fall back to the
 * category icons in the UI.
 */
object MediaThumbnailLoader {

    private const val DEFAULT_SIZE = 256
    private const val MAX_CACHE_BYTES = 24 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun load(
        context: Context,
        item: MediaItem,
        size: Int = DEFAULT_SIZE,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (item.category == MediaCategory.AUDIO) return@withContext null
        val key = "${item.category}:${item.id}:$size"
        cache.get(key)?.let { return@withContext it }

        val bitmap = try {
            loadBitmap(context, item, size)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
        ensureActive()
        if (bitmap != null && !bitmap.isRecycled) {
            cache.put(key, bitmap)
            bitmap
        } else {
            null
        }
    }

    private fun loadBitmap(context: Context, item: MediaItem, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return context.contentResolver.loadThumbnail(
                item.contentUri,
                Size(size, size),
                null,
            )
        }
        legacyThumbnail(context, item)?.let { return it }
        return decodeSampled(context, item, size)
    }

    @Suppress("DEPRECATION")
    private fun legacyThumbnail(context: Context, item: MediaItem): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return when (item.category) {
            MediaCategory.IMAGES -> MediaStore.Images.Thumbnails.getThumbnail(
                context.contentResolver,
                item.id,
                MediaStore.Images.Thumbnails.MINI_KIND,
                options,
            )
            MediaCategory.VIDEOS -> MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver,
                item.id,
                MediaStore.Video.Thumbnails.MINI_KIND,
                options,
            )
            MediaCategory.AUDIO -> null
        }
    }

    private fun decodeSampled(context: Context, item: MediaItem, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(item.contentUri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= size &&
            bounds.outHeight / (sample * 2) >= size
        ) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return context.contentResolver.openInputStream(item.contentUri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }
}
