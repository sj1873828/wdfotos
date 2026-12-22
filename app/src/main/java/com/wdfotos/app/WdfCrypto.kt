package com.wdfotos.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Cifrado de wdFotos, dos formatos que conviven:
//
// WDF1 (histórico, idéntico al de la app Flutter pho): cabecera
// "WDF1" + sal (16) + nonce (12) + AES-256-GCM(cifrado‖tag 16) de
// todo el archivo como un solo bloque. Clave PBKDF2-HMAC-SHA256,
// 120.000 iteraciones, 32 bytes. AAD fija "wdFotos-telegram-v1".
// Sigue siendo el formato de WebDAV, de la copia .wdfotos, de las
// previews de Telegram y de las imágenes nuevas de Telegram.
//
// WDF2 (streaming, común con ytdltel; solo vídeos nuevos de
// Telegram): cabecera de 44 bytes = magic ASCII "WDF2" (4) + sal
// (16) + noncePrefix (8 aleatorios) + chunkSize u32 BE (= 1048576)
// + plainSize u64 BE + 4 bytes de reserva a cero (los campos
// suman 40; la cabecera es de 44 y la reserva va al final, dentro
// de la cabecera que firma la AAD). Misma clave PBKDF2-HMAC-SHA256 de 120.000
// iteraciones y AES-256 con la contraseña de ajustes. El bloque i
// (desde 0) cifra hasta chunkSize bytes en claro con nonce de 12
// bytes = noncePrefix || u32BE(i) y AAD = ASCII
// "wdFotos-telegram-v2" || cabecera44 || u64BE(i) ||
// u32BE(longitud en claro del bloque); el resultado es
// AES-GCM(bloque) + tag de 16 bytes. El bloque i empieza en el
// desplazamiento cifrado 44 + i * (chunkSize + 16); el último mide
// según plainSize. Así cualquier bloque se descifra suelto, sin
// descargar ni descifrar el resto: eso permite reproducir y buscar
// (seek) en el vídeo pidiendo a Telegram solo los rangos cifrados
// de los bloques necesarios.
object WdfCrypto {

    private const val ITERATIONS = 120_000
    private val MAGIC = "WDF1".toByteArray(Charsets.UTF_8)
    private val AAD = "wdFotos-telegram-v1".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    const val WDF2_HEADER_SIZE = 44
    const val WDF2_CHUNK_SIZE = 1_048_576
    const val WDF2_TAG_SIZE = 16
    private val MAGIC2 = "WDF2".toByteArray(Charsets.UTF_8)
    private val AAD2_PREFIX = "wdFotos-telegram-v2".toByteArray(Charsets.UTF_8)

    fun isWdf1(head: ByteArray): Boolean =
        head.size >= 4 && MAGIC.indices.all { head[it] == MAGIC[it] }

    fun isWdf2(head: ByteArray): Boolean =
        head.size >= 4 && MAGIC2.indices.all { head[it] == MAGIC2[it] }

    fun isEncrypted(head: ByteArray): Boolean = isWdf1(head) || isWdf2(head)

