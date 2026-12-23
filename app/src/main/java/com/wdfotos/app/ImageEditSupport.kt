package com.wdfotos.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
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

    data class Properties(
        val name: String, val sizeBytes: Long, val mimeType: String,
        val width: Int, val height: Int, val lines: List<Pair<String, String>>,
        val hasExif: Boolean
    )

    // Copia el origen una sola vez a caché propia. Así Editar,
    // Redimensionar y Rotar no dependen de reabrir un URI de
    // MediaStore varias veces (algunos proveedores lo deniegan o lo
    // redactan tras la primera lectura) ni de un temporal de nube
    // que otra pantalla pueda limpiar mientras se edita.
    fun materialize(context: Context, uri: Uri, name: String): File {
        if (uri.scheme == "file") {
            val file = File(uri.path ?: "")
            if (file.isFile && file.length() > 0) return file
        }
        val dir = File(context.cacheDir, "edit_sources").apply { mkdirs() }
        val safe = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifEmpty { "imagen" }
        val target = File(dir, System.currentTimeMillis().toString() + "_" + safe)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw Exception("No se pudo leer la imagen")
        input.use { stream ->
            FileOutputStream(target).use { out -> stream.copyTo(out) }
        }
        if (target.length() <= 0L) {
            target.delete()
            throw Exception("La imagen está vacía")
        }
        return target
    }

    fun decodeOriented(context: Context, uri: Uri, name: String, maxSide: Int): Bitmap? =
        try {
            decodeFileOriented(materialize(context, uri, name), maxSide)
        } catch (e: Throwable) {
            null
        }

    fun orientedSize(context: Context, uri: Uri, name: String): Pair<Int, Int>? =
        try {
            orientedSizeFile(materialize(context, uri, name))
        } catch (e: Throwable) {
            null
        }

    fun decodeForResize(
        context: Context, uri: Uri, name: String, targetW: Int, targetH: Int
    ): Bitmap? = try {
        decodeFileForResize(materialize(context, uri, name), targetW, targetH)
    } catch (e: Throwable) {
        null
    }

    private fun orientedSizeFile(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val orientation = exifOrientationFile(file)
        return if (isRotated(orientation)) {
            bounds.outHeight to bounds.outWidth
        } else {
            bounds.outWidth to bounds.outHeight
        }
    }

    private fun isRotated(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

    private fun exifOrientationFile(file: File): Int = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (e: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }

    // Decodifica desde archivo con muestreo, ImageDecoder como
    // respaldo (HEIC/AVIF/WebP animado según Android) y reintentos
    // a menor tamaño si falta memoria. Nunca carga 8192 px de golpe.
    fun decodeFileOriented(file: File, maxSide: Int): Bitmap? {
        var limit = maxSide.coerceIn(512, 4096)
        while (true) {
            try {
                val bitmap = decodeFileSampled(file, limit)
                    ?: decodeWithImageDecoder(file, limit)
                if (bitmap != null) return orient(bitmap, exifOrientationFile(file))
            } catch (e: OutOfMemoryError) {
                System.gc()
            } catch (e: Throwable) {
                // Se prueba con menos resolución abajo.
            }
            if (limit <= 512) return null
            limit /= 2
        }
    }

    private fun decodeFileSampled(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
            sample *= 2
        }
        var bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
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

    private fun decodeWithImageDecoder(file: File, maxSide: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        return try {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val largest = max(info.size.width, info.size.height)
                if (largest > maxSide) {
                    val scale = maxSide.toFloat() / largest
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1)
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: Throwable) {
            null
        }
    }

    private fun decodeFileForResize(file: File, targetW: Int, targetH: Int): Bitmap? {
        val wanted = max(targetW, targetH).coerceIn(1, 4096)
        val bitmap = decodeFileOriented(file, max(wanted, 512)) ?: return null
        if (bitmap.width == targetW && bitmap.height == targetH) return bitmap
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    // Propiedades completas estilo wdgallery: archivo, resolución,
    // fecha, cámara y datos EXIF presentes, sin inventar los que
    // falten. GPS solo si Android no lo ha redactado.
    fun properties(
        context: Context, uri: Uri, name: String, mime: String,
        knownSize: Long = 0L, extra: List<Pair<String, String>> = emptyList()
    ): Properties {
        val file = materialize(context, uri, name)
        val size = orientedSizeFile(file)
        val exif = try { ExifInterface(file.absolutePath) } catch (e: Throwable) { null }
        val lines = ArrayList<Pair<String, String>>()
        lines.add("Nombre" to name.substringAfterLast('/').ifEmpty { file.name })
        lines.add("Tamaño" to formatBytes(if (knownSize > 0) knownSize else file.length()))
        lines.add("Tipo" to mime.ifEmpty { "image/*" })
        if (size != null) lines.add("Resolución" to "${size.first} × ${size.second} px")
        lines.addAll(extra)
        var hasExif = false
        if (exif != null) {
            val fields = listOf(
                "Fecha EXIF" to listOf(
                    ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME
                ),
                "Cámara" to listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL),
                "Objetivo" to listOf(ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL),
                "Software" to listOf(ExifInterface.TAG_SOFTWARE),
                "Autor" to listOf(ExifInterface.TAG_ARTIST),
                "Copyright" to listOf(ExifInterface.TAG_COPYRIGHT),
                "Descripción" to listOf(ExifInterface.TAG_IMAGE_DESCRIPTION),
                "Exposición" to listOf(ExifInterface.TAG_EXPOSURE_TIME),
                "Apertura" to listOf(ExifInterface.TAG_F_NUMBER),
                "ISO" to listOf(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY),
                "Distancia focal" to listOf(ExifInterface.TAG_FOCAL_LENGTH),
                "Flash" to listOf(ExifInterface.TAG_FLASH),
                "Balance de blancos" to listOf(ExifInterface.TAG_WHITE_BALANCE),
                "Orientación EXIF" to listOf(ExifInterface.TAG_ORIENTATION)
            )
            for ((label, tags) in fields) {
                val value = tags.mapNotNull { tag ->
                    exif.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() }
                }.distinct().joinToString(" ")
                if (value.isNotEmpty()) {
                    lines.add(label to value)
                    hasExif = true
                }
            }
            val latLong = FloatArray(2)
            if (exif.getLatLong(latLong) &&
                !(latLong[0] == 0f && latLong[1] == 0f)
            ) {
                lines.add(
                    "Ubicación GPS" to "%.6f, %.6f".format(
                        java.util.Locale.US, latLong[0], latLong[1]
                    )
                )
                hasExif = true
            }
            val altitude = exif.getAltitude(Double.NaN)
            if (!altitude.isNaN()) {
                lines.add("Altitud" to "%.1f m".format(java.util.Locale.US, altitude))
                hasExif = true
            }
        }
        if (!hasExif) lines.add("EXIF" to "Sin datos EXIF visibles")
        return Properties(
            name, if (knownSize > 0) knownSize else file.length(), mime,
            size?.first ?: 0, size?.second ?: 0, lines, hasExif
        )
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "%.2f MB".format(
            java.util.Locale.US, bytes / (1024.0 * 1024.0)
        )
        bytes >= 1024 -> "%.1f KB".format(java.util.Locale.US, bytes / 1024.0)
        else -> "$bytes B"
    }

    // Copia limpia sin EXIF/GPS ni comentarios. JPEG/PNG/WebP se
    // limpian por segmentos sin recomprimir (misma calidad); si la
    // orientación EXIF gira la foto o el formato no admite limpieza
    // por segmentos, se re-codifica ya orientada. Original intacto.
    fun stripExif(
        context: Context, uri: Uri, name: String, mime: String
    ): SavedCopy {
        val file = materialize(context, uri, name)
        val bytes = file.readBytes()
        val orientation = exifOrientationFile(file)
        val cleaned = if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            stripMetadataSegments(bytes)
        } else {
            null
        }
        if (cleaned != null) {
            val extension = when {
                isJpeg(bytes) -> "jpg"
                isPng(bytes) -> "png"
                isWebP(bytes) -> "webp"
                else -> name.substringAfterLast('.', "jpg").lowercase()
            }
            val outMime = when (extension) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val base = name.substringAfterLast('/').substringBeforeLast('.', "imagen")
                .replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "imagen" }
            val outName = base + "_sin_exif_" + System.currentTimeMillis() + "." + extension
            val savedUri = saveToGallery(context, outName, outMime, cleaned)
                ?: throw Exception("No se pudo guardar la copia sin EXIF")
            val size = orientedSizeFile(file)
            return SavedCopy(
                savedUri, outName, cleaned.size.toLong(),
                size?.first ?: 0, size?.second ?: 0, outMime
            )
        }
        val bitmap = decodeFileOriented(file, 4096)
            ?: throw Exception("No se pudo abrir la imagen")
        try {
            return saveCopy(
                context, name, "sin_exif", bitmap,
                mime == "image/png" || name.lowercase().endsWith(".png")
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size > 8 && bytes.copyOfRange(0, 8).contentEquals(
            byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        )

    private fun isWebP(bytes: ByteArray): Boolean =
        bytes.size > 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"

    private fun stripMetadataSegments(bytes: ByteArray): ByteArray? = when {
        isJpeg(bytes) -> stripJpeg(bytes)
        isPng(bytes) -> stripPng(bytes)
        isWebP(bytes) -> stripWebP(bytes)
        else -> null
    }

    private fun stripJpeg(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        out.write(bytes, 0, 2)
        var i = 2
        while (i + 4 <= bytes.size) {
            if (bytes[i] != 0xFF.toByte()) return null
            var marker = bytes[i + 1].toInt() and 0xFF
            while (marker == 0xFF && i + 2 < bytes.size) {
                i++
                marker = bytes[i + 1].toInt() and 0xFF
            }
            if (marker == 0xDA) { // SOS: resto de imagen tal cual
                out.write(bytes, i, bytes.size - i)
                return out.toByteArray()
            }
            if (marker == 0xD9) {
                out.write(bytes, i, 2)
                return out.toByteArray()
            }
            val length = ((bytes[i + 2].toInt() and 0xFF) shl 8) or
                (bytes[i + 3].toInt() and 0xFF)
            if (length < 2 || i + 2 + length > bytes.size) return null
            val drop = marker == 0xE1 || marker == 0xED || marker == 0xFE
            if (!drop) out.write(bytes, i, 2 + length)
            i += 2 + length
        }
        return null
    }

    private fun stripPng(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        out.write(bytes, 0, 8)
        var i = 8
        val drop = setOf("eXIf", "tEXt", "iTXt", "zTXt", "tIME")
        while (i + 12 <= bytes.size) {
            val length = ((bytes[i].toInt() and 0xFF) shl 24) or
                ((bytes[i + 1].toInt() and 0xFF) shl 16) or
                ((bytes[i + 2].toInt() and 0xFF) shl 8) or
                (bytes[i + 3].toInt() and 0xFF)
            if (length < 0 || i + 12 + length > bytes.size) return null
            val type = String(bytes, i + 4, 4, Charsets.US_ASCII)
            if (type !in drop) out.write(bytes, i, 12 + length)
            i += 12 + length
            if (type == "IEND") return out.toByteArray()
        }
        return null
    }

    private fun stripWebP(bytes: ByteArray): ByteArray? {
        val body = ByteArrayOutputStream()
        body.write(bytes, 8, 4)
        var i = 12
        val drop = setOf("EXIF", "XMP ")
        while (i + 8 <= bytes.size) {
            val type = String(bytes, i, 4, Charsets.US_ASCII)
            val length = (bytes[i + 4].toInt() and 0xFF) or
                ((bytes[i + 5].toInt() and 0xFF) shl 8) or
                ((bytes[i + 6].toInt() and 0xFF) shl 16) or
                ((bytes[i + 7].toInt() and 0xFF) shl 24)
            if (length < 0 || i + 8 + length > bytes.size) return null
            val padded = length + (length and 1)
            if (type !in drop) {
                if (type == "VP8X" && length >= 1) {
                    val chunk = bytes.copyOfRange(i, i + 8 + padded)
                    chunk[8] = (chunk[8].toInt() and 0xF3).toByte()
                    body.write(chunk)
                } else {
                    body.write(bytes, i, 8 + padded)
                }
            }
            i += 8 + padded
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        val riffSize = bodyBytes.size
        out.write(riffSize and 0xFF)
        out.write((riffSize shr 8) and 0xFF)
        out.write((riffSize shr 16) and 0xFF)
        out.write((riffSize shr 24) and 0xFF)
        out.write(bodyBytes)
        return out.toByteArray()
    }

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
            val latLong = FloatArray(2)
            if (!exif.getLatLong(latLong)) return null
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
