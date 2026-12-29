package com.gtarayici.browser.vpn

/**
 * Yapıştırılan metni tek tek sunucu bağlantılarına ayırır: JSON ve WireGuard yapılandırması tek parça kalır,
 * abonelik içerikleri (düz veya base64, satır satır bağlantılar) bölünür.
 */
internal fun splitVpnInput(input: String): List<String> {
    val text = input.trim()
    if (text.startsWith("{") || text.contains("[Interface]", ignoreCase = true)) return listOf(text)
    val decoded = if (!text.contains("://")) {
        runCatching { String(java.util.Base64.getMimeDecoder().decode(text)) }.getOrDefault(text)
    } else {
        text
    }
    return decoded.lines().map(String::trim).filter { it.contains("://") && !it.startsWith("#") }
}

private val VPN_FILE_ENDINGS = Regex("""(\.(ovpn|conf|json|txt))+$""", RegexOption.IGNORE_CASE)
private val VPN_SHORT_WORDS = setOf("usa", "us", "uk", "uae", "udp", "tcp", "wg", "p2p")

/** "usa-chicago-udp.ovpn" → "USA Chicago UDP". Dosya adı anlamlı değilse null. */
internal fun vpnNameFromFile(fileName: String): String? =
    fileName.replace(VPN_FILE_ENDINGS, "").split('-', '_', ' ').filter { it.isNotBlank() }
        .joinToString(" ") { word -> if (word.lowercase() in VPN_SHORT_WORDS) word.uppercase(java.util.Locale.ROOT) else word.replaceFirstChar { it.uppercaseChar() } }
        .takeIf { name -> name.any(Char::isLetter) }
