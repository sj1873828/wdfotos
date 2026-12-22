package com.wdfotos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

// Nubes de almacenamiento y cliente WebDAV (fase 3), compatibles con
// pho: la lista de nubes vive en wd_storages_json con los mismos campos
// {id,name,drive,fields} y sin contraseñas; cada contraseña vive en el
// almacén seguro del teléfono con la clave storage_pw_<id>. Los
// archivos remotos siguen la ruta de pho AAAA/MM/DD/AAAAMMDDHHMMSS_
// nombre, con .aes al final si van cifrados en WDF1.

data class CloudStorage(
    val id: String,
    var name: String,
    val drive: String,
    val fields: MutableMap<String, String>
) {
    val isTelegram: Boolean get() = drive == "Telegram"
    val summary: String
        get() {
            if (isTelegram) return "Telegram"
            val addr = fields["url"] ?: fields["addr"] ?: ""
            val root = fields["root"] ?: fields["rootPath"] ?: ""
            return if (root.isEmpty()) addr else addr + root
        }
}

object CloudStorages {
    const val TELEGRAM_ID = "telegram"

    private fun prefs(context: Context) =
        context.getSharedPreferences("wdfotos", Context.MODE_PRIVATE)

    private fun rawPrefs(context: Context) =
        context.getSharedPreferences("pho_prefs", Context.MODE_PRIVATE)

    // Lee las nubes propias y, si aún no hay, las importadas de pho en
    // la copia .wdfotos (claves originales conservadas al importar).
    fun load(context: Context): List<CloudStorage> {
        val own = prefs(context).getString("wd_storages_json", "") ?: ""
        val raw = if (own.isNotEmpty()) own
            else rawPrefs(context).getString("wd_storages_json", "") ?: ""
        val list = ArrayList<CloudStorage>()
        if (raw.isNotEmpty()) {
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val j = array.getJSONObject(i)
                    val fields = HashMap<String, String>()
                    val fj = j.optJSONObject("fields")
                    if (fj != null) {
                        for (key in fj.keys()) fields[key] = fj.optString(key)
                    }
                    list.add(
                        CloudStorage(
                            j.optString("id").ifEmpty { newId() },
                            j.optString("name").ifEmpty { "Nube" },
                            j.optString("drive").ifEmpty { "WebDAV" },
                            fields
                        )
                    )
                }
            } catch (e: Exception) {
            }
        }
        // Telegram aparece como una nube más en cuanto está configurado.
        val telegram = list.firstOrNull { it.id == TELEGRAM_ID }
        if (TelegramSettings.configured(context)) {
            val fields = hashMapOf(
                "topicId" to (TelegramSettings.topicId(context)?.toString() ?: ""),
                "encrypt" to TelegramSettings.encryptByDefault(context).toString(),
                "webdavUrl" to replicaUrl(context),
                "webdavUser" to replicaUser(context)
            )
            if (telegram == null) {
                list.add(CloudStorage(TELEGRAM_ID, "Telegram", "Telegram", fields))
            } else {
                telegram.fields.putAll(fields)
            }
        } else if (telegram != null) {
            list.remove(telegram)
        }
        return list
    }

    fun save(context: Context, list: List<CloudStorage>) {
        val array = JSONArray()
        for (storage in list) {
            val fields = JSONObject()
            for ((key, value) in storage.fields) {
                if (key != "password") fields.put(key, value)
            }
            array.put(
                JSONObject()
                    .put("id", storage.id)
                    .put("name", storage.name)
                    .put("drive", storage.drive)
                    .put("fields", fields)
            )
        }
        prefs(context).edit()
            .putString("wd_storages_json", array.toString()).apply()
    }

    fun newId(): String {
        val bytes = ByteArray(8).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun password(context: Context, storage: CloudStorage): String =
        SecureStore.get(context, "storage_pw_" + storage.id)

    fun savePassword(context: Context, storage: CloudStorage, password: String) =
        SecureStore.put(context, "storage_pw_" + storage.id, password)

    private fun storedId(context: Context, key: String): String {
        val own = prefs(context).getString(key, "") ?: ""
        if (own.isNotEmpty()) return own
        return rawPrefs(context).getString(key, "") ?: ""
    }

    // La nube seleccionada es la que se ve en Nube y el destino de
    // subida (en pho eran dos selecciones; aquí una sola, como pidió
    // Ángel: la seleccionada es el destino).
    fun selected(context: Context, list: List<CloudStorage>): CloudStorage? {
        val viewId = storedId(context, "wd_view_storage_id")
        val defaultId = storedId(context, "wd_default_storage_id")
        return list.firstOrNull { it.id == viewId }
            ?: list.firstOrNull { it.id == defaultId }
            ?: list.firstOrNull()
    }

    fun select(context: Context, id: String) {
        prefs(context).edit()
            .putString("wd_view_storage_id", id)
            .putString("wd_default_storage_id", id)
            .apply()
    }

    // Réplica del índice de Telegram: URL/usuario de pho si están, y
    // la contraseña solo en el almacén seguro.
    fun replicaUrl(context: Context): String {
        val own = prefs(context).getString("wd_telegram_webdav_url", "") ?: ""
        if (own.isNotEmpty()) return own
        return rawPrefs(context).getString("wd_telegram_webdav_url", "") ?: ""
    }

    fun replicaUser(context: Context): String {
        val own = prefs(context).getString("wd_telegram_webdav_user", "") ?: ""
        if (own.isNotEmpty()) return own
        return rawPrefs(context).getString("wd_telegram_webdav_user", "") ?: ""
    }

    fun saveReplica(context: Context, url: String, user: String, password: String) {
        prefs(context).edit()
            .putString("wd_telegram_webdav_url", url.trim())
            .putString("wd_telegram_webdav_user", user.trim())
            .apply()
        if (password.isNotEmpty()) {
            SecureStore.put(context, "telegram_webdav_password", password)
        }
    }
}

