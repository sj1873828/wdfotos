package com.wdfotos.app

import android.content.Context
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TelegramChatChoice(
    val id: Long,
    val title: String,
    val kind: String
)

data class TelegramSent(
    val messageId: Long,
    val chatId: Long,
    val fileId: String?,
    val fileUniqueId: String?
)

// Archivo de un mensaje ya resuelto, para pedir rangos cifrados
// sueltos (streaming WDF2) sin resolver el mensaje en cada bloque.
data class TelegramFileHandle(
    val fileId: Int,
    val size: Long,
    val chatId: Long = 0L,
    val messageId: Long = 0L
)

data class TelegramHistoryMessage(
    val chatId: Long,
    val messageId: Long,
    val date: Int,
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
    val isPhoto: Boolean
)

// Cliente de cuenta de Telegram con TDLib nativo (libtdjni, solo
// arm64-v8a). La app entra como el propio usuario —teléfono, código y
// 2FA— y puede subir documentos de hasta 2 GB. La sesión vive en el
// directorio privado de la app; api_id/api_hash/teléfono solo en
// SecureStore. Sin telemetría: TDLib solo habla con Telegram.
object TdTelegram {

    const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024

    // closed | waitParameters | waitPhone | waitCode | waitPassword |
    // ready | loggingOut | error
    @Volatile
    var authState: String = "closed"
        private set

    @Volatile
    var lastError: String = ""
        private set

    private var client: Client? = null
    private var appContext: Context? = null
    private val listeners = mutableListOf<() -> Unit>()
    private val sendWaiters = ConcurrentHashMap<Long, CompletableFuture<TdApi.Message>>()
    private val earlyResults = ConcurrentHashMap<Long, TdApi.Message>()
    private val earlyErrors = ConcurrentHashMap<Long, String>()

