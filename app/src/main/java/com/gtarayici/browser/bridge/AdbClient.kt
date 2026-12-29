package com.gtarayici.browser.bridge

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/** TLS'in Android'e özgü yanı (testlerde başka bir sağlayıcıyla değiştirilir). */
interface AdbTls {
    fun wrap(socket: Socket, key: AdbKey): SSLSocket
    fun exportKeyingMaterial(socket: SSLSocket, label: String, length: Int): ByteArray
}

/** Telefonun hata ayıklama hizmetindeki tek bir akış. */
interface AdbPipe {
    /** [done], hizmet veriyi alınca çalışır. */
    fun write(data: ByteArray, done: () -> Unit = {})
    fun close()
}

interface AdbPipeListener {
    fun onOpen() {}

    /** [ack] çağrılana dek hizmet yeni veri yollamaz. */
    fun onData(data: ByteArray, ack: () -> Unit)
    fun onClose()
}

interface AdbTransport {
    val banner: Map<String, String>
    fun open(service: String, listener: AdbPipeListener): AdbPipe
    fun close()
}

/** Kimlik kabul edilmedi: telefon bu tarayıcıyla eşlenmemiş ya da eşleme silinmiş. */
class AdbNotPairedException : IOException("eşlenmemiş")

/**
 * Telefonun kendi hata ayıklama hizmetine (adbd) 127.0.0.1 üzerinden bağlanan küçük adb istemcisi. Kablosuz hata
 * ayıklamada TLS, "Wi‑Fi olmadan" kipinde (tcpip) eski imzalı kimlik denetimi kullanılır.
 */
class AdbClient private constructor(private val socket: Socket, private val key: AdbKey, private val tls: AdbTls) : AdbTransport {
    override var banner: Map<String, String> = emptyMap()
        private set
    var onClosed: () -> Unit = {}

    private var input = DataInputStream(socket.getInputStream().buffered(64 * 1024))
    private var output: OutputStream = socket.getOutputStream()
    private var secure: SSLSocket? = null
    private var maxData = 4096
    private val pipes = ConcurrentHashMap<Int, Pipe>()
    private var nextId = 1
    @Volatile private var closed = false

    private fun handshake(askUser: Boolean) {
        send(CNXN, VERSION, MAX_DATA, "host::features=$FEATURES".toByteArray())
        var signed = false
        var asked = false
        while (true) {
            val p = read()
            when (p.command) {
                STLS -> {
                    send(STLS, STLS_VERSION, 0)
                    val s = tls.wrap(socket, key)
                    secure = s
                    input = DataInputStream(s.inputStream.buffered(64 * 1024))
                    output = s.outputStream
                }
                AUTH -> {
                    if (p.arg0 != AUTH_TOKEN || asked || (signed && !askUser)) throw AdbNotPairedException()
                    if (signed) {
                        // Anahtar tanınmıyor: telefon "Hata ayıklamaya izin verilsin mi?" diye sorar, yanıtı beklenir.
                        asked = true
                        socket.soTimeout = ASK_TIMEOUT
                        send(AUTH, AUTH_PUBLIC_KEY, 0, key.adbPublicKey.toByteArray() + 0)
                    } else {
                        signed = true
                        send(AUTH, AUTH_SIGNATURE, 0, key.signToken(p.data))
                    }
                }
                CNXN -> {
                    maxData = minOf(p.arg1, MAX_DATA)
                    banner = parseBanner(String(p.data, Charsets.UTF_8))
                    return
                }
                else -> throw IOException("beklenmeyen adb iletisi")
            }
        }
    }

    private fun start() {
        socket.soTimeout = 0
        thread(name = "kopru-adb", isDaemon = true) {
            runCatching { while (!closed) dispatch(read()) }
            close()
        }
    }

    private fun dispatch(p: Packet) {
        val pipe = pipes[p.arg1]
        when (p.command) {
            OKAY -> pipe?.acknowledged(p.arg0)
            WRTE -> if (pipe == null) send(CLSE, p.arg1, p.arg0) else pipe.listener.onData(p.data) { runCatching { send(OKAY, pipe.id, p.arg0) } }
            CLSE -> if (pipe != null && pipes.remove(pipe.id) != null) pipe.listener.onClose()
        }
    }

