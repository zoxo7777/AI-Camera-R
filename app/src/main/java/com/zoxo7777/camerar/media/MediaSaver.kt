package com.zoxo7777.camerar.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import java.io.File

object MediaSaver {

    private const val FOLDER = "CameraR"

    fun saveImage(context: Context, source: File, displayName: String): Uri? =
        save(context, source, displayName, "image/jpeg")

    fun saveVideo(context: Context, source: File, displayName: String): Uri? =
        save(context, source, displayName, "video/mp4")

    private fun save(context: Context, source: File, displayName: String, mime: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = if (mime.startsWith("video")) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val uri = context.contentResolver.insert(collection, values) ?: return null
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output, 128 * 1024) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                source.delete()
                uri
            } catch (e: Exception) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                null
            }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
            if (!dir.exists() && !dir.mkdirs()) return null
            val dest = File(dir, displayName)
            runCatching {
                source.copyTo(dest, overwrite = true)
                source.delete()
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
                Uri.fromFile(dest)
            }.getOrNull()
        }
    }

    fun delete(context: Context, uri: Uri): Boolean {
        return runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
    }

    fun loadThumbnail(context: Context, uri: Uri, size: Int = 300): Bitmap? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(size, size), null)
            } else {
                val options = BitmapFactory.Options().apply { inSampleSize = 8 }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, options)
                }
            }
        }.getOrNull()
    }

    fun openBitmap(resolver: ContentResolver, uri: Uri, maxPixels: Long = 20_000_000L): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 0 &&
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > maxPixels
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    fun openVideoFrame(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.getFrameAtTime(0)
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    /** Measured frame rate of a saved clip, or null when the platform cannot report it. */
    fun videoFrameRate(context: Context, uri: Uri): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val frames = retriever
                    .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                    ?.toLongOrNull() ?: return null
                val durationMs = retriever
                    .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: return null
                if (frames <= 0 || durationMs <= 0) null
                else (frames * 1000.0 / durationMs).toInt()
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }
}