    val isAuthorized: Boolean get() = authState == "ready"
    val isStarted: Boolean get() = client != null

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { if (!listeners.contains(listener)) listeners.add(listener) }
    }

    private fun notifyListeners() {
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { try { it() } catch (e: Exception) { } }
    }

    @Synchronized
    fun start(context: Context) {
        if (client != null) return
        appContext = context.applicationContext
        if (!TelegramSettings.clientConfigured(context)) {
            authState = "closed"
            return
        }
        try {
            Client.setLogMessageHandler(1) { _, _ -> }
            client = Client.create(
                { update -> onUpdate(update) },
                { e -> onClientError(e) },
                { e -> onClientError(e) }
            )
        } catch (e: Throwable) {
            lastError = e.message ?: e.toString()
            authState = "error"
            notifyListeners()
        }
    }

    private fun onClientError(e: Throwable) {
        lastError = e.message ?: e.toString()
        TelegramIndex.recordError(lastError)
        notifyListeners()
    }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> onAuthState(update.authorizationState)
            is TdApi.UpdateMessageSendSucceeded -> {
                val waiter = sendWaiters.remove(update.oldMessageId)
                if (waiter != null) waiter.complete(update.message)
                else earlyResults[update.oldMessageId] = update.message
            }
            is TdApi.UpdateMessageSendFailed -> {
                val message = update.error?.message ?: "envío fallido"
                val waiter = sendWaiters.remove(update.oldMessageId)
                if (waiter != null) {
                    waiter.completeExceptionally(Exception("Telegram: $message"))
                } else {
                    earlyErrors[update.oldMessageId] = message
                }
            }
        }
    }

    private fun onAuthState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                authState = "waitParameters"
                Thread { sendParameters() }.start()
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                authState = "waitPhone"
                val context = appContext
                if (context != null) {
                    Thread {
                        try {
                            submitPhone(TelegramSettings.phone(context))
                        } catch (e: Exception) {
                            lastError = e.message ?: e.toString()
                            notifyListeners()
                        }
                    }.start()
                }
            }
            is TdApi.AuthorizationStateWaitCode -> authState = "waitCode"
            is TdApi.AuthorizationStateWaitPassword -> authState = "waitPassword"
            is TdApi.AuthorizationStateReady -> {
                authState = "ready"
                lastError = ""
            }
            is TdApi.AuthorizationStateLoggingOut -> authState = "loggingOut"
            is TdApi.AuthorizationStateClosing,
            is TdApi.AuthorizationStateClosed -> {
                authState = "closed"
                synchronized(this) { client = null }
            }
            else -> { }
        }
        notifyListeners()
    }

    private fun sendParameters() {
        val context = appContext ?: return
        try {
            val dir = File(context.filesDir, "tdlib").apply { mkdirs() }
            request(
                TdApi.SetTdlibParameters(
                    false,
                    dir.absolutePath,
                    dir.absolutePath,
                    ByteArray(0),
                    true,
                    true,
                    true,
                    false,
                    TelegramSettings.apiId(context).toIntOrNull() ?: 0,
                    TelegramSettings.apiHash(context),
                    "es",
                    "Android",
                    "",
                    "0.7.6"
                )
            )
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            authState = "error"
            notifyListeners()
        }
    }

    // Petición síncrona (llamar fuera del hilo principal).
    fun request(function: TdApi.Function<*>): TdApi.Object {
        val current = client ?: throw Exception("Telegram: cliente no arrancado")
        val future = CompletableFuture<TdApi.Object>()
        current.send(function) { result -> future.complete(result) }
        val result = future.get(2, TimeUnit.MINUTES)
        if (result is TdApi.Error) {
            throw Exception("Telegram: ${result.message ?: result.code}")
        }
        return result
    }

    fun submitPhone(phone: String) {
        request(
            TdApi.SetAuthenticationPhoneNumber(
                TelegramSettings.normalizePhone(phone),
                TdApi.PhoneNumberAuthenticationSettings(
                    false, false, false, false, false, null, emptyArray()
                )
            )
        )
    }

    fun submitCode(code: String) {
        request(TdApi.CheckAuthenticationCode(code.trim()))
    }

    fun submitPassword(password: String) {
        request(TdApi.CheckAuthenticationPassword(password))
    }

    // Cierre limpio para copiar/restaurar la sesión (copia .wdfotos):
    // espera a que TDLib suelte los archivos antes de tocar el dir.
    fun closeClient() {
        val current = client ?: return
        try {
            current.send(TdApi.Close()) { }
        } catch (e: Exception) { }
        val deadline = System.currentTimeMillis() + 15_000
        while (client != null && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        synchronized(this) { client = null }
        authState = "closed"
        notifyListeners()
    }

    fun deleteMessages(chatId: Long, messageIds: LongArray) {
        request(TdApi.DeleteMessages(chatId, messageIds, true))
    }

    fun logout() {
        if (isStarted) request(TdApi.LogOut())
    }

    // Arranca y espera a que la sesión esté lista. False si falta
    // código/2FA o hay error.
    fun ensureAuthorized(context: Context, timeoutMs: Long = 20_000): Boolean {
        if (isAuthorized) return true
        start(context)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isAuthorized) return true
            if (authState == "waitCode" || authState == "waitPassword" ||
                authState == "error" || authState == "closed"
            ) {
                // closed puede ser transitorio al arrancar: se sigue
                // esperando salvo que ni siquiera haya cliente.
                if (authState != "closed" || client == null) return isAuthorized
            }
            Thread.sleep(200)
        }
        return isAuthorized
    }

    private fun savedMessages(): Long {
        val me = request(TdApi.GetMe()) as TdApi.User
        val chat = request(TdApi.CreatePrivateChat(me.id, false)) as TdApi.Chat
        return chat.id
    }

    fun savedMessagesChatId(): Long {
        if (!isAuthorized) throw Exception("Telegram: sesión de cuenta no iniciada")
        return savedMessages()
    }

    // Destino efectivo: el elegido si sigue existiendo; si no, aviso
    // visible, se limpia la elección y se usa Mensajes guardados.
    private fun resolveChatId(context: Context, chatId: Long): Long {
        if (chatId != 0L) {
            try {
                request(TdApi.GetChat(chatId))
                return chatId
            } catch (e: Exception) {
                lastError = "El destino elegido ya no existe en Telegram; " +
                    "se sube a Mensajes guardados. (${e.message})"
                TelegramIndex.recordError(lastError)
                TelegramSettings.saveTarget(context, 0L, "")
                notifyListeners()
            }
        }
        return savedMessages()
    }

    // Chats para elegir destino: Mensajes guardados primero y después
    // la lista principal (50 = últimos usados, rápido; 200 = todos).
    fun listChats(limit: Int): List<TelegramChatChoice> {
        if (!isAuthorized) throw Exception("Telegram: sesión de cuenta no iniciada")
        val effective = limit.coerceIn(1, 500)
        val choices = mutableListOf<TelegramChatChoice>()
        val savedId = savedMessages()
        choices.add(TelegramChatChoice(savedId, "Mensajes guardados", "saved"))
        try {
            request(TdApi.LoadChats(TdApi.ChatListMain(), effective))
        } catch (e: Exception) {
            // 404 = ya están todos cargados; se sigue con GetChats.
        }
        val result = request(TdApi.GetChats(TdApi.ChatListMain(), effective)) as TdApi.Chats
        for (id in result.chatIds ?: LongArray(0)) {
            if (id == savedId) continue
            try {
                val chat = request(TdApi.GetChat(id)) as TdApi.Chat
                val title = chat.title?.trim().orEmpty()
                if (title.isEmpty()) continue
                val kind = when (val type = chat.type) {
                    is TdApi.ChatTypeBasicGroup -> "group"
                    is TdApi.ChatTypeSupergroup -> if (type.isChannel) "channel" else "group"
                    is TdApi.ChatTypeSecret -> continue
                    else -> "private"
                }
                choices.add(TelegramChatChoice(id, title, kind))
            } catch (e: Exception) {
            }
        }
        return choices
    }

    // Sube un documento sin texto en el pie y espera la confirmación;
    // se guarda el id definitivo y el chat real, nunca el temporal.
    fun sendDocument(
        context: Context, file: File, chatId: Long, topicId: Long?
    ): TelegramSent {
        if (!isAuthorized) throw Exception("Telegram: sesión de cuenta no iniciada")
        if (file.length() > MAX_FILE_BYTES) throw Exception("Telegram: archivo mayor de 2 GB")
        val target = resolveChatId(context, chatId)
        val content = TdApi.InputMessageDocument(
            TdApi.InputDocument(TdApi.InputFileLocal(file.absolutePath), null, true),
            TdApi.FormattedText("", emptyArray())
        )
        val topic = if (topicId != null && topicId != 0L) {
            TdApi.MessageTopicThread(topicId)
        } else {
            null
        }
        val sent = request(
            TdApi.SendMessage(target, topic, null, null, null, content)
        ) as TdApi.Message
        val tempId = sent.id
        val message: TdApi.Message = when {
            earlyResults.containsKey(tempId) -> earlyResults.remove(tempId)!!
            earlyErrors.containsKey(tempId) ->
                throw Exception("Telegram: envío fallido ${earlyErrors.remove(tempId)}")
            else -> {
                val waiter = CompletableFuture<TdApi.Message>()
                sendWaiters[tempId] = waiter
                // La confirmación pudo llegar entre la respuesta y el
                // registro de la espera: se recoge igualmente.
                val early = earlyResults.remove(tempId)
                val earlyError = earlyErrors.remove(tempId)
                when {
                    early != null -> {
                        sendWaiters.remove(tempId)
                        early
                    }
                    earlyError != null -> {
                        sendWaiters.remove(tempId)
                        throw Exception("Telegram: envío fallido $earlyError")
                    }
                    else -> try {
                        waiter.get(60, TimeUnit.MINUTES)
                    } catch (e: Exception) {
                        sendWaiters.remove(tempId)
                        throw Exception("Telegram: subida sin confirmar (${e.message})")
                    }
                }
            }
        }
        val doc = (message.content as? TdApi.MessageDocument)?.document?.document
        return TelegramSent(
            messageId = message.id,
            chatId = if (message.chatId != 0L) message.chatId else target,
            fileId = doc?.remote?.id,
            fileUniqueId = doc?.remote?.uniqueId
        )
    }

    private fun fileFromContent(content: TdApi.MessageContent?): TdApi.File? {
        return when (content) {
            is TdApi.MessageDocument -> content.document?.document
            is TdApi.MessagePhoto -> content.photo?.sizes?.lastOrNull()?.photo
            is TdApi.MessageVideo -> content.video?.video
            is TdApi.MessageAnimation -> content.animation?.animation
            is TdApi.MessageAudio -> content.audio?.audio
            else -> null
        }
    }

    // Mensaje resuelto de verdad: chat e id que TDLib confirmó.
    data class ResolvedMessageFile(
        val file: TdApi.File, val chatId: Long, val messageId: Long
    )

    private fun messageFile(chatId: Long, messageId: Long): TdApi.File =
        resolveMessageFile(listOf(chatId), listOf(messageId)).file

    // El índice puede venir de pho, del bot o reconstruido: el id
    // guardado puede ser de Bot API (en TDLib va <<20), ya de TDLib,
    // o el chat puede ser otro (destino cambiado). Se prueban los
    // candidatos en orden y se devuelve el que TDLib confirma, para
    // corregir el índice con la identidad real y no la pedida.
    fun resolveMessageFile(
        chatIds: List<Long>, messageIds: List<Long>
    ): ResolvedMessageFile {
        if (!isAuthorized) throw Exception("Telegram: sesión de cuenta no iniciada")
        val chats = LinkedHashSet<Long>()
        chatIds.forEach { if (it != 0L) chats.add(it) }
        if (chats.isEmpty()) chats.add(savedMessages())
        var lastError: Exception? = null
        for (chatId in chats) {
            try { request(TdApi.GetChat(chatId)) } catch (e: Exception) { }
            for (messageId in messageIds.distinct()) {
                if (messageId == 0L) continue
                try {
                    val message = request(
                        TdApi.GetMessage(chatId, messageId)
                    ) as TdApi.Message
                    val file = fileFromContent(message.content)
                    if (file != null) {
                        return ResolvedMessageFile(
                            file,
                            if (message.chatId != 0L) message.chatId else chatId,
                            message.id
                        )
                    }
                    lastError = Exception(
                        "Telegram: el mensaje no contiene un archivo"
                    )
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw lastError
            ?: Exception("Telegram: no se encontró el mensaje del archivo")
    }

    fun openMessageFile(chatId: Long, messageId: Long): TelegramFileHandle =
        openMessageFile(listOf(chatId), listOf(messageId))

    fun openMessageFile(
        chatIds: List<Long>, messageIds: List<Long>
    ): TelegramFileHandle {
        val resolved = resolveMessageFile(chatIds, messageIds)
        val file = resolved.file
        val size = if (file.size > 0) file.size else file.expectedSize
        return TelegramFileHandle(
            file.id, size, resolved.chatId, resolved.messageId
        )
    }

    // Descarga solo el rango [offset, offset+length) del archivo con
    // DownloadFile(offset, limit) de TDLib y devuelve esos bytes. El
    // rango se da por bueno cuando el prefijo descargado contiguo
    // (downloadOffset + downloadedPrefixSize) lo cubre entero o la
    // descarga está completa; nunca se leen bytes de una zona que
    // TDLib aún no ha traído. Si la descarga activa viene de antes y
    // ya atraviesa el rango, se espera a que lo cubra; si empieza
    // después o se quedó corta antes del rango (seek), se pide el
    // rango nuevo. Límite honesto: TDLib guarda lo descargado en su
    // archivo local, así que reproducir deja en el dispositivo los
    // bloques pedidos (como cualquier caché), pero no se descarga
    // el archivo entero ni se espera a tenerlo para reproducir.
    fun downloadRange(
        handle: TelegramFileHandle,
        offset: Long,
        length: Long,
        isCancelled: () -> Boolean = { false }
    ): ByteArray {
        require(offset >= 0 && length > 0) { "rango de descarga no válido" }
        if (handle.size > 0 && offset >= handle.size) {
            throw Exception("Telegram: rango fuera del archivo")
        }
        val wanted = if (handle.size > 0) {
            minOf(length, handle.size - offset)
        } else {
            length
        }
        val deadline = System.currentTimeMillis() + 5L * 60 * 1000
        var lastRequestAt = 0L
        var lastRequestedOffset = -1L
        while (System.currentTimeMillis() < deadline) {
            if (isCancelled()) throw Exception("Descarga cancelada")
            val current = request(TdApi.GetFile(handle.fileId)) as TdApi.File
            val local = current.local
            val path = local?.path?.takeIf { it.isNotEmpty() }
            if (local != null && path != null) {
                val prefixEnd = local.downloadOffset + local.downloadedPrefixSize
                val covered = local.isDownloadingCompleted ||
                    (local.downloadOffset <= offset && prefixEnd >= offset + wanted)
                if (covered) {
                    readSlice(path, offset, wanted)?.let { return it }
                    if (local.isDownloadingCompleted) {
                        // Ruta caducada o archivo local borrado: se
                        // limpia y se vuelve a pedir el rango.
                        try { request(TdApi.DeleteFile(handle.fileId)) }
                        catch (e: Exception) { }
                        lastRequestAt = 0L
                    }
                }
                val activeThroughRange = local.isDownloadingActive &&
                    local.downloadOffset <= offset && prefixEnd > offset
                if (!activeThroughRange) {
                    if (!local.isDownloadingActive && !local.canBeDownloaded &&
                        !local.isDownloadingCompleted
                    ) {
                        throw Exception("Telegram: la descarga se interrumpió")
                    }
                    val now = System.currentTimeMillis()
                    if (lastRequestedOffset != offset || now - lastRequestAt > 2_000) {
                        request(
                            TdApi.DownloadFile(handle.fileId, 32, offset, wanted, false)
                        )
                        lastRequestAt = now
                        lastRequestedOffset = offset
                    }
                }
            } else {
                val now = System.currentTimeMillis()
                if (lastRequestedOffset != offset || now - lastRequestAt > 2_000) {
                    request(
                        TdApi.DownloadFile(handle.fileId, 32, offset, wanted, false)
                    )
                    lastRequestAt = now
                    lastRequestedOffset = offset
                }
            }
            Thread.sleep(150)
        }
        throw Exception("Telegram: el rango pedido no llegó (5 min)")
    }

    private fun readSlice(path: String, offset: Long, length: Long): ByteArray? {
        val file = File(path)
        if (!file.isFile || file.length() < offset + length) return null
        val bytes = ByteArray(length.toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(bytes)
        }
        return bytes
    }

    // Descarga entera el archivo del mensaje y devuelve la ruta
    // local de TDLib ya completa (vídeos WDF1 y descarga completa).
    // La copia local solo vale si su tamaño cuadra con el esperado:
    // una copia parcial o caducada (p. ej. de un streaming anterior)
    // se borra y se descarga de nuevo una vez, en vez de entregar un
    // archivo truncado que luego no descifra ni se abre.
    fun downloadMessageFile(
        chatId: Long, messageId: Long,
        onProgress: ((Long, Long) -> Unit)? = null
    ): String = downloadMessageFile(
        listOf(chatId), listOf(messageId), onProgress
    ).first

    // Devuelve ruta local y el mensaje confirmado por TDLib.
    fun downloadMessageFile(
        chatIds: List<Long>, messageIds: List<Long>,
        onProgress: ((Long, Long) -> Unit)? = null
    ): Pair<String, ResolvedMessageFile> {
        val resolved = resolveMessageFile(chatIds, messageIds)
        val file = resolved.file
        val total = if (file.size > 0) file.size else file.expectedSize
        fun completedPath(f: TdApi.File): String? {
            val local = f.local ?: return null
            val localFile = local.path?.takeIf { it.isNotEmpty() }
                ?.let { File(it) } ?: return null
            val sizeOk = if (total > 0) {
                localFile.length() == total
            } else {
                localFile.length() > 0
            }
            return if (local.isDownloadingCompleted && localFile.isFile &&
                sizeOk
            ) {
                local.path
            } else {
                null
            }
        }
        completedPath(file)?.let { return it to resolved }
        // Copia local que TDLib da por completa pero no cuadra, o
        // descarga parcial anterior: fuera y a descargar entero.
        try { request(TdApi.DeleteFile(file.id)) } catch (e: Exception) { }
        var retried = false
        val started = request(
            TdApi.DownloadFile(file.id, 32, 0, 0, false)
        ) as TdApi.File
        completedPath(started)?.let { return it to resolved }
        val deadline = System.currentTimeMillis() + 60L * 60 * 1000
        var lastProgressAt = System.currentTimeMillis()
        var lastDownloaded = -1L
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(500)
            val current = request(TdApi.GetFile(file.id)) as TdApi.File
            val local = current.local
            if (local != null) {
                onProgress?.invoke(local.downloadedSize, total)
                if (local.downloadedSize != lastDownloaded) {
                    lastDownloaded = local.downloadedSize
                    lastProgressAt = System.currentTimeMillis()
                }
                if (local.isDownloadingCompleted) {
                    completedPath(current)?.let { return it to resolved }
                    if (!retried) {
                        retried = true
                        try {
                            request(TdApi.DeleteFile(file.id))
                        } catch (e: Exception) { }
                        request(TdApi.DownloadFile(file.id, 32, 0, 0, false))
                        lastProgressAt = System.currentTimeMillis()
                        continue
                    }
                    throw Exception(
                        "Telegram: la copia descargada no cuadra con el " +
                            "tamaño del archivo; inténtalo de nuevo."
                    )
                }
                if (!local.isDownloadingActive) {
                    if (!local.canBeDownloaded) {
                        throw Exception("Telegram: la descarga se interrumpió")
                    }
                    request(TdApi.DownloadFile(file.id, 32, 0, 0, false))
                } else if (System.currentTimeMillis() - lastProgressAt >
                    90_000
                ) {
                    // Descarga activa sin avanzar: se relanza una vez.
                    if (!retried) {
                        retried = true
                        try {
                            request(TdApi.CancelDownloadFile(file.id, false))
                        } catch (e: Exception) { }
                        request(TdApi.DownloadFile(file.id, 32, 0, 0, false))
                        lastProgressAt = System.currentTimeMillis()
                    }
                }
            }
            completedPath(current)?.let { return it to resolved }
        }
        throw Exception("Telegram: descarga sin completar (60 min)")
    }

    // Historial de documentos/fotos del chat, reciente primero.
    fun chatHistoryDocuments(
        chatId: Long, fromMessageId: Long = 0, limit: Int = 100
    ): List<TelegramHistoryMessage> {
        if (!isAuthorized) throw Exception("Telegram: sesión de cuenta no iniciada")
        val result = request(
            TdApi.GetChatHistory(chatId, fromMessageId, 0, limit, false)
        ) as TdApi.Messages
        val out = mutableListOf<TelegramHistoryMessage>()
        for (message in result.messages ?: emptyArray()) {
            if (message.id == 0L) continue
            when (val content = message.content) {
                is TdApi.MessageDocument -> {
                    val doc = content.document
                    val file = doc?.document
                    out.add(
                        TelegramHistoryMessage(
                            chatId = if (message.chatId != 0L) message.chatId else chatId,
                            messageId = message.id,
                            date = message.date,
                            fileName = doc?.fileName ?: "",
                            fileSize = file?.let {
                                if (it.size > 0) it.size else it.expectedSize
                            } ?: 0L,
                            mimeType = doc?.mimeType ?: "",
                            isPhoto = false
                        )
                    )
                }
                is TdApi.MessagePhoto -> {
                    val file = fileFromContent(content)
                    out.add(
                        TelegramHistoryMessage(
                            chatId = if (message.chatId != 0L) message.chatId else chatId,
                            messageId = message.id,
                            date = message.date,
                            fileName = "",
                            fileSize = file?.let {
                                if (it.size > 0) it.size else it.expectedSize
                            } ?: 0L,
                            mimeType = "image/jpeg",
                            isPhoto = true
                        )
                    )
                }
                else -> { }
            }
        }
        return out
    }
}
