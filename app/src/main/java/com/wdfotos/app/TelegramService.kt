package com.wdfotos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class TelegramUploadResult(
    var uploaded: Int = 0,
    var skipped: Int = 0,
    var failed: Int = 0,
    val errors: MutableList<String> = mutableListOf()
)

// Subida a Telegram como en pho 1.0.9: cuenta cliente (TDLib, hasta
// 2 GB) si la sesión está lista y, si no, Bot API (50 MB). Todo como
// documento con nombre opaco <24 hex>.bin y sin texto en el pie, la
// preview pequeña primero y el original después; registro en el
// índice local unido a chat+mensaje con su preview interna. Un
// fallo de preview nunca aborta la subida. Cifrado: el vídeo nuevo
// va en WDF2 por bloques (streaming al reproducir, formato común
// con ytdltel) y la imagen nueva y la preview siguen en WDF1 como
// en pho; la lectura acepta ambos. WebDAV y la copia .wdfotos no
// cambian: WDF1 intacto.
object TelegramService {

    private const val MAX_BOT_BYTES = 50L * 1024 * 1024
    private val opaquePattern = Regex("^[0-9a-f]{24}\\.bin$")

    private fun iso(epochSeconds: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(epochSeconds * 1000))
    }

    private fun useClient(context: Context): Boolean {
        if (!TelegramSettings.clientConfigured(context)) return false
        return TdTelegram.ensureAuthorized(context)
    }

    fun uploadItems(
        context: Context,
        items: List<MediaItem>,
        onlyNew: Boolean,
        onProgress: (Int, Int, Int) -> Unit
    ): TelegramUploadResult {
        if (!TelegramSettings.configured(context)) {
            throw Exception("Telegram no está configurado: Ajustes → Telegram.")
        }
        val encrypt = TelegramSettings.encryptByDefault(context)
        val password = TelegramSettings.encryptionPassword(context)
        if (encrypt && password.isEmpty()) {
            throw Exception(
                "Cifrado activado sin contraseña: pon la contraseña de cifrado " +
                    "en Ajustes → Telegram. No se sube nada en claro."
            )
        }
        TelegramIndex.load(context)
        val client = useClient(context)
        if (!client && !TelegramSettings.botConfigured(context)) {
            throw Exception(
                "Sesión de Telegram no iniciada: inicia sesión en Ajustes → Telegram."
            )
        }
        val result = TelegramUploadResult()
        var done = 0
        for (item in items) {
            try {
                if (uploadOne(context, item, encrypt, password, onlyNew, client)) {
                    result.uploaded++
                } else {
                    result.skipped++
                }
            } catch (e: Exception) {
                result.failed++
                result.errors.add("${item.name}: ${e.message}")
                TelegramIndex.recordError("${item.name}: ${e.message}")
            }
            done++
            onProgress(done, items.size, result.failed)
        }
        return result
    }

    private fun uploadOne(
        context: Context,
        item: MediaItem,
        encrypt: Boolean,
        password: String,
        skipIfKnown: Boolean,
        client: Boolean
    ): Boolean {
        // Archivo verificado fresco por su identificador: se copia desde
        // el URI de MediaStore y se compara el tamaño con el declarado;
        // si no coincide se falla en visible, nunca se sube otro.
        val date = iso(item.dateAdded)
        val fingerprint = "${item.name}|$date|${item.sizeBytes}"
        if (skipIfKnown && TelegramIndex.containsFingerprint(fingerprint)) return false
        val maxBytes = if (client) TdTelegram.MAX_FILE_BYTES else MAX_BOT_BYTES
        if (item.sizeBytes > maxBytes) {
            throw Exception("archivo mayor de ${if (client) "2 GB" else "50 MB (bot)"}")
        }
        val cacheDir = File(context.cacheDir, "telegram_upload").apply { mkdirs() }
        val remoteName = TelegramSettings.opaqueName()
        val previewRemoteName = TelegramSettings.opaqueName()
        val originalFile = File(cacheDir, remoteName)
        val previewFile = File(cacheDir, previewRemoteName)
        var previewSent: TelegramSent? = null
        var previewJpeg: ByteArray? = null
        try {
            // 1) Preview pequeña desde el archivo verificado.
            previewJpeg = makePreview(context, item)
            if (previewJpeg != null) {
                val payload = if (encrypt) {
                    WdfCrypto.encryptBytes(previewJpeg, password)
                } else {
                    previewJpeg
                }
                try {
                    previewSent = sendPayload(
                        context, client, payload, previewFile, previewRemoteName
                    )
                } catch (e: Exception) {
                    TelegramIndex.recordError(
                        "Preview de «${item.name}» no subida: ${e.message}"
                    )
                    previewSent = null
                }
            }
            // 2) Original como documento opaco, cifrado por trozos.
            // Vídeo cifrado nuevo: WDF2 por bloques para reproducirlo
            // en streaming; imagen cifrada: WDF1 como hasta ahora.
            val useWdf2 = encrypt && item.isVideo && item.sizeBytes > 0
            val input = context.contentResolver.openInputStream(item.uri)
                ?: throw Exception("archivo local no disponible")
            var copied = 0L
            input.use { stream ->
                originalFile.outputStream().use { out ->
                    if (encrypt) {
                        // Se cuenta lo leído envolviendo el flujo.
                        val counting = CountingInputStream(stream) { copied += it }
                        if (useWdf2) {
                            WdfCrypto.encryptStreamV2(
                                counting, out, password, item.sizeBytes
                            )
                        } else {
                            WdfCrypto.encryptStream(counting, out, password)
                        }
                    } else {
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            copied += n
                        }
                    }
                }
            }
            if (item.sizeBytes > 0 && copied != item.sizeBytes) {
                throw Exception(
                    "el archivo leído ($copied bytes) no coincide con el " +
                        "seleccionado (${item.sizeBytes} bytes); no se sube"
                )
            }
            if (originalFile.length() > maxBytes) {
                throw Exception("archivo mayor de ${if (client) "2 GB" else "50 MB (bot)"}")
            }
            val sent = if (client) {
                TdTelegram.sendDocument(
                    context, originalFile,
                    TelegramSettings.targetChatId(context),
                    TelegramSettings.topicId(context)
                )
            } else {
                botSendDocument(context, originalFile, remoteName)
            }
            // 3) Registro en el índice aunque la preview fallara.
            val chatId = if (client) sent.chatId else null
            val thumbFile = if (previewJpeg != null && chatId != null) {
                try {
                    TelegramIndex.savePreview(context, chatId, sent.messageId, previewJpeg)
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            TelegramIndex.upsert(
                context,
                TelegramEntry(
                    key = "${TelegramSettings.deviceId(context)}:${item.id}",
                    localId = item.id.toString(),
                    name = item.name,
                    date = date,
                    uploadedAt = iso(System.currentTimeMillis() / 1000),
                    deviceId = TelegramSettings.deviceId(context),
                    deviceName = TelegramSettings.deviceName(),
                    encrypted = encrypt,
                    topicId = TelegramSettings.topicId(context),
                    size = item.sizeBytes,
                    mimeType = item.mimeType,
                    originalMessageId = sent.messageId,
                    originalFileId = sent.fileId,
                    originalFileUniqueId = sent.fileUniqueId,
                    previewMessageId = previewSent?.messageId,
                    previewFileId = previewSent?.fileId,
                    remoteName = remoteName,
                    chatId = chatId,
                    chatTitle = TelegramSettings.targetChatTitle(context)
                        .takeIf { it.isNotEmpty() },
                    thumbFile = thumbFile,
                    viaClient = client,
                    format = when {
                        !encrypt -> null
                        useWdf2 -> "WDF2"
                        else -> "WDF1"
                    },
                    streaming = if (encrypt) useWdf2 else null
                )
            )
            return true
        } finally {
            originalFile.delete()
            previewFile.delete()
        }
    }

    private class CountingInputStream(
        private val inner: java.io.InputStream,
        private val onRead: (Int) -> Unit
    ) : java.io.InputStream() {
        override fun read(): Int {
            val value = inner.read()
            if (value >= 0) onRead(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val n = inner.read(buffer, offset, length)
            if (n > 0) onRead(n)
            return n
        }
    }

    private fun sendPayload(
        context: Context,
        client: Boolean,
        payload: ByteArray,
        tmpFile: File,
        remoteName: String
    ): TelegramSent {
        tmpFile.writeBytes(payload)
        return if (client) {
            TdTelegram.sendDocument(
                context, tmpFile,
                TelegramSettings.targetChatId(context),
                TelegramSettings.topicId(context)
            )
        } else {
            botSendDocument(context, tmpFile, remoteName)
        }
    }

    // Preview JPEG pequeña (320 px) del propio archivo seleccionado.
    private fun makePreview(context: Context, item: MediaItem): ByteArray? {
        return try {
            val bitmap = if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(item.uri, Size(320, 320), null)
            } else {
                Thumbnails.decodeSampled(context, item.uri, 320)
            } ?: return null
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out)
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    // Bot API: sendDocument multipart, sin caption, nombre opaco.
    private fun botSendDocument(
        context: Context, file: File, remoteName: String
    ): TelegramSent {
        val token = TelegramSettings.botToken(context)
        val boundary = "wdFotos" + System.currentTimeMillis()
        val url = URL("https://api.telegram.org/bot$token/sendDocument")
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 30_000
        connection.readTimeout = 5 * 60_000
        connection.setRequestProperty(
            "Content-Type", "multipart/form-data; boundary=$boundary"
        )
        connection.outputStream.use { out ->
            fun field(name: String, value: String) {
                out.write(
                    ("--$boundary\r\nContent-Disposition: form-data; " +
                        "name=\"$name\"\r\n\r\n$value\r\n")
                        .toByteArray(Charsets.UTF_8)
                )
            }
            field("chat_id", TelegramSettings.botChatId(context))
            TelegramSettings.topicId(context)?.let { field("message_thread_id", it.toString()) }
            out.write(
                ("--$boundary\r\nContent-Disposition: form-data; name=\"document\"; " +
                    "filename=\"$remoteName\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                    .toByteArray(Charsets.UTF_8)
            )
            file.inputStream().use { it.copyTo(out) }
            out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }
        val body = try {
            connection.inputStream.bufferedReader().readText()
        } catch (e: Exception) {
            connection.errorStream?.bufferedReader()?.readText() ?: throw e
        }
        val json = JSONObject(body)
        if (!json.optBoolean("ok")) {
            throw Exception("Telegram (bot): ${json.optString("description", body)}")
        }
        val result = json.optJSONObject("result")
        val document = result?.optJSONObject("document")
        return TelegramSent(
            messageId = result?.optLong("message_id") ?: 0L,
            chatId = 0L,
            fileId = document?.optString("file_id")?.takeIf { it.isNotEmpty() },
            fileUniqueId = document?.optString("file_unique_id")?.takeIf { it.isNotEmpty() }
        )
    }

    // Borrado de una entrada como en pho: mensaje original y preview,
    // por la vía que la subió primero y la otra de respaldo (ids del
    // bot convertidos <<20 para TDLib). La entrada local se retira
    // siempre; devuelve false si Telegram no confirmó el borrado.
    fun deleteEntry(context: Context, entry: TelegramEntry): Boolean {
        val chatId = entry.chatId ?: TelegramSettings.botChatId(context)
            .toLongOrNull() ?: 0L
        val ids = listOfNotNull(entry.originalMessageId, entry.previewMessageId)
            .filter { it != 0L }
        var confirmed = ids.isEmpty()
        if (ids.isNotEmpty() && chatId != 0L) {
            val fromBot = entry.viaClient == false ||
                (entry.viaClient == null && entry.chatTitle == null)
            fun viaBot(): Boolean {
                val token = TelegramSettings.botToken(context)
                if (token.isEmpty()) return false
                var ok = true
                for (id in ids) {
                    try {
                        val url = URL(
                            "https://api.telegram.org/bot$token/deleteMessage" +
                                "?chat_id=$chatId&message_id=$id"
                        )
                        val connection = url.openConnection() as HttpURLConnection
                        connection.connectTimeout = 30_000
                        connection.readTimeout = 30_000
                        val body = try {
                            connection.inputStream.bufferedReader().readText()
                        } catch (e: Exception) {
                            connection.errorStream?.bufferedReader()?.readText() ?: ""
                        }
                        if (!JSONObject(body).optBoolean("ok")) ok = false
                    } catch (e: Exception) {
                        ok = false
                    }
                }
                return ok
            }
            fun viaClient(shift: Boolean): Boolean {
                if (!TelegramSettings.clientConfigured(context)) return false
                return try {
                    if (!TdTelegram.ensureAuthorized(context)) return false
                    val tdIds = ids.map { if (shift) it shl 20 else it }
                        .toLongArray()
                    TdTelegram.deleteMessages(chatId, tdIds)
                    true
                } catch (e: Exception) {
                    false
                }
            }
            confirmed = if (fromBot) {
                viaBot() || viaClient(shift = true) || viaClient(shift = false)
            } else {
                viaClient(shift = false) || viaBot()
            }
        }
        TelegramIndex.remove(context, entry.key)
        return confirmed
    }

    fun testBot(context: Context): String {
        val token = TelegramSettings.botToken(context)
        val url = URL("https://api.telegram.org/bot$token/getMe")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        val body = connection.inputStream.bufferedReader().readText()
        val json = JSONObject(body)
        if (!json.optBoolean("ok")) {
            throw Exception("Telegram (bot): ${json.optString("description", body)}")
        }
        val result = json.optJSONObject("result")
        return result?.optString("username")?.takeIf { it.isNotEmpty() }
            ?: result?.optString("first_name") ?: ""
    }

    // Marca en el índice el formato detectado por la cabecera, si la
    // entrada sigue en él; así una entrada antigua o reconstruida
    // queda clasificada tras abrirla una vez.
    private fun rememberFormat(
        context: Context, entry: TelegramEntry, format: String?
    ) {
        try {
            TelegramIndex.load(context)
            val current = TelegramIndex.entries.firstOrNull { it.key == entry.key }
                ?: return
            val streaming = format == "WDF2"
            val mime = if (format == "WDF2" &&
                !(current.mimeType ?: "").startsWith("video/")
            ) "video/mp4" else current.mimeType
            if (current.format != format || current.streaming != streaming ||
                current.mimeType != mime
            ) {
                TelegramIndex.upsert(
                    context,
                    current.copy(
                        encrypted = format != null || current.encrypted,
                        format = format,
                        streaming = streaming,
                        mimeType = mime
                    )
                )
            }
        } catch (e: Exception) {
        }
    }

    // Candidatos de chat e id para resolver una entrada: el índice
    // puede venir de pho, del bot (id Bot API, en TDLib <<20), de la
    // cuenta (id TDLib ya desplazado) o reconstruido, y el destino
    // pudo cambiar. El orden respeta viaClient cuando se conoce.
    private fun chatCandidates(
        context: Context, entry: TelegramEntry
    ): List<Long> {
        val chats = LinkedHashSet<Long>()
        entry.chatId?.let { if (it != 0L) chats.add(it) }
        val target = TelegramSettings.targetChatId(context)
        if (target != 0L) chats.add(target)
        TelegramSettings.botChatId(context).toLongOrNull()?.let {
            if (it != 0L) chats.add(it)
        }
        return chats.toList()
    }

    private fun messageCandidates(entry: TelegramEntry): List<Long> {
        val messageId = entry.originalMessageId ?: return emptyList()
        val shifted = messageId shl 20
        val unshifted = if (messageId != 0L && messageId % (1L shl 20) == 0L) {
            messageId shr 20
        } else {
            null
        }
        return when (entry.viaClient) {
            false -> listOfNotNull(shifted, messageId, unshifted)
            true -> listOfNotNull(messageId, shifted, unshifted)
            null -> listOfNotNull(messageId, shifted, unshifted)
        }.distinct()
    }

    // Guarda en el índice la identidad confirmada por TDLib si la
    // guardada no era la real (chat o id corregidos al abrir).
    private fun rememberResolved(
        context: Context, entry: TelegramEntry,
        chatId: Long, messageId: Long
    ) {
        try {
            if (chatId == 0L || messageId == 0L) return
            if (entry.chatId == chatId &&
                entry.originalMessageId == messageId &&
                entry.viaClient == true
            ) {
                return
            }
            TelegramIndex.load(context)
            val current = TelegramIndex.entries.firstOrNull {
                it.key == entry.key
            } ?: return
            TelegramIndex.upsert(
                context,
                current.copy(
                    chatId = chatId,
                    originalMessageId = messageId,
                    viaClient = true
                )
            )
        } catch (e: Exception) {
        }
    }

    // Abre un vídeo cifrado WDF2 en streaming: pide a Telegram solo
    // la cabecera (44 bytes) para confirmar el formato y arranca el
    // servidor local que irá pidiendo los bloques necesarios.
    // Devuelve la URI local, o null si no es WDF2 (vídeo antiguo
    // WDF1 o sin cifrar: se descarga entero como hasta ahora). La
    // detección es por cabecera aunque el índice no lo sepa.
    fun openVideoStream(context: Context, entry: TelegramEntry): String? {
        // No fiarse de isVideo: entradas reconstruidas pueden venir
        // sin MIME ni extensión y ser vídeo. La cabecera WDF2 manda;
        // una imagen WDF1 devuelve null y se abre como imagen.
        if (entry.format == "WDF1" && entry.isVideo) return null
        if (!entry.encrypted && entry.format != "WDF2") return null
        val password = TelegramSettings.encryptionPassword(context)
        if (password.isEmpty()) {
            throw Exception("Archivo cifrado sin contraseña en Ajustes → Telegram.")
        }
        if (!useClient(context)) {
            throw Exception("Sesión de Telegram no iniciada: Ajustes → Telegram.")
        }
        entry.originalMessageId
            ?: throw Exception("La entrada no tiene mensaje de Telegram.")
        val handle = TdTelegram.openMessageFile(
            chatCandidates(context, entry), messageCandidates(entry)
        )
        rememberResolved(context, entry, handle.chatId, handle.messageId)
        val head = TdTelegram.downloadRange(
            handle, 0L, WdfCrypto.WDF2_HEADER_SIZE.toLong()
        )
        if (WdfCrypto.isWdf1(head)) {
            rememberFormat(context, entry, "WDF1")
            return null
        }
        if (!WdfCrypto.isWdf2(head)) return null
        val header = WdfCrypto.parseWdf2Header(head, handle.size)
        if (handle.size > 0 && header.encryptedSize != handle.size) {
            throw Exception(
                "Vídeo WDF2 incompleto en Telegram: su tamaño no cuadra " +
                    "con la cabecera cifrada."
            )
        }
        rememberFormat(context, entry, "WDF2")
        return WdfStreamServer.start(
            handle, header, password, entry.mimeType ?: "video/mp4"
        )
    }

    data class DetectedMedia(val isVideo: Boolean, val mime: String, val ext: String)

    // Tipo real por magic bytes del archivo ya descifrado, sin
    // depender del índice (nombre .bin, MIME ausente o erróneo).
    fun detectMedia(file: File): DetectedMedia? {
        val head = ByteArray(32)
        val n = try {
            file.inputStream().use { it.read(head) }
        } catch (e: Exception) { 0 }
        if (n < 4) return null
        fun ascii(from: Int, len: Int) =
            String(head, from, minOf(len, maxOf(0, n - from)), Charsets.US_ASCII)
        fun bytes(vararg values: Int) =
            values.indices.all { head[it] == values[it].toByte() }
        return when {
            n >= 12 && ascii(4, 4) == "ftyp" -> {
                val brand = ascii(8, 4).lowercase()
                when {
                    brand.startsWith("heic") || brand.startsWith("heix") ||
                        brand.startsWith("mif1") || brand.startsWith("heim") ->
                        DetectedMedia(false, "image/heic", "heic")
                    brand.startsWith("avif") ->
                        DetectedMedia(false, "image/avif", "avif")
                    brand.startsWith("qt") ->
                        DetectedMedia(true, "video/quicktime", "mov")
                    brand.startsWith("3gp") ->
                        DetectedMedia(true, "video/3gpp", "3gp")
                    else -> DetectedMedia(true, "video/mp4", "mp4")
                }
            }
            bytes(0x1A, 0x45, 0xDF, 0xA3) ->
                DetectedMedia(true, "video/x-matroska", "mkv")
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "AVI " ->
                DetectedMedia(true, "video/x-msvideo", "avi")
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" ->
                DetectedMedia(false, "image/webp", "webp")
            bytes(0xFF, 0xD8, 0xFF) -> DetectedMedia(false, "image/jpeg", "jpg")
            bytes(0x89, 0x50, 0x4E, 0x47) -> DetectedMedia(false, "image/png", "png")
            ascii(0, 4) == "GIF8" -> DetectedMedia(false, "image/gif", "gif")
            ascii(0, 2) == "BM" -> DetectedMedia(false, "image/bmp", "bmp")
            else -> null
        }
    }

    private fun rememberDetected(
        context: Context, entry: TelegramEntry, detected: DetectedMedia
    ) {
        try {
            TelegramIndex.load(context)
            val current = TelegramIndex.entries.firstOrNull { it.key == entry.key }
                ?: return
            if (current.mimeType != detected.mime) {
                TelegramIndex.upsert(context, current.copy(mimeType = detected.mime))
            }
        } catch (e: Exception) { }
    }

    // Descarga entera el original de una entrada y lo descifra si
    // lleva WDF1 o WDF2. Devuelve un archivo en caché listo para
    // compartir, cifrar la selección o abrir un vídeo antiguo.
    fun downloadEntry(
        context: Context,
        entry: TelegramEntry,
        onProgress: (Long, Long) -> Unit
    ): File {
        if (!useClient(context)) {
            throw Exception("Sesión de Telegram no iniciada: Ajustes → Telegram.")
        }
        val messageId = entry.originalMessageId
            ?: throw Exception("La entrada no tiene mensaje de Telegram.")
        val (path, resolved) = TdTelegram.downloadMessageFile(
            chatCandidates(context, entry), messageCandidates(entry),
            onProgress
        )
        rememberResolved(
            context, entry, resolved.chatId, resolved.messageId
        )
        val downloaded = File(path)
        if (!downloaded.isFile || downloaded.length() == 0L) {
            throw Exception("Telegram: el archivo descargado no está en el dispositivo; inténtalo de nuevo.")
        }
        val outDir = File(context.cacheDir, "telegram_open").apply { mkdirs() }
        // Nombre único por mensaje y con la extensión real: si el
        // descifrado queda como .bin o sin extensión, VideoView no
        // reconoce el vídeo y no reproduce. La extensión sale del
        // nombre original o del MIME guardado en el índice.
        var safeName = entry.name.ifEmpty { "telegram" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val videoExts = setOf("mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp")
        val imageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif")
        val currentExt = safeName.substringAfterLast('.', "").lowercase()
        val mimeExt = (entry.mimeType ?: "").substringAfter('/', "")
            .substringBefore(';').lowercase()
        val wantedExt = when {
            entry.isVideo && currentExt !in videoExts ->
                if (mimeExt in videoExts) mimeExt else "mp4"
            !entry.isVideo && currentExt !in imageExts ->
                if (mimeExt in imageExts) mimeExt else "jpg"
            else -> null
        }
        if (wantedExt != null) {
            safeName = safeName.substringBeforeLast('.', safeName) + "." + wantedExt
        }
        val outFile = File(outDir, "${messageId}_$safeName")
        val head = WdfCrypto.head(downloaded)
        if (WdfCrypto.isEncrypted(head)) {
            rememberFormat(
                context, entry,
                if (WdfCrypto.isWdf2(head)) "WDF2" else "WDF1"
            )
            val password = TelegramSettings.encryptionPassword(context)
            if (password.isEmpty()) {
                throw Exception("Archivo cifrado sin contraseña en Ajustes → Telegram.")
            }
            try {
                downloaded.inputStream().use { input ->
                    outFile.outputStream().use { out ->
                        WdfCrypto.decryptStream(input, out, password)
                    }
                }
            } catch (e: javax.crypto.AEADBadTagException) {
                outFile.delete()
                val detail = "Descifrado fallido de «${entry.name}» " +
                    "(${if (WdfCrypto.isWdf2(head)) "WDF2" else "WDF1"}, " +
                    "descargados ${downloaded.length()} bytes, " +
                    "chat ${resolved.chatId}, mensaje ${resolved.messageId})"
                TelegramIndex.recordError(detail)
                throw Exception(
                    "No se pudo descifrar: contraseña de cifrado " +
                        "incorrecta o archivo dañado en Telegram. " +
                        "Comprueba la contraseña en Ajustes → Telegram."
                )
            }
        } else {
            downloaded.inputStream().use { input ->
                outFile.outputStream().use { out -> input.copyTo(out) }
            }
        }
        if (!outFile.isFile || outFile.length() == 0L) {
            throw Exception("Telegram: no se pudo preparar el archivo para abrirlo.")
        }
        // Tipo real por contenido: si el índice decía imagen pero
        // es vídeo (o al revés), manda el archivo descifrado, se
        // renombra con su extensión y el índice queda corregido.
        val detected = detectMedia(outFile)
        var openFile = outFile
        if (detected != null) {
            rememberDetected(context, entry, detected)
            if (!openFile.name.lowercase().endsWith("." + detected.ext)) {
                val renamed = File(
                    outDir,
                    openFile.name.substringBeforeLast('.', openFile.name) +
                        "." + detected.ext
                )
                if (renamed.exists()) renamed.delete()
                if (openFile.renameTo(renamed)) openFile = renamed
            }
        }
        val actualIsVideo = detected?.isVideo ?: entry.isVideo
        // Lo abierto tiene que ser de verdad una imagen o un vídeo:
        // si no decodifica, error claro con diagnóstico en el índice
        // en vez de un visor en negro con mensaje genérico.
        val looksValid = if (actualIsVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(openFile.absolutePath)
                retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                ) != null
            } catch (e: Exception) {
                false
            } finally {
                try { retriever.release() } catch (e: Exception) { }
            }
        } else {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(openFile.absolutePath, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        }
        if (!looksValid) {
            TelegramIndex.recordError(
                "«${entry.name}» descargado (${downloaded.length()} bytes, " +
                    "cifrado=${WdfCrypto.isEncrypted(head)}) pero el " +
                    "resultado (${openFile.length()} bytes) no es " +
                    "${if (actualIsVideo) "un vídeo" else "una imagen"} " +
                    "válido; chat ${resolved.chatId}, " +
                    "mensaje ${resolved.messageId}"
            )
            throw Exception(
                "El archivo de Telegram se descargó pero no es " +
                    "${if (actualIsVideo) "un vídeo" else "una imagen"} " +
                    "válido. Detalle en Ajustes → Telegram."
            )
        }
        // Si la entrada no tenía preview, se crea ahora desde el
        // archivo ya descargado/descifrado y queda guardada en la app
        // (índice + telegram_previews), para que la rejilla de Nube la
        // muestre al volver. Un fallo aquí nunca impide abrirlo.
        val corrected = TelegramIndex.entries.firstOrNull { it.key == entry.key }
            ?: entry.copy(mimeType = detected?.mime ?: entry.mimeType)
        ensurePreviewFromDownloaded(context, corrected, openFile)
        return openFile
    }


    // Crea y guarda la preview de una entrada de Telegram a partir
    // del archivo descargado (imagen o fotograma del vídeo), solo si
    // todavía no tiene una en el dispositivo. Actualiza el índice y
    // dispara la réplica WebDAV si está configurada.
    private fun ensurePreviewFromDownloaded(
        context: Context, entry: TelegramEntry, file: File
    ) {
        try {
            TelegramIndex.load(context)
            val current = TelegramIndex.entries.firstOrNull { it.key == entry.key }
                ?: entry
            if (TelegramIndex.previewFile(context, current) != null) return
            val bitmap = if (current.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.getFrameAtTime(
                        1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    ) ?: retriever.getFrameAtTime(
                        0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                } finally {
                    try { retriever.release() } catch (e: Exception) { }
                }
            } else {
                Thumbnails.decodeSampledFile(file, 320)
            } ?: return
            val scaled = scaleToMaxSide(bitmap, 320)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            val jpeg = out.toByteArray()
            if (jpeg.isEmpty()) return
            val messageId = current.originalMessageId ?: return
            val thumbFile = TelegramIndex.savePreview(
                context, current.chatId ?: 0L, messageId, jpeg
            )
            if (current.thumbFile != thumbFile) {
                TelegramIndex.upsert(context, current.copy(thumbFile = thumbFile))
            }
            WebDavService.syncReplicaQuietly(context)
        } catch (e: Exception) {
            TelegramIndex.recordError(
                "Preview de «${entry.name}» no creada al descargar: ${e.message}"
            )
        }
    }

    private fun scaleToMaxSide(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val factor = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * factor).toInt().coerceAtLeast(1),
            (bitmap.height * factor).toInt().coerceAtLeast(1),
            true
        )
    }

    // Rescanear nube Telegram: reconstruye desde historial y crea
    // previews que falten. Imágenes y archivos ligeros se descargan;
    // vídeos grandes NO se descargan enteros para la preview (solo
    // su preview pequeña si existe en el historial), se cuentan
    // como omitidos para avisar en pantalla.
    fun rescanCloud(
        context: Context,
        onProgress: (Int, Int, String) -> Unit
    ): String {
        onProgress(0, 0, "Leyendo historial de Telegram…")
        val changed = rebuildFromHistory(context)
        TelegramIndex.load(context)
        val missing = TelegramIndex.entries.filter {
            TelegramIndex.previewFile(context, it) == null
        }
        var created = 0
        var skippedLarge = 0
        var failed = 0
        missing.forEachIndexed { index, entry ->
            onProgress(index + 1, missing.size, entry.name)
            try {
                val largeVideo = entry.isVideo && entry.size > 20L * 1024 * 1024
                if (largeVideo && entry.previewMessageId == null) {
                    skippedLarge++
                } else if (entry.previewMessageId != null &&
                    entry.chatId != null
                ) {
                    val path = TdTelegram.downloadMessageFile(
                        entry.chatId, entry.previewMessageId
                    )
                    var bytes = File(path).readBytes()
                    if (WdfCrypto.isEncrypted(bytes)) {
                        val password = TelegramSettings.encryptionPassword(context)
                        if (password.isEmpty()) throw Exception("sin contraseña")
                        bytes = WdfCrypto.decryptBytes(bytes, password)
                    }
                    val normalized = normalizeThumb(bytes)
                        ?: throw Exception("preview no válida")
                    val thumb = TelegramIndex.savePreview(
                        context, entry.chatId,
                        entry.originalMessageId ?: entry.previewMessageId,
                        normalized
                    )
                    TelegramIndex.upsert(context, entry.copy(thumbFile = thumb))
                    created++
                } else {
                    downloadEntry(context, entry) { _, _ -> }
                    if (TelegramIndex.previewFile(
                            context,
                            TelegramIndex.entries.firstOrNull {
                                it.key == entry.key
                            } ?: entry
                        ) != null
                    ) created++ else failed++
                }
            } catch (e: Exception) {
                failed++
                TelegramIndex.recordError(
                    "Rescanear «${entry.name}»: ${e.message}"
                )
            }
        }
        WebDavService.syncReplicaQuietly(context)
        return "Rescaneado: $changed entradas nuevas o completadas, " +
            "$created previews creadas" +
            (if (skippedLarge > 0) {
                ", $skippedLarge vídeos grandes omitidos sin descargar " +
                    "enteros (su preview se crea al abrirlos)"
            } else "") +
            (if (failed > 0) ", $failed fallos" else "") + "."
    }

    // Reconstruye índice y previews desde el historial del chat destino
    // (y Mensajes guardados): lo subido se reconoce por su nombre opaco
    // y la preview es el mensaje pequeño inmediatamente anterior.
    fun rebuildFromHistory(context: Context): Int {
        if (!TelegramSettings.clientConfigured(context)) {
            TelegramIndex.recordError(
                "Sin cuenta de Telegram configurada: no se puede reconstruir " +
                    "el índice desde el historial."
            )
            return 0
        }
        if (!useClient(context)) {
            TelegramIndex.recordError(
                "Sesión de Telegram no iniciada: inicia sesión en " +
                    "Ajustes → Telegram para ver las previews."
            )
            return 0
        }
        TelegramIndex.load(context)
        val chats = linkedSetOf<Long>()
        val target = TelegramSettings.targetChatId(context)
        if (target != 0L) chats.add(target)
        TelegramSettings.botChatId(context).toLongOrNull()?.let {
            if (it != 0L) chats.add(it)
        }
        TelegramIndex.entries.forEach { entry ->
            entry.chatId?.let { if (it != 0L) chats.add(it) }
        }
        try {
            chats.add(TdTelegram.savedMessagesChatId())
        } catch (e: Exception) {
        }
        var changed = 0
        for (chatId in chats) {
            val all = mutableListOf<TelegramHistoryMessage>()
            val seen = mutableSetOf<Long>()
            var from = 0L
            for (page in 0 until 5) {
                val batch = TdTelegram.chatHistoryDocuments(chatId, from, 100)
                val fresh = batch.filter { seen.add(it.messageId) }
                if (fresh.isEmpty()) break
                all.addAll(fresh)
                from = batch.last().messageId
                if (batch.size < 100) break
            }
            val candidates = all
                .filter { it.isPhoto || opaquePattern.matches(it.fileName) }
                .sortedBy { it.messageId }
            var i = 0
            while (i < candidates.size) {
                val msg = candidates[i]
                val next = candidates.getOrNull(i + 1)
                val small = msg.isPhoto ||
                    (msg.fileSize in 1..256 * 1024)
                var preview: TelegramHistoryMessage? = null
                val original: TelegramHistoryMessage
                if (small && next != null && !next.isPhoto &&
                    next.fileSize > msg.fileSize &&
                    kotlin.math.abs(next.date - msg.date) <= 600
                ) {
                    preview = msg
                    original = next
                    i += 2
                } else if (small && next == null) {
                    i++
                    continue
                } else {
                    original = msg
                    i++
                }
                val existing = TelegramIndex.entries.firstOrNull { entry ->
                    entry.chatId == chatId && entry.originalMessageId != null &&
                        (entry.originalMessageId == original.messageId ||
                            (entry.originalMessageId shl 20) == original.messageId)
                }
                var encrypted = existing?.encrypted
                    ?: TelegramSettings.encryptByDefault(context)
                var thumbFile: String? = null
                val hasThumb = existing != null &&
                    TelegramIndex.previewFile(context, existing) != null
                if (preview != null && !hasThumb) {
                    try {
                        val path = TdTelegram.downloadMessageFile(
                            chatId, preview.messageId
                        )
                        var bytes = File(path).readBytes()
                        encrypted = WdfCrypto.isEncrypted(bytes)
                        if (encrypted) {
                            val password = TelegramSettings.encryptionPassword(context)
                            if (password.isEmpty()) {
                                TelegramIndex.recordError(
                                    "Preview cifrada sin contraseña de cifrado " +
                                        "en ajustes: no se puede mostrar."
                                )
                                bytes = ByteArray(0)
                            } else {
                                bytes = WdfCrypto.decryptBytes(bytes, password)
                            }
                        }
                        val normalized = normalizeThumb(bytes)
                        if (normalized != null) {
                            thumbFile = TelegramIndex.savePreview(
                                context, chatId, original.messageId, normalized
                            )
                        }
                    } catch (e: Exception) {
                        TelegramIndex.recordError(
                            "No se pudo recuperar la preview del mensaje " +
                                "#${original.messageId}: ${e.message}"
                        )
                    }
                }
                val whenSeconds = if (original.date > 0) {
                    original.date.toLong()
                } else {
                    System.currentTimeMillis() / 1000
                }
                // Tamaño en claro: con formato conocido se calcula
                // exacto (WDF2 lleva cabecera de 44 y un tag por
                // bloque); sin conocerlo se estima como WDF1 y se
                // corrige al abrir, cuando la cabecera lo dice.
                val plainSize = when {
                    existing?.format == "WDF2" -> {
                        val plain = WdfCrypto.plainSizeFromEncryptedSizeV2(
                            original.fileSize
                        )
                        if (plain > 0) plain else existing.size
                    }
                    encrypted && original.fileSize > 48 -> original.fileSize - 48
                    else -> original.fileSize
                }
                val entry = TelegramEntry(
                    key = existing?.key ?: "tg:$chatId:${original.messageId}",
                    localId = existing?.localId ?: "",
                    name = existing?.name
                        ?: "Telegram ${iso(whenSeconds).substring(0, 10)}",
                    date = existing?.date ?: iso(whenSeconds),
                    uploadedAt = iso(whenSeconds),
                    deviceId = existing?.deviceId ?: "telegram",
                    deviceName = existing?.deviceName ?: "Telegram",
                    encrypted = encrypted,
                    topicId = existing?.topicId,
                    size = plainSize,
                    mimeType = original.mimeType
                        .takeIf { it.isNotEmpty() && it != "application/octet-stream" }
                        ?: existing?.mimeType,
                    originalMessageId = original.messageId,
                    originalFileId = existing?.originalFileId,
                    originalFileUniqueId = existing?.originalFileUniqueId,
                    previewMessageId = preview?.messageId,
                    previewFileId = existing?.previewFileId,
                    remoteName = original.fileName,
                    chatId = chatId,
                    chatTitle = if (chatId == target) {
                        TelegramSettings.targetChatTitle(context).takeIf { it.isNotEmpty() }
                    } else {
                        existing?.chatTitle
                    },
                    thumbFile = thumbFile,
                    viaClient = true,
                    format = existing?.format,
                    streaming = existing?.streaming
                )
                if (TelegramIndex.upsertReconstructed(context, entry)) changed++
            }
        }
        if (changed > 0) TelegramIndex.lastError = ""
        return changed
    }

    private fun normalizeThumb(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty()) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }
}
