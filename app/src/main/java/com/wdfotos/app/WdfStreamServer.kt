package com.wdfotos.app

import java.io.BufferedOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Collections
import javax.crypto.AEADBadTagException

// Servidor HTTP local mínimo para reproducir un vídeo WDF2 de
// Telegram sin descargar el archivo entero: escucha solo en
// 127.0.0.1 con puerto efímero y una ruta con token aleatorio,
// sirve rangos (Range) al reproductor y, por cada bloque de 1 MiB
// que haga falta, pide a TDLib solo el rango cifrado de ese bloque
// y lo descifra bajo demanda. Caché pequeña de bloques descifrados
// (6 MiB) para que el seek hacia atrás cercano no repita descarga.
// Se cierra al salir del visor o al cambiar de página; un servidor
// nuevo sustituye al anterior. Sin librerías.
object WdfStreamServer {

    @Volatile
    var lastError: String = ""
        private set

    private var current: Session? = null

    fun isStreamUri(uri: String?): Boolean =
        uri != null && uri.startsWith("http://127.0.0.1:")

    @Synchronized
    fun start(
        handle: TelegramFileHandle,
        header: WdfCrypto.Wdf2Header,
        password: String,
        mimeType: String
    ): String {
        closeCurrentLocked()
        lastError = ""
        val session = Session(handle, header, password, mimeType)
        current = session
        return session.uri
    }

    @Synchronized
    fun closeCurrent() = closeCurrentLocked()

    private fun closeCurrentLocked() {
        current?.close()
        current = null
    }