    // PBKDF2-HMAC-SHA256 a mano: el proveedor de Android no garantiza
    // PBKDF2WithHmacSHA256 en todas las versiones y así el resultado es
    // idéntico al de pho (pointycastle) siempre.
    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(ITERATIONS - 1) {
            u = mac.doFinal(u)
            for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
        }
        return SecretKeySpec(out, "AES")
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, nonce: ByteArray): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, key(password, salt), GCMParameterSpec(128, nonce))
        cipher.updateAAD(AAD)
        return cipher
    }

    // Siempre WDF1: previews de Telegram y copia .wdfotos.
    fun encryptBytes(plain: ByteArray, password: String): ByteArray {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val body = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce).doFinal(plain)
        return MAGIC + salt + nonce + body
    }

    // Lee WDF1 y WDF2 completos en memoria (archivos pequeños).
    fun decryptBytes(data: ByteArray, password: String): ByteArray {
        if (isWdf2(data)) {
            val header = parseWdf2Header(data, data.size.toLong())
            val decryptor = Wdf2Decryptor(header, password)
            val out = ByteArrayOutputStream()
            var index = 0L
            while (index < header.blockCount) {
                val offset = header.cipherOffset(index)
                val length = header.cipherChunkLength(index)
                require(offset + length <= data.size) {
                    "archivo WDF2 truncado"
                }
                out.write(
                    decryptor.decryptBlock(
                        index,
                        data.copyOfRange(offset.toInt(), (offset + length).toInt())
                    )
                )
                index++
            }
            require(data.size.toLong() == header.encryptedSize) {
                "archivo WDF2 con datos de más"
            }
            return out.toByteArray()
        }
        require(data.size >= 48 && isWdf1(data)) { "formato cifrado no reconocido" }
        val salt = data.copyOfRange(4, 20)
        val nonce = data.copyOfRange(20, 32)
        return cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
            .doFinal(data.copyOfRange(32, data.size))
    }

    // Cifra WDF1 por trozos sin cargar el archivo entero en memoria.
    // WebDAV y las imágenes de Telegram siguen por aquí.
    fun encryptStream(input: InputStream, output: OutputStream, password: String) {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)
        output.write(MAGIC)
        output.write(salt)
        output.write(nonce)
        pump(input, output, cipher)
    }

    // Cifra WDF2 por bloques de 1 MiB. plainSize debe ser el tamaño
    // exacto en claro (va en la cabecera); si el flujo da otro
    // número de bytes se falla en visible y no se sube nada.
    fun encryptStreamV2(
        input: InputStream, output: OutputStream,
        password: String, plainSize: Long
    ) {
        require(plainSize >= 0) { "tamaño en claro desconocido para WDF2" }
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val noncePrefix = ByteArray(8).also { random.nextBytes(it) }
        val header = Wdf2Header(
            salt = salt,
            noncePrefix = noncePrefix,
            chunkSize = WDF2_CHUNK_SIZE,
            plainSize = plainSize,
            headerBytes = buildWdf2Header(salt, noncePrefix, WDF2_CHUNK_SIZE, plainSize)
        )
        val key = key(password, salt)
        output.write(header.headerBytes)
        var index = 0L
        var remaining = plainSize
        val buffer = ByteArray(WDF2_CHUNK_SIZE)
        while (remaining > 0) {
            val wanted = minOf(remaining, WDF2_CHUNK_SIZE.toLong()).toInt()
            val read = readFully(input, buffer, wanted)
            require(read == wanted) {
                "el archivo leído no coincide con el tamaño seleccionado; no se sube"
            }
            output.write(encryptBlock(header, key, index, buffer, wanted))
            remaining -= wanted
            index++
        }
        require(input.read() < 0) {
            "el archivo leído no coincide con el tamaño seleccionado; no se sube"
        }
        output.flush()
    }

    // Descifra completo un WDF1 o un WDF2 (descarga entera: compartir,
    // cifrar selección, abrir un vídeo antiguo, etc.).
    fun decryptStream(input: InputStream, output: OutputStream, password: String) {
        val magic = ByteArray(4)
        require(readFully(input, magic, 4) == 4) { "formato cifrado no reconocido" }
        when {
            isWdf1(magic) -> {
                val rest = ByteArray(28)
                require(readFully(input, rest, 28) == 28) {
                    "formato WDF1 truncado"
                }
                val salt = rest.copyOfRange(0, 16)
                val nonce = rest.copyOfRange(16, 28)
                pump(input, output, cipher(Cipher.DECRYPT_MODE, password, salt, nonce))
            }
            isWdf2(magic) -> {
                val rest = ByteArray(WDF2_HEADER_SIZE - 4)
                require(readFully(input, rest, rest.size) == rest.size) {
                    "formato WDF2 truncado"
                }
                val header = parseWdf2Header(magic + rest)
                val decryptor = Wdf2Decryptor(header, password)
                var index = 0L
                while (index < header.blockCount) {
                    val length = header.cipherChunkLength(index).toInt()
                    val chunk = ByteArray(length)
                    require(readFully(input, chunk, length) == length) {
                        "archivo WDF2 truncado"
                    }
                    output.write(decryptor.decryptBlock(index, chunk))
                    index++
                }
                require(input.read() < 0) { "archivo WDF2 con datos de más" }
                output.flush()
            }
            else -> throw IllegalArgumentException("formato cifrado no reconocido")
        }
    }

    private fun pump(input: InputStream, output: OutputStream, cipher: Cipher) {
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n > 0) cipher.update(buffer, 0, n)?.let { output.write(it) }
        }
        cipher.doFinal()?.let { output.write(it) }
        output.flush()
    }

    private fun readFully(input: InputStream, buffer: ByteArray, length: Int): Int {
        var read = 0
        while (read < length) {
            val n = input.read(buffer, read, length - read)
            if (n < 0) break
            read += n
        }
        return read
    }

    fun head(file: File): ByteArray = file.inputStream().use { input ->
        val buffer = ByteArray(48)
        val read = readFully(input, buffer, buffer.size)
        buffer.copyOf(read)
    }

    // ---------- WDF2: cabecera y bloques ----------

    class Wdf2Header(
        val salt: ByteArray,
        val noncePrefix: ByteArray,
        val chunkSize: Int,
        val plainSize: Long,
        val headerBytes: ByteArray
    ) {
        val blockCount: Long
            get() = if (plainSize == 0L) 0L
            else (plainSize + chunkSize - 1) / chunkSize

        val encryptedSize: Long
            get() = WDF2_HEADER_SIZE + plainSize + blockCount * WDF2_TAG_SIZE

        fun plainChunkLength(index: Long): Long {
            require(index in 0 until blockCount) { "bloque WDF2 fuera de rango" }
            val start = index * chunkSize
            return minOf(chunkSize.toLong(), plainSize - start)
        }

        fun cipherChunkLength(index: Long): Long =
            plainChunkLength(index) + WDF2_TAG_SIZE

        // Desplazamiento cifrado del bloque i: 44 + i*(chunkSize+16).
        fun cipherOffset(index: Long): Long =
            WDF2_HEADER_SIZE + index * (chunkSize.toLong() + WDF2_TAG_SIZE)
    }

    // encryptedSize (si se conoce) desambigua plainSize: en nuestro
    // formato va en 32..39 con la reserva a cero en 40..43; si un
    // archivo de la otra app lo llevara en 36..43, el tamaño cifrado
    // total lo delata y se lee igual. La AAD usa la cabecera entera
    // en ambos casos.
    fun parseWdf2Header(
        bytes: ByteArray, encryptedSize: Long = -1L
    ): Wdf2Header {
        require(bytes.size >= WDF2_HEADER_SIZE && isWdf2(bytes)) {
            "formato WDF2 no reconocido"
        }
        val headerBytes = bytes.copyOfRange(0, WDF2_HEADER_SIZE)
        val chunkSize = readU32(headerBytes, 28)
        require(chunkSize in 1..(16L * 1024 * 1024)) {
            "tamaño de bloque WDF2 no válido"
        }
        var plainSize = readU64(headerBytes, 32)
        if (encryptedSize > 0) {
            fun totalFor(plain: Long): Long = if (plain < 0) -1L else
                WDF2_HEADER_SIZE + plain +
                    (if (plain == 0L) 0L
                    else (plain + chunkSize - 1) / chunkSize) * WDF2_TAG_SIZE
            if (totalFor(plainSize) != encryptedSize) {
                val alternative = readU64(headerBytes, 36)
                if (totalFor(alternative) == encryptedSize) {
                    plainSize = alternative
                }
            }
        }
        require(plainSize >= 0) { "tamaño WDF2 no válido" }
        return Wdf2Header(
            salt = headerBytes.copyOfRange(4, 20),
            noncePrefix = headerBytes.copyOfRange(20, 28),
            chunkSize = chunkSize.toInt(),
            plainSize = plainSize,
            headerBytes = headerBytes
        )
    }

    // Tamaño en claro a partir del tamaño cifrado WDF2 (para el
    // índice al reconstruir desde el historial). -1 si no cuadra.
    fun plainSizeFromEncryptedSizeV2(encryptedSize: Long): Long {
        if (encryptedSize < WDF2_HEADER_SIZE) return -1L
        val payload = encryptedSize - WDF2_HEADER_SIZE
        if (payload == 0L) return 0L
        val blocks = (payload - 1) / (WDF2_CHUNK_SIZE + WDF2_TAG_SIZE) + 1
        val plain = payload - blocks * WDF2_TAG_SIZE
        if (plain <= 0) return -1L
        val check = WDF2_HEADER_SIZE + plain +
            ((plain + WDF2_CHUNK_SIZE - 1) / WDF2_CHUNK_SIZE) * WDF2_TAG_SIZE
        return if (check == encryptedSize) plain else -1L
    }

    private fun buildWdf2Header(
        salt: ByteArray, noncePrefix: ByteArray, chunkSize: Int, plainSize: Long
    ): ByteArray {
        val header = ByteArray(WDF2_HEADER_SIZE)
        MAGIC2.copyInto(header, 0)
        salt.copyInto(header, 4)
        noncePrefix.copyInto(header, 20)
        writeU32(header, 28, chunkSize.toLong())
        writeU64(header, 32, plainSize)
        // Bytes 40..43 quedan a cero: la cabecera es de 44 bytes y
        // plainSize u64 ocupa 32..39; los 4 últimos son reserva a
        // cero dentro de la cabecera firmada por la AAD.
        return header
    }

    private fun blockCipher(
        mode: Int, header: Wdf2Header, key: SecretKeySpec,
        index: Long, plainLength: Long
    ): Cipher {
        require(index in 0..0xFFFF_FFFFL) { "bloque WDF2 fuera de rango" }
        val nonce = ByteArray(12)
        header.noncePrefix.copyInto(nonce, 0)
        writeU32(nonce, 8, index)
        val aad = ByteArrayOutputStream()
        aad.write(AAD2_PREFIX)
        aad.write(header.headerBytes)
        val indexBytes = ByteArray(8)
        writeU64(indexBytes, 0, index)
        aad.write(indexBytes)
        val lengthBytes = ByteArray(4)
        writeU32(lengthBytes, 0, plainLength)
        aad.write(lengthBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray())
        return cipher
    }

    private fun encryptBlock(
        header: Wdf2Header, key: SecretKeySpec,
        index: Long, plain: ByteArray, plainLength: Int
    ): ByteArray = blockCipher(
        Cipher.ENCRYPT_MODE, header, key, index, plainLength.toLong()
    ).doFinal(plain, 0, plainLength)

    // Descifrador WDF2 con la clave ya derivada una sola vez: cada
    // bloque se descifra suelto (streaming y seek).
    class Wdf2Decryptor(
        val header: Wdf2Header,
        password: String
    ) {
        private val key = key(password, header.salt)

        fun decryptBlock(index: Long, cipherChunk: ByteArray): ByteArray {
            require(cipherChunk.size.toLong() == header.cipherChunkLength(index)) {
                "bloque WDF2 incompleto"
            }
            return blockCipher(
                Cipher.DECRYPT_MODE, header, key, index,
                header.plainChunkLength(index)
            ).doFinal(cipherChunk)
        }
    }

    private fun writeU32(out: ByteArray, offset: Int, value: Long) {
        out[offset] = (value ushr 24).toByte()
        out[offset + 1] = (value ushr 16).toByte()
        out[offset + 2] = (value ushr 8).toByte()
        out[offset + 3] = value.toByte()
    }

    private fun writeU64(out: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            out[offset + i] = (value ushr (56 - 8 * i)).toByte()
        }
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    private fun readU64(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }
}
