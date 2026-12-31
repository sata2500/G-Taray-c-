package com.gtarayici.browser.bridge

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.security.Principal
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Köprünün telefon tarafını bilgisayarda gerçek kişilerle konuşturur: `tools/device-bridge/test-telefon.mjs` bu testi
 * KOPRU_DIR ile başlatır; sunucu, araç programı, gerçek `adb` ve sahte adbd oradadır. Tek başına çalıştırılınca atlanır.
 */
class BridgeInteropTest {
    private val dir = System.getenv("KOPRU_DIR")?.let(::File)

    private object JvmTls : AdbTls {
        override fun wrap(socket: Socket, key: AdbKey): SSLSocket {
            val context = SSLContext.getInstance("TLSv1.3")
            context.init(arrayOf(BridgeKeyManager(key)), arrayOf(TrustAny), null)
            return (context.socketFactory.createSocket(socket, "localhost", socket.port, true) as SSLSocket).apply { startHandshake() }
        }
        override fun exportKeyingMaterial(socket: SSLSocket, label: String, length: Int) = error("yalnızca Android'de")
    }

    private object TrustAny : X509ExtendedTrustManager() {
        override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) = Unit
        override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) = Unit
        override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?, s: Socket?) = Unit
        override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?, s: Socket?) = Unit
        override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?, e: SSLEngine?) = Unit
        override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?, e: SSLEngine?) = Unit
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    /** Üçü aynı anda: betik adımları hangi sırayla isterse istesin birbirini beklemez. */
    @Test
    fun interop() {
        assumeTrue(dir != null)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        listOf(::pairing, ::phone, ::oldAuthAndUnknownKey)
            .map { part -> kotlin.concurrent.thread { runCatching(part).onFailure { it.printStackTrace(); errors += it } } }
            .forEach { it.join() }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    /** Gerçek `adb pair` ↔ bizim SPAKE2 kodumuz (telefon rolünde). */
    private fun pairing() {
        ServerSocket(0, 5, AdbClient.loopback()).use { server ->
            File(dir, "esleme-port").writeText("${server.localPort}")
            server.soTimeout = 60_000
            val names = List(2) { attempt ->
                server.accept().use { s ->
                    val exported = java.io.DataInputStream(s.getInputStream()).run { ByteArray(64).also(::readFully) }
                    val code = if (attempt == 0) "111111" else "123456"
                    runCatching { AdbPairing.exchange(s, Spake2(client = false, code.toByteArray() + exported), AdbPairing.PEER_GUID, "adb-sahte-abc123") }
                }
            }
            assertTrue("${names[0]}", names[0].exceptionOrNull() is AdbPairing.WrongCodeException)
            assertTrue("${names[1]}", "@" in names[1].getOrThrow())
        }
    }

    private fun phone() {
        val key = AdbKey.loadOrCreate(File(dir, "anahtar"))
        File(dir, "acik.der").writeBytes(key.public.encoded)
        val port = waitFor(File(dir, "adbd-port")).toInt()
        val scope = BridgeScope.valueOf(waitFor(File(dir, "kapsam")))
        val policy = BridgePolicy(scope, emptySet())
        val adb = AdbClient.connect(port, key, JvmTls)
        val host = object : BridgeHost {
            override fun adb() = adb
            override fun hello() = """{"model":"Kotlin","release":"17","product":"p","device":"d","scope":"$scope","features":"shell_v2,cmd"}"""
            override fun virtualShot() = null
            override fun virtualTree() = "<agac/>".toByteArray()
            override fun type(text: String) = if (text == "Çığ: 🎈") null else "yazılamıyor"
            override fun notify(text: String) = text == "bitti 🎈"
            override fun ask(text: String, options: List<String>, onAnswer: (String?) -> Unit): () -> Unit {
                kotlin.concurrent.thread { Thread.sleep(200); onAnswer(options.last() + " 🎈") }
                return {}
            }
            override fun installedApk(packageName: String) = File(dir, "eski.apk")
            override fun apkSink() = object : BridgeHost.ApkSink {
                val out = ByteArrayOutputStream()
                override val size get() = out.size().toLong()
                override fun write(data: ByteArray) = out.write(data)
                override fun close() = Unit
                override fun finish() = String(out.toByteArray(), 0, 200).substringBefore('\n') to true
                override fun read(consumer: (ByteArray) -> Unit) = out.toByteArray().asList().chunked(100_000).forEach { consumer(it.toByteArray()) }
                override fun discard() = Unit
            }
        }
        val ended = CountDownLatch(1)
        lateinit var session: BridgeSession
        session = BridgeSession(System.getenv("KOPRU_SERVER"), policy, host, object : BridgeSession.Listener {
            override fun onAsk(code: String) {
                File(dir, "kod").writeText(code)
                session.accept(true)
            }
            override fun onConnection(online: Boolean) = println("bağlantı: $online")
            override fun onAction(text: String, allowed: Boolean) = println("${if (allowed) "+" else "-"} $text")
            override fun onEnd(reason: BridgeSession.End) {
                File(dir, "son").writeText(reason.name)
                ended.countDown()
            }
        })
        session.start()
        File(dir, "baglanti").writeText(session.link)
        assertTrue(ended.await(110, TimeUnit.SECONDS))
        adb.close()
    }

    private fun oldAuthAndUnknownKey() {
        val key = AdbKey.loadOrCreate(File(dir, "anahtar2"))
        File(dir, "acik2.der").writeBytes(key.public.encoded)
        val old = waitFor(File(dir, "adbd-eski-port")).toInt()
        AdbClient.connect(old, key, JvmTls).run {
            assertTrue(String(read("shell:echo merhaba")).startsWith("merhaba"))
            close()
        }
        val stranger = AdbKey.loadOrCreate(File(dir, "yabanci"))
        for (port in listOf(old, waitFor(File(dir, "adbd-port")).toInt())) {
            val error = runCatching { AdbClient.connect(port, stranger, JvmTls) }.exceptionOrNull()
            assertTrue("$port: $error", error is AdbNotPairedException)
        }
        // Wi‑Fi'siz kip: telefon sorar, kullanıcı izin verir.
        AdbClient.connect(old, stranger, JvmTls, askUser = true).run {
            assertTrue(String(read("shell:echo izinli")).startsWith("izinli"))
            close()
        }
    }

    private fun waitFor(file: File): String {
        repeat(600) {
            if (file.exists() && file.length() > 0) return file.readText()
            Thread.sleep(100)
        }
        error("$file yok")
    }
}
