package com.gtarayici.browser.downloads.manager

import java.util.concurrent.ConcurrentHashMap
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response

/**
 * İndirme istekleri motorun ağından geçer ([engine]). Motor, sayfa adresini (Referer) indirmelerde yalnızca site adına
 * kısaltarak gönderir ("https://ornek.com/"); oynatıcı ise tam adresi gönderir ve bazı sunucular bunu denetleyip 403 verir.
 * Böyle bir sunucuda istek, başlıkları olduğu gibi gönderen doğrudan bağlantıyla ([direct]; VPN açıksa onun üzerinden)
 * yinelenir ve sunucu kabul ederse sonraki istekler de oradan gider.
 */
class RefererClient(
    private val engine: Client,
    private val direct: Client,
    private val userAgent: () -> String?,
) : Client() {
    private val strict = ConcurrentHashMap.newKeySet<String>()

    override fun fetch(request: Request): Response {
        val host = RequestContext.hostOf(request.url)
        if (host != null && host in strict && shortened(request)) return exact(request)
        val response = engine.fetch(request)
        if (response.status != 403 && response.status != 401 || host == null || !shortened(request)) return response
        val second = runCatching { exact(request) }.getOrNull() ?: return response
        if (second.status !in 200..299) {
            second.close()
            return response
        }
        response.close()
        strict += host
        return second
    }

    /** Motor bu isteğin sayfa adresini kısaltır mı? */
    private fun shortened(request: Request): Boolean {
        val referer = request.headers?.get("Referer") ?: return false
        return request.method == Request.Method.GET && referer.trimEnd('/') != originOf(referer)
    }

    /** Yönlendirmeler elle izlenir: çerez ve yetki başlığı başka bir sunucuya taşınmaz. */
    private fun exact(request: Request): Response {
        val start = RequestContext.hostOf(request.url)
        var url = request.url
        repeat(MAX_REDIRECTS) {
            val headers = MutableHeaders()
            val foreign = RequestContext.hostOf(url) != start
            request.headers?.forEach { header ->
                if (!foreign || header.name.lowercase() !in PRIVATE_HEADERS) headers.append(header.name, header.value)
            }
            if (headers["User-Agent"] == null) userAgent()?.let { headers.set("User-Agent", it) }
            val response = direct.fetch(request.copy(url = url, headers = headers, redirect = Request.Redirect.MANUAL))
            val next = response.headers["Location"]?.takeIf { response.status in 300..399 } ?: return response
            response.close()
            url = HlsParser.resolve(url, next)
            if (!url.startsWith("http")) throw java.io.IOException("Geçersiz yönlendirme")
        }
        throw java.io.IOException("Çok fazla yönlendirme")
    }

    private companion object {
        const val MAX_REDIRECTS = 6
        val PRIVATE_HEADERS = setOf("cookie", "authorization")
    }
}