data class WebDavEntry(
    val cloudId: String,
    val cloudName: String,
    val path: String,
    val name: String,
    val size: Long,
    val dateMillis: Long,
    val encrypted: Boolean,
    val isVideo: Boolean
) {
    val mimeType: String
        get() = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "3gp" -> "video/3gpp"
            else -> if (isVideo) "video/*" else "image/*"
        }
}

class WebDavClient(
    private val baseUrl: String,
    private val user: String,
    private val password: String,
    private val insecure: Boolean
) {
    constructor(context: Context, storage: CloudStorage) : this(
        joinUrl(
            storage.fields["url"] ?: storage.fields["addr"] ?: "",
            storage.fields["root"] ?: storage.fields["rootPath"] ?: ""
        ),
        storage.fields["username"] ?: "",
        CloudStorages.password(context, storage),
        (storage.fields["insecure"] ?: "true") != "false"
    )

    companion object {
        fun joinUrl(url: String, root: String): String {
            var base = url.trim()
            if (base.isNotEmpty() && !base.contains("://")) base = "https://$base"
            base = base.trimEnd('/')
            val path = root.trim().trim('/')
            return if (path.isEmpty()) base else "$base/$path"
        }

        fun encodePath(path: String): String =
            path.split('/').joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
    }

    private fun open(method: String, path: String): HttpURLConnection {
        val clean = path.trim('/')
        val url = if (clean.isEmpty()) baseUrl.trimEnd('/') + "/"
            else baseUrl.trimEnd('/') + "/" + encodePath(clean)
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 20_000
        connection.readTimeout = 120_000
        connection.instanceFollowRedirects = true
        if (user.isNotEmpty() || password.isNotEmpty()) {
            val auth = Base64.encodeToString(
                "$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP
            )
            connection.setRequestProperty("Authorization", "Basic $auth")
        }
        if (insecure && connection is HttpsURLConnection) {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val ssl = SSLContext.getInstance("TLS").apply {
                init(null, trustAll, SecureRandom())
            }
            connection.sslSocketFactory = ssl.socketFactory
            connection.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        return connection
    }

    private fun drain(connection: HttpURLConnection) {
        try {
            connection.inputStream?.use { it.readBytes() }
        } catch (e: Exception) {
            try {
                connection.errorStream?.use { it.readBytes() }
            } catch (ignored: Exception) {
            }
        }
    }

    fun test(): String {
        val connection = open("PROPFIND", "")
        connection.setRequestProperty("Depth", "0")
        val code = connection.responseCode
        drain(connection)
        if (code !in 200..299 && code != 207) {
            throw Exception("WebDAV respondió $code")
        }
        return "OK"
    }

    data class RemoteItem(
        val path: String,
        val isDirectory: Boolean,
        val size: Long,
        val modifiedMillis: Long
    )

    fun list(path: String): List<RemoteItem> {
        val connection = open("PROPFIND", path)
        connection.setRequestProperty("Depth", "1")
        connection.setRequestProperty("Content-Type", "application/xml; charset=utf-8")
        connection.doOutput = true
        val body = """<?xml version="1.0" encoding="utf-8"?>""" +
            """<propfind xmlns="DAV:"><prop><displayname/>""" +
            """<getcontentlength/><getlastmodified/><resourcetype/></prop></propfind>"""
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code != 207 && code !in 200..299) {
            drain(connection)
            throw Exception("WebDAV respondió $code al listar")
        }
        val xml = connection.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        return parsePropfind(xml, path)
    }

    private fun parsePropfind(xml: String, parentPath: String): List<RemoteItem> {
        val items = ArrayList<RemoteItem>()
        val basePath = try {
            URL(baseUrl).path.trim('/')
        } catch (e: Exception) {
            ""
        }
        val responses = Regex(
            "<(?:[A-Za-z0-9]+:)?response[ >].*?</(?:[A-Za-z0-9]+:)?response>",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(xml)
        for (match in responses) {
            val block = match.value
            val hrefRaw = Regex(
                "<(?:[A-Za-z0-9]+:)?href[^>]*>(.*?)</(?:[A-Za-z0-9]+:)?href>",
                RegexOption.DOT_MATCHES_ALL
            ).find(block)?.groupValues?.get(1)?.trim() ?: continue
            var href = try {
                URLDecoder.decode(hrefRaw, "UTF-8")
            } catch (e: Exception) {
                hrefRaw
            }
            // href puede ser URL completa o ruta absoluta del servidor.
            val schemeEnd = href.indexOf("://")
            if (schemeEnd >= 0) {
                val pathStart = href.indexOf('/', schemeEnd + 3)
                href = if (pathStart >= 0) href.substring(pathStart) else "/"
            }
            var relative = href.trim('/')
            if (basePath.isNotEmpty() && relative.startsWith("$basePath/")) {
                relative = relative.substring(basePath.length + 1)
            } else if (relative == basePath) {
                relative = ""
            }
            if (relative.isEmpty() || relative == parentPath.trim('/')) continue
            val isDirectory = Regex(
                "<(?:[A-Za-z0-9]+:)?resourcetype[^>]*>\\s*<(?:[A-Za-z0-9]+:)?collection",
                RegexOption.DOT_MATCHES_ALL
            ).containsMatchIn(block) || hrefRaw.endsWith("/")
            val size = Regex(
                "<(?:[A-Za-z0-9]+:)?getcontentlength[^>]*>(\\d+)</"
            ).find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val modifiedText = Regex(
                "<(?:[A-Za-z0-9]+:)?getlastmodified[^>]*>(.*?)</",
                RegexOption.DOT_MATCHES_ALL
            ).find(block)?.groupValues?.get(1)?.trim() ?: ""
            val modified = parseHttpDate(modifiedText)
            items.add(RemoteItem(relative, isDirectory, size, modified))
        }
        return items
    }

    private fun parseHttpDate(text: String): Long {
        if (text.isEmpty()) return 0L
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        )
        for (pattern in formats) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                format.timeZone = TimeZone.getTimeZone("UTC")
                return format.parse(text)?.time ?: 0L
            } catch (e: Exception) {
            }
        }
        return 0L
    }

    fun download(path: String, output: OutputStream, onProgress: (Long) -> Unit = {}) {
        val connection = open("GET", path)
        val code = connection.responseCode
        if (code !in 200..299) {
            drain(connection)
            throw Exception("WebDAV respondió $code al descargar")
        }
        connection.inputStream.use { input ->
            val buffer = ByteArray(256 * 1024)
            var received = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    output.write(buffer, 0, read)
                    received += read
                    onProgress(received)
                }
            }
        }
        output.flush()
    }

    fun downloadBytes(path: String): ByteArray? {
        val connection = open("GET", path)
        val code = connection.responseCode
        if (code == 404) {
            drain(connection)
            return null
        }
        if (code !in 200..299) {
            drain(connection)
            throw Exception("WebDAV respondió $code al descargar")
        }
        return connection.inputStream.use { it.readBytes() }
    }

    fun upload(path: String, file: File, contentType: String) {
        ensureParents(path)
        val connection = open("PUT", path)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", contentType)
        connection.setFixedLengthStreamingMode(file.length())
        connection.outputStream.use { output ->
            file.inputStream().use { it.copyTo(output, 256 * 1024) }
        }
        val code = connection.responseCode
        drain(connection)
        if (code !in 200..299) throw Exception("WebDAV respondió $code al subir")
    }

    fun uploadBytes(path: String, bytes: ByteArray, contentType: String) {
        ensureParents(path)
        val connection = open("PUT", path)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", contentType)
        connection.setFixedLengthStreamingMode(bytes.size.toLong())
        connection.outputStream.use { it.write(bytes) }
        val code = connection.responseCode
        drain(connection)
        if (code !in 200..299) throw Exception("WebDAV respondió $code al subir")
    }

    fun delete(path: String): Boolean {
        val connection = open("DELETE", path)
        val code = connection.responseCode
        drain(connection)
        return code in 200..299 || code == 404
    }

    fun ensureParents(path: String) {
        val parts = path.trim('/').split('/').dropLast(1)
        var current = ""
        for (part in parts) {
            current = if (current.isEmpty()) part else "$current/$part"
            try {
                val connection = open("MKCOL", current)
                connection.responseCode
                drain(connection)
            } catch (e: Exception) {
            }
        }
    }
}

