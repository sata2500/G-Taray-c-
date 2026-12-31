package com.gtarayici.browser.links

import com.gtarayici.browser.search.LocalHosts

/** Uygulamaların açabildiği bağlantılarda ne yapılacağı. */
enum class AppLinksMode { ASK, ALWAYS, NEVER }

/** Sayfanın yüklemek istediği adres ve isteğin nasıl başladığı. */
data class LinkRequest(
    val url: String,
    /** Bağlantının bulunduğu sayfa. */
    val from: String?,
    /** Kullanıcı dokundu. */
    val gesture: Boolean,
    val redirect: Boolean,
    /** Adres çubuğu, yer imi, geçmiş gibi uygulamanın kendisinin başlattığı yükleme. */
    val direct: Boolean,
    val subframe: Boolean,
    val private: Boolean,
)

/**
 * Bağlantının başka bir uygulamada açılıp açılmayacağının kuralları (Android'e bağlı olmayan, sınanabilir kısım).
 *
 * İki tür bağlantı vardır: web adresleri (https://play.google.com/…) tarayıcıda da açılabilir; "market://",
 * "intent://", "whatsapp://" gibi adresleri ise yalnızca bir uygulama açabilir.
 */
object AppLinkRules {
    enum class Decision { IGNORE, ASK, OPEN }

    /** Tarayıcının kendi açtığı ya da web sayfasına hiç açtırılmayacak şemalar. */
    private val NEVER_EXTERNAL = setOf(
        "about", "blob", "chrome", "content", "data", "fido", "file", "ftp", "jar", "javascript", "moz-extension",
        "moz-safe-about", "resource", "view-source", "ws", "wss",
    )

    /** Telefonun kendi ekranlarını açan, yalnızca hazırlık yapan bağlantılar (arama başlatmaz, ileti göndermez). */
    private val EVERYDAY = setOf("tel", "mailto", "sms", "smsto", "mms", "mmsto", "geo")

    fun schemeOf(url: String): String? =
        url.trim().substringBefore(':', "").lowercase().takeIf { s -> s.isNotEmpty() && s[0] in 'a'..'z' && s.all { it in 'a'..'z' || it in '0'..'9' || it in "+-." } }

    fun isWeb(url: String): Boolean = schemeOf(url).let { it == "http" || it == "https" }

    /** Bu istek için telefondaki uygulamalara bakılsın mı? */
    fun shouldLookUp(request: LinkRequest, mode: AppLinksMode): Boolean {
        val scheme = schemeOf(request.url) ?: return false
        if (scheme in NEVER_EXTERNAL) return false
        if (!isWeb(request.url)) {
            // Reklam çerçeveleri kendiliğinden uygulama açtıramaz.
            return !request.subframe || request.gesture
        }
        return mode != AppLinksMode.NEVER &&
            !request.subframe &&
            // Adresi kendisi yazan ya da yer iminden açan kullanıcı siteyi görmek istiyordur.
            !request.direct &&
            (request.gesture || request.redirect) &&
            !sameHost(request.from, request.url) &&
            // Dokunmadan gelen yönlendirme sitenin kendi içindeyse (ornek.com → giris.ornek.com) sorulmaz.
            (request.gesture || !sameSite(request.from, request.url))
    }

    /** Uygulama bulundu: sorulsun mu, doğrudan açılsın mı? */
    fun decide(request: LinkRequest, mode: AppLinksMode, alwaysAllowed: Boolean): Decision {
        // Gizli sekmede uygulama hangi sayfaya bakıldığını öğrenir: her zaman sorulur.
        if (request.private) return Decision.ASK
        val scheme = schemeOf(request.url) ?: return Decision.IGNORE
        if (isWeb(request.url)) {
            return if (mode == AppLinksMode.ALWAYS || alwaysAllowed) Decision.OPEN else Decision.ASK
        }
        // Dokunmadan kendiliğinden uygulama açmaya çalışan sayfa (yaygın bir reklam yöntemi) her zaman sorar.
        if (!request.gesture) return Decision.ASK
        if (scheme in EVERYDAY) return Decision.OPEN
        return if (mode == AppLinksMode.ALWAYS || alwaysAllowed) Decision.OPEN else Decision.ASK
    }

    /** Aynı sitedeki gezinme tarayıcıda sürer (www., m. ve mobile. farkı sayılmaz). */
    fun sameHost(a: String?, b: String?): Boolean {
        if (a == null || b == null || !isWeb(a) || !isWeb(b)) return false
        return plainHost(a) == plainHost(b)
    }

    /** Aynı kuruluşun alt alanları: "secure.ornek.com.tr" ile "www.ornek.com.tr". */
    fun sameSite(a: String?, b: String?): Boolean {
        if (a == null || b == null || !isWeb(a) || !isWeb(b)) return false
        return siteOf(a) == siteOf(b)
    }

    private val SECOND_LEVEL = setOf("com", "org", "net", "gov", "edu", "gen", "web", "k12", "bel", "co", "ac", "or", "ne", "go")

    private fun siteOf(url: String): String {
        val host = plainHost(url)
        val parts = host.split('.')
        if (parts.all { part -> part.all(Char::isDigit) }) return host
        val keep = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    private fun plainHost(url: String): String {
        val host = LocalHosts.hostOf(url).lowercase().trimEnd('.')
        for (prefix in listOf("www.", "m.", "mobile.")) if (host.startsWith(prefix)) return host.removePrefix(prefix)
        return host
    }

    /** Mağaza uygulaması yoksa "market://details?id=…" bağlantısının web karşılığı. */
    fun marketWebUrl(url: String): String? {
        if (schemeOf(url) != "market") return null
        val rest = url.trim().substringAfter(':').trimStart('/')
        val page = rest.substringBefore('?')
        val query = rest.substringAfter('?', "")
        return when (page.trimEnd('/')) {
            "details" -> "https://play.google.com/store/apps/details?$query"
            "search" -> "https://play.google.com/store/search?$query"
            else -> null
        }?.takeIf { query.isNotEmpty() }
    }
}
