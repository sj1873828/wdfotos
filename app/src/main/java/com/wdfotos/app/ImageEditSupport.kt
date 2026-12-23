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

// Piezas compartidas por el editor de imágenes y por las acciones
// Copiar / Mapa / Redimensionar: decodificar respetando la orientación
// EXIF, leer el GPS EXIF y guardar copias nuevas en Pictures/wdFotos
// sin pisar nunca el original. Implementación propia con Views/Canvas
// y APIs de Android, sin librerías de edición.
object ImageEditSupport {

    data class SavedCopy(
        val uri: Uri,
        val name: String,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val mimeType: String
    )

    // Dimensiones reales de la imagen ya orientada (ancho/alto se
    // intercambian si el EXIF gira 90/270 grados).
    fun orientedSize(open: () -> InputStream?): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val orientation = exifOrientation(open)
        return if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        ) {
            bounds.outHeight to bounds.outWidth
        } else {
            bounds.outWidth to bounds.outHeight
        }
    }

    // Decodifica con muestreo para que el lado mayor no pase de
    // maxSide y aplica la orientación EXIF.
    fun decodeOriented(open: () -> InputStream?, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        var width = bounds.outWidth
        var height = bounds.outHeight
        while (max(width, height) / 2 >= maxSide) {
            width /= 2
            height /= 2
            sample *= 2
        }
        var bitmap = open()?.use {
            BitmapFactory.decodeStream(
                it, null, BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } ?: return null
        bitmap = orient(bitmap, exifOrientation(open))
        val largest = max(bitmap.width, bitmap.height)
        if (largest > maxSide) {
            val scale = maxSide.toFloat() / largest
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        return bitmap
    }

    // Decodifica lo justo para redimensionar a targetW x targetH sin
    // cargar la foto entera si el destino es mucho más pequeño.
    fun decodeForResize(
        open: () -> InputStream?, targetW: Int, targetH: Int
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val orientation = exifOrientation(open)
        val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val srcW = if (rotated) bounds.outHeight else bounds.outWidth
        val srcH = if (rotated) bounds.outWidth else bounds.outHeight
        var sample = 1
        var width = srcW
        var height = srcH
        while (width / 2 >= targetW && height / 2 >= targetH) {
            width /= 2
            height /= 2
            sample *= 2
        }
        var bitmap = open()?.use {
            BitmapFactory.decodeStream(
                it, null, BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } ?: return null
        bitmap = orient(bitmap, orientation)
        if (bitmap.width != targetW || bitmap.height != targetH) {
            val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        return bitmap
    }

    // Coordenadas GPS del EXIF (latitud, longitud) o null si la foto
    // no las lleva o Android las ha redactado por falta de permiso.
    fun exifLatLong(open: () -> InputStream?): Pair<Double, Double>? {
        return try {
            val exif = open()?.use { ExifInterface(it) } ?: return null
            val latLong = exif.latLong ?: return null
            if (latLong.size < 2) return null
            val lat = latLong[0].toDouble()
            val lon = latLong[1].toDouble()
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            if (lat == 0.0 && lon == 0.0) return null
            lat to lon
        } catch (e: Exception) {
            null
        }
    }

    private fun exifOrientation(open: () -> InputStream?): Int = try {
        open()?.use {
            ExifInterface(it).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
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

    // Guarda una copia nueva en Pictures/wdFotos. El nombre lleva
    // sufijo y marca de tiempo, así que nunca pisa el original ni
    // una copia anterior. PNG si el origen era PNG (conserva la
    // transparencia); JPEG calidad 92 en el resto.
    fun saveCopy(
        context: Context,
        sourceName: String,
        suffix: String,
        bitmap: Bitmap,
        preferPng: Boolean
    ): SavedCopy {
        val usePng = preferPng
        val extension = if (usePng) "png" else "jpg"
        val mimeType = if (usePng) "image/png" else "image/jpeg"
        val base = sourceName.substringBeforeLast('.', sourceName)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifEmpty { "imagen" }
        val name = base + "_" + suffix + "_" + System.currentTimeMillis() +
            "." + extension
        var toEncode = bitmap
        var flattened: Bitmap? = null
        if (!usePng && bitmap.hasAlpha()) {
            flattened = Bitmap.createBitmap(
                bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888
            )
            Canvas(flattened).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, null)
            }
            toEncode = flattened
        }
        val output = ByteArrayOutputStream()
        val format = if (usePng) Bitmap.CompressFormat.PNG
            else Bitmap.CompressFormat.JPEG
        val ok = toEncode.compress(format, 92, output)
        flattened?.recycle()
        if (!ok) throw Exception("No se pudo codificar la imagen")
        val bytes = output.toByteArray()
        val uri = saveToGallery(context, name, mimeType, bytes)
            ?: throw Exception("No se pudo guardar $name en Pictures/wdFotos")
        return SavedCopy(
            uri, name, bytes.size.toLong(), bitmap.width, bitmap.height, mimeType
        )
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