    override fun open(service: String, listener: AdbPipeListener): AdbPipe {
        val pipe = synchronized(pipes) { Pipe(nextId++, listener).also { pipes[it.id] = it } }
        try {
            if (closed) throw IOException("kapalı")
            send(OPEN, pipe.id, 0, service.toByteArray() + 0)
        } catch (_: IOException) {
            if (pipes.remove(pipe.id) != null) listener.onClose()
        }
        return pipe
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
        val open = pipes.values.toList()
        pipes.clear()
        open.forEach { it.listener.onClose() }
        onClosed()
    }

    private inner class Pipe(val id: Int, val listener: AdbPipeListener) : AdbPipe {
        private var remote = 0
        private var waiting = true // açılış ya da son WRTE için OKAY bekleniyor
        private val queue = ArrayDeque<Pair<ByteArray, () -> Unit>>()
        private var current: (() -> Unit)? = null

        override fun write(data: ByteArray, done: () -> Unit) {
            synchronized(this) {
                var at = 0
                do { // boş veri de tek parça gider
                    val end = minOf(at + maxData, data.size)
                    queue += (if (at == 0 && end == data.size) data else data.copyOfRange(at, end)) to (if (end == data.size) done else ({}))
                    at = end
                } while (at < data.size)
            }
            pump()
        }

        fun acknowledged(remoteId: Int) {
            val (opened, done) = synchronized(this) {
                val first = remote == 0
                remote = remoteId
                waiting = false
                first to current.also { current = null }
            }
            if (opened) listener.onOpen()
            done?.invoke()
            pump()
        }

        private fun pump() {
            val data = synchronized(this) {
                if (waiting) return
                val (data, done) = queue.removeFirstOrNull() ?: return
                waiting = true
                current = done
                data
            }
            runCatching { send(WRTE, id, remote, data) }
        }

        override fun close() {
            if (pipes.remove(id) != null) runCatching { send(CLSE, id, remote) }
        }
    }

    private class Packet(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xff }).putInt(command.inv()).put(data)
        synchronized(this) {
            output.write(b.array())
            output.flush()
        }
    }

    private fun read(): Packet {
        val head = ByteArray(24).also(input::readFully)
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val (command, arg0, arg1, size) = List(4) { b.getInt() }
        if (size !in 0..MAX_DATA) throw IOException("adb iletisi çok büyük")
        return Packet(command, arg0, arg1, ByteArray(size).also(input::readFully))
    }

    companion object {
        private const val CNXN = 0x4e584e43
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        private const val AUTH = 0x48545541
        private const val STLS = 0x534c5453
        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_PUBLIC_KEY = 3
        private const val ASK_TIMEOUT = 60_000
        private const val VERSION = 0x01000001
        private const val STLS_VERSION = 0x01000000
        private const val MAX_DATA = 1024 * 1024
        private const val FEATURES = "shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,abb,abb_exec"
        fun loopback(): InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

        /** Bağlanır; eşleme yoksa [AdbNotPairedException] ([askUser] ise önce telefonun izin penceresi beklenir). Engelleyicidir. */
        fun connect(port: Int, key: AdbKey, tls: AdbTls, timeout: Int = 10_000, askUser: Boolean = false): AdbClient {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(loopback(), port), timeout)
                socket.tcpNoDelay = true
                socket.soTimeout = timeout
                val client = AdbClient(socket, key, tls)
                try {
                    client.handshake(askUser)
                } catch (e: IOException) {
                    // adbd tanımadığı anahtarda TLS'i kabul edip hemen kapatır.
                    if (client.secure != null && (e is EOFException || e is java.net.SocketException || e is javax.net.ssl.SSLException)) throw AdbNotPairedException()
                    throw e
                }
                client.start()
                return client
            } catch (e: IOException) {
                socket.close()
                throw e
            }
        }

        /** `device::ro.product.model=X;features=a,b` */
        fun parseBanner(text: String): Map<String, String> = text.substringAfter("::", "").trimEnd('\u0000').split(';')
            .mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    }
}

