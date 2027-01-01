package com.gtarayici.browser.watch

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Sayfayı oturumsuz (çerezsiz, giriş yapılmamış) indirir. Betikler çalışmaz: yalnızca sunucunun gönderdiği içerik görülür. */
object WatchFetcher {
    private const val MAX_BYTES = 6 * 1024 * 1024
    private const val MAX_REDIRECTS = 6
    private const val TIMEOUT = 20_000
    private val USER_AGENT = "Mozilla/5.0 (Android ${android.os.Build.VERSION.RELEASE}; Mobile; rv:${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION.substringBefore('.')}.0) " +
        "Gecko/${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION.substringBefore('.')}.0 Firefox/${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION.substringBefore('.')}.0"

    fun document(url: String, port: Int?): Document {
        val proxy = port?.let { Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", it)) } ?: Proxy.NO_PROXY
        var address = URL(url.substringBefore('#'))
        repeat(MAX_REDIRECTS) {
            require(address.protocol == "https" || address.protocol == "http")
            val connection = address.openConnection(proxy) as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT
                connection.readTimeout = TIMEOUT
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                connection.setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag() + ",en;q=0.5")
                val code = connection.responseCode
                if (code in 300..399) {
                    val next = URL(address, connection.getHeaderField("Location") ?: error("HTTP $code"))
                    // Şifreli sayfa şifresize düşürülmez.
                    require(address.protocol == "http" || next.protocol == "https")
                    address = next
                    return@repeat
                }
                check(code == HttpURLConnection.HTTP_OK) { "HTTP $code" }
                val type = connection.contentType.orEmpty()
                check(type.isEmpty() || "html" in type || "xml" in type) { "html değil" }
                val bytes = connection.inputStream.use { it.readUpTo(MAX_BYTES) }
                val charset = Regex("charset=\"?([\\w-]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)?.takeIf { runCatching { charset(it) }.isSuccess }
                return Jsoup.parse(ByteArrayInputStream(bytes), charset, address.toString())
            } finally {
                connection.disconnect()
            }
        }
        error("çok fazla yönlendirme")
    }

    private fun java.io.InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
