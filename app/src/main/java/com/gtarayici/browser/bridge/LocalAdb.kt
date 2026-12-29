package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Telefonun kendi kablosuz hata ayıklama hizmetini bulur, eşler ve bağlanır. Bütün işlevler engelleyicidir. */
@RequiresApi(Build.VERSION_CODES.S)
class LocalAdb(private val key: AdbKey) {
    sealed interface Result {
        class Connected(val client: AdbClient, val port: Int) : Result

        /** Hizmet açık ama bu tarayıcı eşlenmemiş (ya da eşleme silinmiş). */
        data object NotPaired : Result

        /** Kablosuz hata ayıklama kapalı. */
        data object NotFound : Result
    }

    /**
     * Bağlantı noktası her açılışta değişir. Ağda duyurusunu (mDNS) dinlemek yerine telefonun kendi içindeki açık
     * bağlantı noktaları denenir: bir saniyeden kısa sürer, ek izin istemez, üreticinin mDNS kısıtlarından etkilenmez.
     */
    fun connect(hint: Int): Result {
        // Wi‑Fi gerektirmeyen sabit bağlantı noktası açıksa hep o yeğlenir.
        attempt(BridgeManager.TCP_PORT)?.let { if (it is Result.Connected) return it }
        if (hint > 0 && hint != BridgeManager.TCP_PORT) attempt(hint)?.let { if (it is Result.Connected) return it }
        val results = parallel(openPorts()) { attempt(it) }.filterNotNull()
        val connected = results.filterIsInstance<Result.Connected>()
        connected.drop(1).forEach { it.client.close() }
        return connected.firstOrNull() ?: results.firstOrNull() ?: Result.NotFound
    }

    /** Bu bağlantı noktasında hata ayıklama hizmeti yoksa null. */
    fun attempt(port: Int, askUser: Boolean = false): Result? = try {
        Result.Connected(AdbClient.connect(port, key, Tls, timeout = 4_000, askUser), port)
    } catch (_: AdbNotPairedException) {
        Result.NotPaired
    } catch (_: Exception) {
        null
    }

    enum class Pairing { DONE, WRONG_CODE, NOT_FOUND }

    /** "Eşleme koduyla cihaz eşle" penceresi açıkken. */
    fun pair(code: String): Pairing {
        val results = parallel(openPorts()) { port ->
            try {
                AdbPairing.pair(port, code, key, Tls, timeout = 6_000)
                Pairing.DONE
            } catch (_: AdbPairing.WrongCodeException) {
                Pairing.WRONG_CODE
            } catch (_: Exception) {
                null
            }
        }
        return results.firstOrNull { it == Pairing.DONE } ?: results.firstOrNull { it != null } ?: Pairing.NOT_FOUND
    }

    private fun openPorts(): List<Int> = parallel(EPHEMERAL.chunked(EPHEMERAL.count() / WORKERS + 1)) { ports ->
        ports.filter { port ->
            runCatching { Socket().use { it.connect(InetSocketAddress(AdbClient.loopback(), port), 200) } }.isSuccess
        }
    }.flatten()

    private fun <T, R> parallel(items: List<T>, block: (T) -> R): List<R> {
        if (items.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(WORKERS)
        return try {
            pool.invokeAll(items.map { Callable { block(it) } }).map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    private object Tls : AdbTls {
        override fun wrap(socket: Socket, key: AdbKey): SSLSocket {
            val context = SSLContext.getInstance("TLSv1.3")
            context.init(arrayOf(BridgeKeyManager(key)), arrayOf(OwnPhone), SecureRandom())
            val secure = context.socketFactory.createSocket(socket, "localhost", socket.port, true) as SSLSocket
            secure.enabledProtocols = arrayOf("TLSv1.3")
            secure.startHandshake()
            return secure
        }

        override fun exportKeyingMaterial(socket: SSLSocket, label: String, length: Int): ByteArray =
            checkNotNull(SSLSockets.exportKeyingMaterial(socket, label, null, length))
    }

    /** adbd kendi ürettiği sertifikayı sunar; bağlantı telefonun içinden (127.0.0.1) çıkmadığı için denetlenecek ad yoktur. */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object OwnPhone : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    private companion object {
        val EPHEMERAL = 30000..61000
        const val WORKERS = 16
    }
}
