package com.gtarayici.browser.webapp

import java.net.URI

/**
 * Web uygulamasının kapsamı (W3C bildirim kuralları): aynı kaynak ve kapsam yolunun altındaki adresler. Yalnızca metnin
 * başına bakmak yetmez: "https://site.com" kapsamı "https://site.com.kotu.net" adresini de içeriyor sanılırdı ve adres
 * çubuğu olmayan pencerede sahte site açılabilirdi.
 */
object WebAppScope {
    fun contains(scope: String?, url: String): Boolean {
        val base = parse(scope ?: return false) ?: return false
        val page = parse(url) ?: return false
        if (base.scheme != page.scheme || !base.host.equals(page.host, ignoreCase = true) || port(base) != port(page)) return false
        return page.rawPath.orEmpty().ifEmpty { "/" }.startsWith(base.rawPath.orEmpty().ifEmpty { "/" })
    }

    private fun parse(url: String): URI? {
        // Yol dışında kalanlar karşılaştırmaya girmez; java.net.URI'nin kabul etmediği karakterler çoğunlukla oradadır.
        val plain = url.substringBefore('#').substringBefore('?').trim()
        val uri = runCatching { URI(plain) }.getOrNull() ?: runCatching { URI(plain.substringBefore("://") + "://" + plain.substringAfter("://").substringBefore('/') + "/") }.getOrNull()
        return uri?.takeIf { it.host != null && it.scheme in setOf("http", "https") }
    }

    private fun port(uri: URI) = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
}