    private class Session(
        private val handle: TelegramFileHandle,
        private val header: WdfCrypto.Wdf2Header,
        password: String,
        mimeType: String
    ) : Closeable {

        private val decryptor = WdfCrypto.Wdf2Decryptor(header, password)
        private val mime = if (mimeType.startsWith("video/") &&
            !mimeType.contains("*")
        ) {
            mimeType
        } else {
            "video/mp4"
        }
        private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        private val serverSocket =
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val sockets =
            Collections.newSetFromMap(Collections.synchronizedMap(HashMap<Socket, Boolean>()))
        private val fetchLock = Any()
        private val cache = object : LinkedHashMap<Long, ByteArray>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Long, ByteArray>?
            ): Boolean = size > 6
        }

        @Volatile
        private var closed = false

        val uri: String
            get() = "http://127.0.0.1:${serverSocket.localPort}/$token/video"

        init {
            Thread {
                while (!closed) {
                    try {
                        val socket = serverSocket.accept()
                        sockets.add(socket)
                        Thread {
                            try {
                                serve(socket)
                            } catch (e: Exception) {
                                // Cliente que se va o servidor cerrado:
                                // nada que mostrar por una conexión.
                            } finally {
                                sockets.remove(socket)
                                try { socket.close() } catch (e: Exception) { }
                            }
                        }.apply { isDaemon = true }.start()
                    } catch (e: Exception) {
                        if (closed) break
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        override fun close() {
            closed = true
            try { serverSocket.close() } catch (e: Exception) { }
            synchronized(sockets) {
                sockets.toList().forEach {
                    try { it.close() } catch (e: Exception) { }
                }
                sockets.clear()
            }
            synchronized(cache) { cache.clear() }
        }

        // Bloque descifrado, de la caché o pidiendo a TDLib solo su
        // rango cifrado. Las descargas se serializan: TDLib lleva
        // una descarga por archivo y dos rangos a la vez se pisan.
        private fun block(index: Long): ByteArray {
            synchronized(cache) { cache[index]?.let { return it } }
            synchronized(fetchLock) {
                synchronized(cache) { cache[index]?.let { return it } }
                if (closed) throw Exception("Reproducción cerrada")
                val cipherChunk = TdTelegram.downloadRange(
                    handle,
                    header.cipherOffset(index),
                    header.cipherChunkLength(index)
                ) { closed }
                val plain = try {
                    decryptor.decryptBlock(index, cipherChunk)
                } catch (e: AEADBadTagException) {
                    throw Exception(
                        "Contraseña de cifrado incorrecta o vídeo WDF2 dañado"
                    )
                }
                synchronized(cache) { cache[index] = plain }
                return plain
            }
        }

        private fun serve(socket: Socket) {
            socket.soTimeout = 30_000
            val input = socket.getInputStream()
            val request = StringBuilder()
            var matched = 0
            while (request.length < 16_384) {
                val b = input.read()
                if (b < 0) return
                request.append(b.toChar())
                matched = when {
                    b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                    b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                    else -> 0
                }
                if (matched == 4) break
            }
            val lines = request.toString().split("\r\n")
            val parts = lines.firstOrNull()?.split(" ") ?: return
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            val output = BufferedOutputStream(socket.getOutputStream())
            if (path != "/$token/video" || (method != "GET" && method != "HEAD")) {
                respondText(output, 404, "Not Found", "No encontrado")
                return
            }
            val size = header.plainSize
            var start = 0L
            var end = size - 1
            var partial = false
            val range = lines.firstOrNull {
                it.lowercase().startsWith("range:")
            }?.substringAfter(':')?.trim()
            if (range != null && size > 0) {
                val spec = range.removePrefix("bytes=").trim()
                val dash = spec.indexOf('-')
                if (dash >= 0 && !spec.contains(',')) {
                    val from = spec.substring(0, dash).trim()
                    val to = spec.substring(dash + 1).trim()
                    when {
                        from.isEmpty() -> {
                            val suffix = to.toLongOrNull()
                            if (suffix == null || suffix <= 0) {
                                respondRangeError(output, size)
                                return
                            }
                            start = maxOf(0L, size - suffix)
                            partial = true
                        }
                        else -> {
                            val parsedStart = from.toLongOrNull()
                            if (parsedStart == null || parsedStart >= size) {
                                respondRangeError(output, size)
                                return
                            }
                            start = parsedStart
                            end = to.toLongOrNull()?.let { minOf(it, size - 1) }
                                ?: (size - 1)
                            if (end < start) {
                                respondRangeError(output, size)
                                return
                            }
                            partial = true
                        }
                    }
                }
            }
            val length = if (size == 0L) 0L else end - start + 1
            // Antes de responder se trae el primer bloque: si la
            // contraseña no vale o Telegram no da el rango, el
            // reproductor recibe un error claro en vez de un vídeo
            // en negro, y el visor puede mostrar el motivo.
            var firstBlock: ByteArray? = null
            if (method == "GET" && length > 0) {
                firstBlock = try {
                    block(start / header.chunkSize)
                } catch (e: Exception) {
                    lastError = e.message ?: "No se pudo reproducir el vídeo"
                    respondText(output, 500, "Error", lastError)
                    return
                }
            }
            val head = StringBuilder()
            head.append(
                if (partial) "HTTP/1.1 206 Partial Content\r\n"
                else "HTTP/1.1 200 OK\r\n"
            )
            head.append("Content-Type: $mime\r\n")
            head.append("Accept-Ranges: bytes\r\n")
            head.append("Content-Length: $length\r\n")
            if (partial) {
                head.append("Content-Range: bytes $start-$end/$size\r\n")
            }
            head.append("Connection: close\r\n\r\n")
            output.write(head.toString().toByteArray(Charsets.UTF_8))
            if (method == "HEAD" || length == 0L) {
                output.flush()
                return
            }
            socket.soTimeout = 0
            var position = start
            try {
                while (position <= end && !closed) {
                    val index = position / header.chunkSize
                    val plain = if (firstBlock != null &&
                        index == start / header.chunkSize
                    ) {
                        firstBlock!!
                    } else {
                        block(index)
                    }
                    val offsetInBlock = (position - index * header.chunkSize).toInt()
                    val count = minOf(
                        (plain.size - offsetInBlock).toLong(),
                        end - position + 1
                    ).toInt()
                    if (count <= 0) break
                    output.write(plain, offsetInBlock, count)
                    output.flush()
                    position += count
                }
            } catch (e: Exception) {
                // Seek o salida del reproductor cortan la conexión;
                // un fallo de descarga a mitad queda en lastError
                // para que el visor lo enseñe si el vídeo se para.
                if (!closed) {
                    val message = e.message ?: ""
                    if (message.isNotEmpty() &&
                        !message.contains("Broken pipe", ignoreCase = true) &&
                        !message.contains("Connection reset", ignoreCase = true)
                    ) {
                        lastError = message
                    }
                }
            }
            try { output.flush() } catch (e: Exception) { }
        }

        private fun respondText(
            output: BufferedOutputStream, code: Int, title: String, body: String
        ) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            output.write(
                ("HTTP/1.1 $code $title\r\nContent-Type: text/plain; " +
                    "charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
            )
            output.write(bytes)
            output.flush()
        }

        private fun respondRangeError(output: BufferedOutputStream, size: Long) {
            output.write(
                ("HTTP/1.1 416 Range Not Satisfiable\r\n" +
                    "Content-Range: bytes */$size\r\nContent-Length: 0\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
            )
            output.flush()
        }
    }
}
