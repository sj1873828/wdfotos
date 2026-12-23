package com.wdfotos.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class CompressionPreset(
    val mode: String,
    val maxSide: Int,
    val quality: Int,
    val format: String
) {
    val isOriginal: Boolean get() = mode == "original"
    val extension: String get() = if (format == "webp") "webp" else "jpg"
    val mimeType: String get() = if (format == "webp") "image/webp" else "image/jpeg"
}

data class CompressedImage(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int
)

object ImageCompression {
    fun preset(context: Context): CompressionPreset {
        val prefs = context.getSharedPreferences("wdfotos", Context.MODE_PRIVATE)
        return when (prefs.getString("compressionMode", "high")) {
            "original" -> CompressionPreset("original", 0, 100, "jpeg")
            "medium" -> CompressionPreset("medium", 1920, 85, "jpeg")
            "custom" -> CompressionPreset(
                "custom",
                prefs.getInt("compressionMaxSide", 2560).coerceIn(320, 12000),
                prefs.getInt("compressionQuality", 90).coerceIn(1, 100),
                if (prefs.getString("compressionFormat", "jpeg") == "webp") {
                    "webp"
                } else {
                    "jpeg"
                }
            )
            else -> CompressionPreset("high", 2560, 90, "jpeg")
        }
    }

    fun applyToUpload(context: Context): Boolean =
        context.getSharedPreferences("wdfotos", Context.MODE_PRIVATE)
            .getBoolean("compressionUpload", false)

    fun compressToGallery(
        context: Context,
        sourceName: String,
        originalSize: Long,
        open: () -> InputStream?,
        preset: CompressionPreset
    ): CompressedImage? {
        val bytes = compressBytes(open, preset) ?: return null
        if (originalSize > 0 && bytes.size >= originalSize) return null
        val base = sourceName.substringBeforeLast('.', sourceName)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifEmpty { "imagen" }
        val name = base + "_comprimida_" + System.currentTimeMillis() +
            "." + preset.extension
        val uri = saveToGallery(context, name, preset.mimeType, bytes)
            ?: throw Exception("No se pudo guardar $name en la galería")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return CompressedImage(
            uri, name, bytes.size.toLong(), bounds.outWidth, bounds.outHeight
        )
    }

    private fun compressBytes(
        open: () -> InputStream?,
        preset: CompressionPreset
    ): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw Exception("No se pudo leer la imagen")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        var width = bounds.outWidth
        var height = bounds.outHeight
        while (max(width, height) / 2 >= preset.maxSide) {
            width /= 2
            height /= 2
            sample *= 2
        }
        var bitmap = open()?.use {
            BitmapFactory.decodeStream(
                it, null, BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } ?: throw Exception("No se pudo decodificar la imagen")
        val orientation = try {
            open()?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        bitmap = orient(bitmap, orientation)
        val largest = max(bitmap.width, bitmap.height)
        if (largest > preset.maxSide) {
            val scale = preset.maxSide.toFloat() / largest
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        if (preset.format == "jpeg" && bitmap.hasAlpha()) {
            val flat = Bitmap.createBitmap(
                bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888
            )
            Canvas(flat).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, null)
            }
            bitmap.recycle()
            bitmap = flat
        }
        val format = if (preset.format == "webp") {
            if (Build.VERSION.SDK_INT >= 30) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        } else {
            Bitmap.CompressFormat.JPEG
        }
        val output = ByteArrayOutputStream()
        val ok = bitmap.compress(format, preset.quality, output)
        bitmap.recycle()
        return if (ok) output.toByteArray() else null
    }

    private fun orient(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        val result = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
        )
        if (result !== bitmap) bitmap.recycle()
        return result
    }

    private fun saveToGallery(
        context: Context,
        name: String,
        mimeType: String,
        bytes: ByteArray
    ): Uri? {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/wdFotos"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return null
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw Exception("Sin destino de escritura")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                return uri
            } catch (e: Exception) {
                context.contentResolver.delete(uri, null, null)
                throw e
            }
        }
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "wdFotos"
        ).apply { mkdirs() }
        val file = File(dir, name)
        file.writeBytes(bytes)
        MediaScannerConnection.scanFile(
            context, arrayOf(file.absolutePath), arrayOf(mimeType), null
        )
        return Uri.fromFile(file)
    }
}