/** "Eşleme koduyla cihaz eşle" penceresindeki altı haneli kodla bir kez yapılan eşleştirme. */
object AdbPairing {
    class WrongCodeException : IOException("kod yanlış")

    private const val VERSION: Byte = 1
    private const val TYPE_SPAKE2: Byte = 0
    private const val TYPE_PEER_INFO: Byte = 1
    /** Kimlik türleri: tarayıcı açık anahtarını, telefon kendi adını yollar. */
    const val PEER_KEY: Byte = 0
    const val PEER_GUID: Byte = 1
    private const val PEER_INFO_SIZE = 8192
    private const val LABEL = "adb-label\u0000"

    /** Engelleyicidir. */
    fun pair(port: Int, code: String, key: AdbKey, tls: AdbTls, timeout: Int = 15_000) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(AdbClient.loopback(), port), timeout)
            socket.soTimeout = timeout
            socket.tcpNoDelay = true
            val secure = tls.wrap(socket, key)
            val password = code.toByteArray() + tls.exportKeyingMaterial(secure, LABEL, 64)
            exchange(secure, Spake2(client = true, password), PEER_KEY, key.adbPublicKey)
        }
    }

    /** Karşı tarafın kimliğini döndürür; kod yanlışsa [WrongCodeException]. */
    fun exchange(socket: Socket, spake: Spake2, kind: Byte, identity: String): String {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        send(output, TYPE_SPAKE2, spake.message)
        val theirs = receive(input, TYPE_SPAKE2)
        val secret = BridgeProtocol.hkdf(spake.finish(theirs), ByteArray(0), "adb pairing_auth aes-128-gcm key".toByteArray(), 16)
        send(output, TYPE_PEER_INFO, cipher(Cipher.ENCRYPT_MODE, secret).doFinal(ByteArray(PEER_INFO_SIZE).also { it[0] = kind; identity.toByteArray().copyInto(it, 1) }))
        val info = try {
            cipher(Cipher.DECRYPT_MODE, secret).doFinal(receive(input, TYPE_PEER_INFO))
        } catch (_: EOFException) {
            throw WrongCodeException() // telefon çözemeyince bağlantıyı kapatır
        } catch (_: java.security.GeneralSecurityException) {
            throw WrongCodeException()
        } catch (_: java.net.SocketException) {
            throw WrongCodeException()
        }
        return String(info, 1, info.size - 1, Charsets.UTF_8).trimEnd('\u0000')
    }

    private fun cipher(mode: Int, key: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12))) }

    private fun send(output: OutputStream, type: Byte, data: ByteArray) {
        output.write(ByteBuffer.allocate(6 + data.size).put(VERSION).put(type).putInt(data.size).put(data).array())
        output.flush()
    }

    private fun receive(input: DataInputStream, type: Byte): ByteArray {
        val version = input.readByte()
        val got = input.readByte()
        val size = input.readInt()
        if (version != VERSION || got != type || size !in 1..PEER_INFO_SIZE * 2) throw IOException("eşleştirme iletisi beklenmedik")
        return ByteArray(size).also(input::readFully)
    }
}

/** adbd hangi yetkiliyi sorarsa sorsun aynı anahtarı sunar. */
class BridgeKeyManager(private val key: AdbKey) : javax.net.ssl.X509ExtendedKeyManager() {
    override fun chooseClientAlias(types: Array<String>?, issuers: Array<java.security.Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(types: Array<String>?, issuers: Array<java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) = ALIAS
    override fun getCertificateChain(alias: String?) = arrayOf(key.certificate)
    override fun getPrivateKey(alias: String?) = key.private
    override fun getClientAliases(type: String?, issuers: Array<java.security.Principal>?) = arrayOf(ALIAS)
    override fun getServerAliases(type: String?, issuers: Array<java.security.Principal>?): Array<String>? = null
    override fun chooseServerAlias(type: String?, issuers: Array<java.security.Principal>?, socket: Socket?): String? = null

    private companion object {
        const val ALIAS = "adb"
    }
}
