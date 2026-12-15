package com.gtarayici.browser.search

/**
 * Başka uygulamalardan (bağlantı açma, paylaşma) gelen adreslerin denetimi.
 *
 * Bildirimdeki niyet süzgeci yalnızca http/https kabul eder, ama açık bir niyet (explicit intent) süzgeci atlar.
 * Denetim olmasa başka bir uygulama tarayıcıya file:// (uygulamanın kendi dosyaları dahil), about:config,
 * javascript:, resource:, moz-extension: gibi adresler açtırabilirdi.
 */
object ExternalUrls {
    private val ALLOWED_SCHEMES = setOf("http", "https")

    fun isAllowed(url: String): Boolean {
        val trimmed = url.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return false
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme !in ALLOWED_SCHEMES) return false
        // "https:" tek başına ya da "https:evil" gibi eksik adresler kabul edilmez.
        return trimmed.regionMatches(colon, "://", 0, 3) && trimmed.length > colon + 3
    }
}
