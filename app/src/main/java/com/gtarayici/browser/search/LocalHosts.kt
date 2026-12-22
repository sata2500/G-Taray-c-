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

    /** Başka bir aygıttaki yerel ağ adresi (telefonun kendisi, yani localhost hariç). */
    fun isLan(host: String): Boolean {
        val name = host.lowercase().trimEnd('.').removeSurrounding("[", "]")
        // IPv6: fc00::/7 (özel ağ) ve fe80::/10 (bağlantı yerel)
        if (':' in name) return name.startsWith("fc") || name.startsWith("fd") || name.take(3) in setOf("fe8", "fe9", "fea", "feb")
        if (name == "localhost" || name.endsWith(".localhost") || name.startsWith("127.")) return false
        return isLocal(name)
    }

    /** "192.168.1.1:8080/ayar" gibi şemasız bir girdinin sunucu adı. */
    fun hostOf(input: String): String =
        input.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@').substringBefore(':')
}
