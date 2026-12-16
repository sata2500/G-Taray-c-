package com.gtarayici.browser.extensions

import java.net.URI
import java.net.URLDecoder

/**
 * Kullanıcının yazdığı ya da açık sayfanın adresinden hangi eklentinin kurulacağını çıkarır.
 *
 * Firefox Eklentileri sitesi (addons.mozilla.org, kısaca AMO) Android'de yalnızca geliştiricisinin "Android'de de
 * çalışır" diye işaretlediği eklentilere "Firefox'a ekle" düğmesi gösterir. Masaüstü için yapılmış eklentiler de imzalı
 * aynı .xpi dosyasıyla gelir ve GeckoView onları kurabilir; eksik olan yalnızca sitedeki düğme. Bu yüzden eklentiyi
 * adresinden ya da adından bulup dosyasını kendimiz indiriyoruz.
 */
sealed interface AmoRef {
    /** AMO'daki eklentinin kısa adı (slug), kimliği (ör. `uBlock0@raymondhill.net`) ya da sayı kimliği. */
    data class Addon(val idOrSlug: String) : AmoRef

    /** Doğrudan bir .xpi dosyasının https adresi. */
    data class File(val url: String) : AmoRef

    /** Ada göre arama (ör. "tree style tab"). */
    data class Query(val text: String) : AmoRef
}

object AmoLink {
    const val HOST = "addons.mozilla.org"
    const val API = "https://addons.mozilla.org/api/v5/addons"

    /** Masaüstü eklentileri dahil tüm eklentilerin listesi. */
    const val ALL_EXTENSIONS_URL = "https://addons.mozilla.org/tr/firefox/extensions/"

    private val SLUG = Regex("^[A-Za-z0-9][A-Za-z0-9._\\-]*$")
    private val GUID = Regex("^(\\{[0-9A-Fa-f\\-]{36}\\}|[A-Za-z0-9._+\\-]+@[A-Za-z0-9._\\-]+)$")

    /** Yazılanı çözer; boşsa ya da tanınmayan bir site adresiyse null. */
    fun parse(input: String): AmoRef? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) {
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val path = uri.rawPath.orEmpty()
            if (host == HOST) {
                addonSlug(uri)?.let { return AmoRef.Addon(it) }
                if (path.endsWith(".xpi", ignoreCase = true) && uri.scheme.equals("https", true)) return AmoRef.File(text)
                return null
            }
            // Başka sitelerden yalnızca https üzerinden .xpi dosyası (imzasız dosyaları motor zaten kurmaz).
            return if (uri.scheme.equals("https", true) && path.endsWith(".xpi", ignoreCase = true)) AmoRef.File(text) else null
        }
        if (GUID.matches(text)) return AmoRef.Addon(text)
        if (SLUG.matches(text)) {
            // "onetab", "tree-style-tab" gibi kısa adlar önce doğrudan denenir; bulunamazsa aramaya düşülür.
            return AmoRef.Addon(text)
        }
        return AmoRef.Query(text)
    }

    /** Adres AMO'daki bir eklentinin sayfasıysa kısa adı (ör. `.../tr/firefox/addon/onetab/` → `onetab`). */
    fun addonPageSlug(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.host?.lowercase() != HOST) return null
        return addonSlug(uri)
    }

    private fun addonSlug(uri: URI): String? {
        val parts = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        val index = parts.indexOf("addon")
        if (index < 0 || index + 1 >= parts.size) return null
        val slug = runCatching { URLDecoder.decode(parts[index + 1], "UTF-8") }.getOrNull()?.trim().orEmpty()
        return slug.takeIf { it.isNotEmpty() && it != "reviews" }
    }
}
