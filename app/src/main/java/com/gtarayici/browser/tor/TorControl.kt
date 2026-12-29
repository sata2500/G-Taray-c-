package com.gtarayici.browser.tor

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import java.io.File
import net.freehaven.tor.control.TorControlConnection

/**
 * Çalışan Tor'un denetim soketi. Kitaplığın kendi bağlantısı kullanılmaz: soket dosyası oluştuğu anda bir kez dener,
 * Tor henüz dinlemiyorsa vazgeçer; o Tor bir daha ne izlenebilir ne kapatılabilir. Buradaki bağlantı yeniden denenir.
 */
internal class TorControl private constructor(private val socket: LocalSocket, private val connection: TorControlConnection) {
    /** Tor'un süreci (uygulamanın ":tor" süreci). */
    private val pid = getInfo("process/pid")?.trim()?.toIntOrNull()

    fun getInfo(key: String): String? = runCatching { connection.getInfo(key) }.getOrNull()

    fun signal(name: String) {
        runCatching { connection.signal(name) }
    }

    /** Tor'a kapanmasını söyler; Tor önce durumunu (seçili giriş düğümlerini) diske yazar. */
    fun shutdown() {
        runCatching { connection.shutdownTor("SHUTDOWN") }
        runCatching { socket.close() }
    }

    /** Süreci sonlandırır: sonraki Tor temiz bir süreçte başlar. */
    fun kill() {
        if (pid != null && pid != Process.myPid()) Process.killProcess(pid)
    }

    companion object {
        /** Tor henüz dinlemiyorsa null. */
        fun open(file: File): TorControl? {
            val socket = connect(file) ?: return null
            return runCatching {
                val connection = TorControlConnection(socket.inputStream, socket.outputStream)
                connection.launchThread(true)
                connection.authenticate(ByteArray(0))
                TorControl(socket, connection)
            }.onFailure { runCatching { socket.close() } }.getOrNull()
        }

        fun listening(file: File): Boolean = connect(file)?.also { runCatching { it.close() } } != null

        private fun connect(file: File): LocalSocket? {
            val socket = LocalSocket()
            return runCatching {
                socket.connect(LocalSocketAddress(file.path, LocalSocketAddress.Namespace.FILESYSTEM))
                socket
            }.onFailure { runCatching { socket.close() } }.getOrNull()
        }
    }
}
