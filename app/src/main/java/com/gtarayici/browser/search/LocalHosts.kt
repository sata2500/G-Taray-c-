package com.gtarayici.browser.search

/**
 * Ev ya da iş yeri ağındaki adresler (modem arayüzü, yazıcı, depolama aygıtı). Bunların hemen hiçbirinde geçerli bir
 * güvenlik sertifikası olmadığından, şema yazılmadıysa http ile açılır.
 */
object LocalHosts {
    private val SUFFIXES = listOf(".localhost", ".local", ".lan", ".home", ".home.arpa", ".internal")

    fun isLocal(host: String): Boolean {
        val name = host.lowercase().trimEnd('.')
        if (name == "localhost" || name == "::1" || name == "[::1]" || SUFFIXES.any(name::endsWith)) return true
        val parts = name.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
        if (parts.size != 4) return false
        val (a, b) = parts
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)
    }

    /** "192.168.1.1:8080/ayar" gibi şemasız bir girdinin sunucu adı. */
    fun hostOf(input: String): String =
        input.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@').substringBefore(':')
}