object WebDavService {

    @Volatile
    var cachedEntries: List<WebDavEntry> = emptyList()
        private set

    @Volatile
    var cachedCloudId: String = ""
        private set

    @Volatile
    var lastError: String = ""

    private val mediaExtensions = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp",
        "mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp"
    )
    private val videoExtensions = setOf("mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp")

    fun client(context: Context, storage: CloudStorage) = WebDavClient(context, storage)

    // Lista recursiva de la raíz de la nube, como el servidor de pho:
    // carpetas por fecha y archivos de foto/vídeo (con .aes si van
    // cifrados). La réplica de Telegram no se muestra como foto.
    fun listEntries(context: Context, storage: CloudStorage): List<WebDavEntry> {
        val client = client(context, storage)
        val found = ArrayList<WebDavEntry>()
        val queue = ArrayDeque<String>()
        queue.add("")
        var visited = 0
        while (queue.isNotEmpty() && visited < 4000) {
            val dir = queue.removeFirst()
            visited++
            val items = try {
                client.list(dir)
            } catch (e: Exception) {
                if (dir.isEmpty()) throw e else continue
            }
            for (item in items) {
                val name = item.path.substringAfterLast('/')
                if (item.isDirectory) {
                    if (name != "telegram_previews") queue.add(item.path)
                    continue
                }
                if (name == "wdfotos-telegram.json") continue
                var clean = name
                var encrypted = false
                val lower = clean.lowercase()
                if (lower.endsWith(".aes") || lower.endsWith(".enc")) {
                    encrypted = true
                    clean = clean.dropLast(4)
                }
                val extension = clean.substringAfterLast('.', "").lowercase()
                if (extension !in mediaExtensions) continue
                val decoded = decodeName(clean)
                found.add(
                    WebDavEntry(
                        cloudId = storage.id,
                        cloudName = storage.name,
                        path = item.path,
                        name = decoded,
                        size = item.size,
                        dateMillis = dateFromPath(item.path, clean, item.modifiedMillis),
                        encrypted = encrypted,
                        isVideo = extension in videoExtensions
                    )
                )
            }
        }
        val sorted = found.sortedByDescending { it.dateMillis }
        cachedEntries = sorted
        cachedCloudId = storage.id
        lastError = ""
        return sorted
    }

    // Nombre remoto de pho: AAAAMMDDHHMMSS_nombre; al mostrar, nombre.
    fun decodeName(remoteName: String): String {
        return if (remoteName.length > 15 && remoteName[14] == '_' &&
            remoteName.take(14).all { it.isDigit() }
        ) {
            remoteName.substring(15)
        } else {
            remoteName
        }
    }

    fun remotePath(item: MediaItem, encrypted: Boolean): String {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = item.dateAdded * 1000
        }
        val folder = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(calendar.time)
        val prefix = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(calendar.time)
        val safeName = item.name.ifEmpty { "foto" }.replace('/', '_')
        return "$folder/${prefix}_$safeName" + if (encrypted) ".aes" else ""
    }

    private fun dateFromPath(path: String, cleanName: String, modified: Long): Long {
        if (cleanName.length > 15 && cleanName[14] == '_' &&
            cleanName.take(14).all { it.isDigit() }
        ) {
            try {
                return SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                    .parse(cleanName.take(14))?.time ?: modified
            } catch (e: Exception) {
            }
        }
        val match = Regex("(\\d{4})/(\\d{2})/(\\d{2})/").find(path)
        if (match != null) {
            try {
                return SimpleDateFormat("yyyy/MM/dd", Locale.US)
                    .parse(match.value.trimEnd('/'))?.time ?: modified
            } catch (e: Exception) {
            }
        }
        return if (modified > 0) modified else System.currentTimeMillis()
    }

    data class UploadResult(val uploaded: Int, val skipped: Int, val failed: Int, val errors: List<String>)

    // Sube a la nube WebDAV seleccionada, cifrando en WDF1 si así está
    // en ajustes. Salta lo que ya existe con la misma ruta remota.
    fun uploadItems(
        context: Context,
        storage: CloudStorage,
        items: List<MediaItem>,
        onlyNew: Boolean,
        onProgress: (Int, Int) -> Unit
    ): UploadResult {
        val client = client(context, storage)
        val encrypt = TelegramSettings.encryptByDefault(context)
        val password = TelegramSettings.encryptionPassword(context)
        if (encrypt && password.isEmpty()) {
            throw Exception("Falta la contraseña de cifrado en Ajustes → Telegram")
        }
        val existing = if (onlyNew) {
            try {
                listEntries(context, storage).map { it.path }.toSet()
            } catch (e: Exception) {
                emptySet()
            }
        } else {
            emptySet()
        }
        var uploaded = 0
        var skipped = 0
        var failed = 0
        val errors = ArrayList<String>()
        items.forEachIndexed { index, item ->
            onProgress(index, items.size)
            val path = remotePath(item, encrypt)
            if (onlyNew && existing.contains(path)) {
                skipped++
                return@forEachIndexed
            }
            try {
                // Archivo verificado fresco por tamaño, como en Telegram.
                val temp = File.createTempFile("wdfotos-webdav-", ".tmp", context.cacheDir)
                try {
                    context.contentResolver.openInputStream(item.uri)?.use { input ->
                        if (encrypt) {
                            temp.outputStream().use { output ->
                                WdfCrypto.encryptStream(input, output, password)
                            }
                        } else {
                            temp.outputStream().use { output ->
                                input.copyTo(output, 256 * 1024)
                            }
                        }
                    } ?: throw Exception("No se pudo leer ${item.name}")
                    val plainSize = if (encrypt) temp.length() - 48 else temp.length()
                    if (item.sizeBytes > 0 && plainSize != item.sizeBytes) {
                        throw Exception(
                            "El tamaño no coincide para ${item.name}: " +
                                "$plainSize frente a ${item.sizeBytes}"
                        )
                    }
                    client.upload(
                        path, temp,
                        if (encrypt) "application/octet-stream" else item.mimeType
                    )
                    savePreviewFromLocal(context, storage, path, item)
                    uploaded++
                } finally {
                    temp.delete()
                }
            } catch (e: Exception) {
                failed++
                if (errors.size < 3) errors.add(e.message ?: e.toString())
            }
        }
        onProgress(items.size, items.size)
        try {
            listEntries(context, storage)
        } catch (e: Exception) {
        }
        return UploadResult(uploaded, skipped, failed, errors)
    }

    // Descarga y, si va cifrado, descifra a un archivo temporal listo
    // para el visor a pantalla completa.
    fun downloadEntry(
        context: Context,
        storage: CloudStorage,
        entry: WebDavEntry,
        onProgress: (Long) -> Unit = {}
    ): File {
        val client = client(context, storage)
        val dir = File(context.cacheDir, "webdav_downloads").apply { mkdirs() }
        val safeName = entry.name.replace('/', '_').ifEmpty { "archivo" }
        val target = File(dir, "${entry.path.hashCode().toUInt().toString(16)}_$safeName")
        if (target.exists() && target.length() > 0 &&
            (!entry.encrypted && target.length() == entry.size ||
                entry.encrypted && entry.size > 48 && target.length() == entry.size - 48)
        ) {
            return target
        }
        val temp = File(dir, target.name + ".part")
        temp.outputStream().use { output ->
            client.download(entry.path, output, onProgress)
        }
        if (entry.encrypted) {
            val password = TelegramSettings.encryptionPassword(context)
            if (password.isEmpty()) {
                temp.delete()
                throw Exception("Falta la contraseña de cifrado en Ajustes → Telegram")
            }
            val plain = File(dir, target.name + ".plain")
            try {
                temp.inputStream().use { input ->
                    plain.outputStream().use { output ->
                        WdfCrypto.decryptStream(input, output, password)
                    }
                }
            } catch (e: Exception) {
                plain.delete()
                temp.delete()
                throw Exception("No se pudo descifrar (¿contraseña de cifrado?): ${e.message}")
            }
            temp.delete()
            plain.renameTo(target)
        } else {
            temp.renameTo(target)
        }
        savePreviewFromFile(context, storage, entry, target)
        return target
    }

    fun deleteEntry(context: Context, storage: CloudStorage, entry: WebDavEntry): Boolean {
        val ok = client(context, storage).delete(entry.path)
        if (ok) {
            cachedEntries = cachedEntries.filter { it.path != entry.path }
            try {
                previewFile(context, storage, entry.path)?.delete()
            } catch (e: Exception) {
            }
        }
        return ok
    }

    // ---------- Previews internas de WebDAV ----------

    private fun previewsDir(context: Context): File =
        File(context.filesDir, "webdav_previews").apply { mkdirs() }

    fun previewFile(context: Context, storage: CloudStorage, path: String): File? {
        val file = File(previewsDir(context), previewName(storage, path))
        return if (file.exists() && file.length() > 0) file else null
    }

    private fun previewName(storage: CloudStorage, path: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((storage.id + "|" + path).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32) + ".jpg"
    }

    private fun savePreviewFromLocal(
        context: Context, storage: CloudStorage, path: String, item: MediaItem
    ) {
        try {
            val bitmap = Thumbnails.decodeSampled(context, item.uri, 360) ?: return
            writePreview(context, storage, path, bitmap)
        } catch (e: Exception) {
        }
    }

    private fun savePreviewFromFile(
        context: Context, storage: CloudStorage, entry: WebDavEntry, file: File
    ) {
        try {
            val bitmap = if (entry.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.getFrameAtTime(0)
                } finally {
                    retriever.release()
                }
            } else {
                decodeSampledFile(file, 360)
            } ?: return
            writePreview(context, storage, entry.path, bitmap)
        } catch (e: Exception) {
        }
    }

    private fun writePreview(
        context: Context, storage: CloudStorage, path: String, bitmap: Bitmap
    ) {
        val scaled = scaleDown(bitmap, 360)
        File(previewsDir(context), previewName(storage, path)).outputStream().use {
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / largest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun decodeSampledFile(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        var width = bounds.outWidth
        var height = bounds.outHeight
        while (width / 2 >= maxSide && height / 2 >= maxSide) {
            width /= 2
            height /= 2
            sample *= 2
        }
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }

    // Genera la preview de una entrada WebDAV descargándola una vez y
    // dejándola en el almacenamiento interno; las siguientes veces la
    // rejilla la lee de ahí sin tocar la red.
    fun ensurePreview(context: Context, storage: CloudStorage, entry: WebDavEntry): File? {
        previewFile(context, storage, entry.path)?.let { return it }
        return try {
            downloadEntry(context, storage, entry)
            previewFile(context, storage, entry.path)
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            null
        }
    }

    // ---------- Réplica del índice de Telegram en WebDAV ----------

    private fun replicaClient(context: Context): Pair<WebDavClient, String>? {
        val url = CloudStorages.replicaUrl(context)
        if (url.isNotEmpty()) {
            // Como pho: URL de archivo .json o de carpeta; la réplica
            // vive en esa carpeta como wdfotos-telegram.json +
            // telegram_previews/.
            var base = url.trim()
            if (!base.contains("://")) base = "https://$base"
            base = base.trimEnd('/')
            if (base.lowercase().endsWith(".json")) {
                base = base.substringBeforeLast('/')
            }
            val password = SecureStore.get(context, "telegram_webdav_password")
            return WebDavClient(
                base, CloudStorages.replicaUser(context), password, true
            ) to base
        }
        val storages = CloudStorages.load(context)
        val webdav = CloudStorages.selected(context, storages)?.takeIf { !it.isTelegram }
            ?: storages.firstOrNull { !it.isTelegram }
            ?: return null
        return client(context, webdav) to webdav.summary
    }

    fun replicaConfigured(context: Context): Boolean =
        replicaClient(context) != null

    @Volatile
    private var replicaRunning = false

    // Sube índice + previews y baja lo que falte, fusionando por clave
    // (gana la entrada subida más tarde), igual que pho.
    @Synchronized
    fun syncReplica(context: Context): String {
        if (replicaRunning) return "Réplica ya en curso"
        val (client, where) = replicaClient(context)
            ?: throw Exception(
                "Configura una nube WebDAV o la URL de réplica en Ajustes → Telegram"
            )
        replicaRunning = true
        try {
            TelegramIndex.load(context)
            var downloadedEntries = 0
            val remoteBytes = try {
                client.downloadBytes("wdfotos-telegram.json")
            } catch (e: Exception) {
                null
            }
            if (remoteBytes != null && remoteBytes.isNotEmpty()) {
                val root = JSONObject(String(remoteBytes, Charsets.UTF_8))
                val array = root.optJSONArray("entries") ?: JSONArray()
                val merged = TelegramIndex.entries.associateBy { it.key }.toMutableMap()
                for (i in 0 until array.length()) {
                    val incoming = TelegramEntry.fromJson(array.getJSONObject(i))
                    if (incoming.key.isEmpty()) continue
                    val existing = merged[incoming.key]
                    if (existing == null ||
                        incoming.uploadedAt > existing.uploadedAt
                    ) {
                        merged[incoming.key] = incoming
                        downloadedEntries++
                    }
                }
                TelegramIndex.replaceAll(context, merged.values.toList())
            }
            var downloadedPreviews = 0
            for (entry in TelegramIndex.entries) {
                if (TelegramIndex.previewFile(context, entry) != null) continue
                val names = listOfNotNull(
                    entry.previewFileName,
                    entry.thumbFile?.substringAfterLast('/')
                ).distinct()
                for (name in names) {
                    try {
                        val bytes = client.downloadBytes("telegram_previews/$name")
                        if (bytes != null && bytes.isNotEmpty()) {
                            File(TelegramIndex.previewsDir(context), entry.previewFileName)
                                .writeBytes(bytes)
                            downloadedPreviews++
                            break
                        }
                    } catch (e: Exception) {
                    }
                }
            }
            val indexJson = JSONObject()
                .put("app", "wdFotos")
                .put("kind", "telegram-history")
                .put("version", 1)
                .put("entries", JSONArray().apply {
                    TelegramIndex.entries.forEach { put(it.toJson()) }
                })
                .toString(2)
            client.uploadBytes(
                "wdfotos-telegram.json",
                indexJson.toByteArray(Charsets.UTF_8),
                "application/json"
            )
            var uploadedPreviews = 0
            for (entry in TelegramIndex.entries) {
                val preview = TelegramIndex.previewFile(context, entry) ?: continue
                try {
                    client.upload(
                        "telegram_previews/" + entry.previewFileName,
                        preview, "image/jpeg"
                    )
                    uploadedPreviews++
                } catch (e: Exception) {
                }
            }
            lastError = ""
            return "Réplica en $where: ${TelegramIndex.entries.size} entradas " +
                "($downloadedEntries bajadas), previews " +
                "$uploadedPreviews subidas y $downloadedPreviews bajadas."
        } finally {
            replicaRunning = false
        }
    }

    // Réplica automática en segundo plano: nunca rompe la acción que
    // la dispara; el error queda en el diagnóstico.
    fun syncReplicaQuietly(context: Context) {
        val appContext = context.applicationContext
        Thread {
            try {
                if (replicaConfigured(appContext)) syncReplica(appContext)
            } catch (e: Exception) {
                lastError = "Réplica WebDAV: " + (e.message ?: e.toString())
            }
        }.start()
    }
}
