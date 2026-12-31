package com.gtarayici.browser.search

import androidx.core.net.toUri
import android.net.Uri
import mozilla.components.support.ktx.util.URLStringUtils

/** Gizlilik dostu seçenekler önce gelir; varsayılan DuckDuckGo'dur. */
enum class SearchEngine(val title: String, private val template: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s"),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
    ECOSIA("Ecosia", "https://www.ecosia.org/search?q=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s"),
    YANDEX("Yandex", "https://yandex.com.tr/search/?text=%s"),

    /** Kullanıcının adresini girdiği arama motoru ([CustomSearch]). */
    CUSTOM("Özel", ""),
    ;

    fun searchUrl(query: String): String {
        val pattern = if (this == CUSTOM) CustomSearch.template.ifBlank { DUCKDUCKGO.template } else template
        return pattern.replace("%s", Uri.encode(query.trim()))
    }

    companion object {
        /** Adres bir arama sonucu sayfasıysa aranan metin ("…/?q=hava+durumu" → "hava durumu"); değilse null. */
        fun queryOf(url: String): String? = entries.filter { it != CUSTOM }.firstNotNullOfOrNull { engine ->
            val prefix = engine.template.substringBefore('?') + "?"
            val parameter = engine.template.substringAfter('?').substringBefore("=%s")
            if (!url.startsWith(prefix)) return@firstNotNullOfOrNull null
            url.substringAfter('?').substringBefore('#').split('&')
                .firstOrNull { it.startsWith("$parameter=") }
                ?.let { runCatching { java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrNull() }
                ?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * Özel arama motorunun adres kalıbı ("https://ornek.com/ara?q=%s"); ayarlardan yüklenir. Kalıp geçersizse ya da boşsa
 * DuckDuckGo kullanılır.
 */
object CustomSearch {
    @Volatile var template: String = ""

    /** Kalıp geçerli mi: http(s) adresi ve içinde %s. */
    fun isValid(pattern: String): Boolean {
        val text = pattern.trim()
        return (text.startsWith("https://") || text.startsWith("http://")) && text.contains("%s") && !text.contains(' ')
    }

    /** "https://www.ornek.com/ara?q=%s" → "ornek.com" (seçenek listesinde gösterilir). */
    fun label(pattern: String): String = runCatching { java.net.URI(pattern.replace("%s", "x")).host.removePrefix("www.") }.getOrNull().orEmpty()
}

object UrlInput {
    /**
     * Kullanıcının yazdığı metni yüklenecek adrese dönüştürür: adres gibi görünüyorsa
     * (şema yoksa HTTPS ile, yerel ağ adresinde HTTP ile) açılır, değilse seçili arama motorunda aranır.
     */
    fun toLoadableUrl(input: String, engine: SearchEngine): String {
        val text = input.trim()
        if (text.isEmpty()) return "about:blank"
        val lower = text.lowercase()
        return when {
            DIRECT_SCHEMES.any { lower.startsWith(it) } -> text
            text.contains(' ') || !URLStringUtils.isURLLike(text) -> engine.searchUrl(text)
            text.contains("://") -> text
            LocalHosts.isLocal(LocalHosts.hostOf(text)) -> "http://$text"
            else -> "https://$text"
        }
    }

    /** Adres çubuğunda gösterilecek sade metin: şema ve "www." gizlenir. */
    fun displayUrl(url: String): String {
        if (url.isBlank() || url == "about:blank") return ""
        com.gtarayici.browser.reading.SavedPages.hostOf(url)?.let { return it }
        val plain = url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
        // Yol kısmındaki "%C4%B0stanbul" gibi kodlamalar okunur hale getirilir; alan adına dokunulmaz.
        val slash = plain.indexOf('/')
        return if (slash < 0) plain else plain.substring(0, slash) + decodeForDisplay(plain.substring(slash))
    }

    /**
     * Yüzde kodlamalarını yalnızca gösterim için çözer. Anlamı değiştirecek ayraçlar (/ ? # & = % +) ve boşluk,
     * denetim karakterleri kodlu bırakılır; geçersiz UTF-8 dizileri olduğu gibi kalır.
     */
    internal fun decodeForDisplay(text: String): String {
        if ('%' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '%') {
                // Ardışık %XX dizisini baytlara topla.
                val bytes = java.io.ByteArrayOutputStream()
                var j = i
                while (j + 2 < text.length && text[j] == '%' && text[j + 1].isHex() && text[j + 2].isHex()) {
                    bytes.write(text.substring(j + 1, j + 3).toInt(16))
                    j += 3
                }
                if (j == i) {
                    out.append(text[i]); i++; continue
                }
                out.append(decodeRun(text.substring(i, j), bytes.toByteArray()))
                i = j
            } else {
                out.append(text[i]); i++
            }
        }
        return out.toString()
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun decodeRun(encoded: String, bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        val decoded = runCatching { decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
            ?: return encoded
        if (decoded.any { it.code <= 0x20 || it.code == 0x7F || it in KEEP_ENCODED || Character.isISOControl(it) ||
                Character.getType(it) == Character.FORMAT.toInt() }
        ) {
            return encoded
        }
        return decoded
    }

    private const val KEEP_ENCODED = "/?#&=%+"

    private val DIRECT_SCHEMES = listOf("about:", "view-source:", "data:", "moz-extension:")

    fun host(url: String): String = com.gtarayici.browser.reading.SavedPages.hostOf(url) ?:
        runCatching { url.toUri().host.orEmpty().removePrefix("www.") }.getOrDefault("")
}
