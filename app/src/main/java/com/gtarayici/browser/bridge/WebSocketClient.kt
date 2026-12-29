package com.gtarayici.browser.bridge

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/** Buluşma noktasına açılan WebSocket (RFC 6455, istemci tarafı, eklentisiz). */
class WebSocketClient private constructor(private val socket: Socket, private val input: DataInputStream, private val output: OutputStream) {
    interface Listener {
        fun onText(text: String)
        fun onBinary(data: ByteArray)

        /** Bir kez; bağlantı her nasıl biterse bitsin. */
        fun onClosed()
    }

    class RefusedException(val status: Int) : IOException("HTTP $status")

    private val random = SecureRandom()
    @Volatile private var closed = false

    /** Okumaya başlar; olaylar bu iş parçacığında gelir. */
    fun start(listener: Listener) {
        socket.soTimeout = PING_EVERY
        thread(name = "kopru-ws", isDaemon = true) {
            runCatching { readLoop(listener) }
            close()
            listener.onClosed()
        }
    }

    fun send(data: ByteArray) = frame(BINARY, data)
    fun send(text: String) = frame(TEXT, text.toByteArray())

    fun close() {
        if (closed) return
        closed = true
        // Yazma takılmışsa kapanış iletisi beklenmez: soket kapanınca iki taraf da çözülür.
        thread(name = "kopru-ws-kapat", isDaemon = true) {
            Thread.sleep(500)
            runCatching { socket.close() }
        }
        runCatching { frame(CLOSE, byteArrayOf(0x03, 0xe8.toByte())) }
    }

    private fun readLoop(listener: Listener) {
        val message = java.io.ByteArrayOutputStream()
        var type = 0
        var silent = 0
        while (!closed) {
            val first = try {
                input.readUnsignedByte()
            } catch (e: java.net.SocketTimeoutException) {
                if (++silent > 2) throw e
                frame(PING, ByteArray(0))
                continue
            }
            silent = 0
            val opcode = first and 0x0f
            val second = input.readUnsignedByte()
            if (first and 0x70 != 0 || second and 0x80 != 0) throw IOException("WebSocket çerçevesi geçersiz")
            val size = when (val n = second and 0x7f) {
                126 -> input.readUnsignedShort().toLong()
                127 -> input.readLong()
                else -> n.toLong()
            }
            if (size < 0 || message.size() + size > MAX_MESSAGE) throw IOException("WebSocket iletisi çok büyük")
            val data = ByteArray(size.toInt())
            readBody(data)
            when (opcode) {
                TEXT, BINARY, CONTINUATION -> {
                    if (opcode != CONTINUATION) type = opcode
                    message.write(data)
                    if (first and 0x80 != 0) {
                        val whole = message.toByteArray()
                        message.reset()
                        if (type == TEXT) listener.onText(String(whole, Charsets.UTF_8)) else listener.onBinary(whole)
                    }
                }
                PING -> frame(PONG, data)
                PONG -> Unit
                else -> return
            }
        }
    }

    /** Çerçevenin ortasında kısa duraklamalar kopma sayılmaz. */
    private fun readBody(data: ByteArray) {
        var at = 0
        var silent = 0
        while (at < data.size) {
            try {
                val n = input.read(data, at, data.size - at)
                if (n < 0) throw java.io.EOFException()
                at += n
                silent = 0
            } catch (e: java.net.SocketTimeoutException) {
                if (++silent > 2) throw e
            }
        }
    }

    private fun frame(opcode: Int, data: ByteArray) {
        val head = ByteBuffer.allocate(14).put((0x80 or opcode).toByte())
        when {
            data.size < 126 -> head.put((0x80 or data.size).toByte())
            data.size < 65536 -> head.put((0x80 or 126).toByte()).putShort(data.size.toShort())
            else -> head.put((0x80 or 127).toByte()).putLong(data.size.toLong())
        }
        val mask = ByteArray(4).also(random::nextBytes)
        head.put(mask)
        val out = ByteArray(head.position() + data.size)
        head.array().copyInto(out, 0, 0, head.position())
        val start = head.position()
        for (i in data.indices) out[start + i] = (data[i].toInt() xor mask[i and 3].toInt()).toByte()
        synchronized(this) {
            output.write(out)
            output.flush()
        }
    }

    companion object {
        private const val CONTINUATION = 0
        private const val TEXT = 1
        private const val BINARY = 2
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10
        private const val PING_EVERY = 20_000
        private const val TIMEOUT = 20_000
        private const val MAX_MESSAGE = 4L * 1024 * 1024
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        /** [url] http(s) ile başlar. Engelleyicidir; sunucu reddederse [RefusedException]. */
        fun connect(url: String, headers: Map<String, String>): WebSocketClient {
            val uri = URI(url)
            val secure = uri.scheme == "https"
            val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(uri.host, port), TIMEOUT)
                plain.soTimeout = TIMEOUT
                plain.tcpNoDelay = true
                val socket = if (secure) tls(plain, uri.host, port) else plain
                val key = Base64.getEncoder().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
                val request = buildString {
                    append("GET ${uri.rawPath}${uri.rawQuery?.let { "?$it" }.orEmpty()} HTTP/1.1\r\n")
                    append("Host: ${uri.host}${if (uri.port > 0) ":${uri.port}" else ""}\r\n")
                    append("Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: $key\r\n")
                    headers.forEach { (k, v) -> append("$k: $v\r\n") }
                    append("\r\n")
                }
                val output = socket.getOutputStream()
                output.write(request.toByteArray(Charsets.ISO_8859_1))
                output.flush()
                val input = DataInputStream(socket.getInputStream().buffered(64 * 1024))
                val status = line(input).split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("HTTP yanıtı geçersiz")
                val answer = generateSequence { line(input).ifEmpty { null } }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
                if (status != 101) throw RefusedException(status)
                val expected = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray()))
                if (answer["sec-websocket-accept"] != expected) throw IOException("WebSocket yanıtı geçersiz")
                return WebSocketClient(socket, input, output)
            } catch (e: IOException) {
                plain.close()
                throw e
            }
        }

        private fun tls(plain: Socket, host: String, port: Int): SSLSocket {
            val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            return socket
        }

        private fun line(input: DataInputStream): String {
            val out = StringBuilder()
            while (true) {
                val c = input.readUnsignedByte()
                if (c == '\n'.code) return out.trimEnd('\r').toString()
                out.append(c.toChar())
                if (out.length > 8192) throw IOException("HTTP yanıtı çok uzun")
            }
        }
    }
}
