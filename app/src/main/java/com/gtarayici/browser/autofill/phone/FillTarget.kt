package com.gtarayici.browser.autofill.phone

import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.SavedLogin

/**
 * Bilginin nereye yazılacağı. [site] yalnızca bilinen ve mağazadan kurulmuş bir tarayıcı söylüyorsa doğru sayılır ([trusted]);
 * başka her uygulama, içinde istediği sitenin adını gösterebilir.
 */
data class FillTarget(
    val packageName: String,
    val appName: String,
    val signer: String,
    val site: String,
    val scheme: String,
    val trusted: Boolean,
    /** Mağazadan kurulmuş ya da telefonla gelmiş. */
    val fromStore: Boolean = false,
    /** Uygulamanın kendisine ait olduğunu Android'in doğruladığı siteler (bkz. AppLinks.verifiedSites). */
    val sites: Set<String> = emptySet(),
) {
    /** Seçilen kayıt bu uygulamaya bağlanabilir mi: içinde web sayfası gösteren uygulama tek siteye ait değildir. */
    val linkable: Boolean get() = site.isEmpty() && signer.isNotEmpty() && packageName !in TargetRules.BROWSERS

    /** Yeni kaydın yazılacağı köken. */
    val origin: String get() = if (trusted && site.isNotEmpty()) "${scheme.ifEmpty { "https" }}://$site" else "android://$packageName"
}

object TargetRules {
    /** Site adını doğru söylediğine güvenilen tarayıcılar. */
    val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.brave.browser", "com.microsoft.emmx", "org.mozilla.firefox", "org.mozilla.firefox_beta",
        "org.mozilla.focus", "com.sec.android.app.sbrowser", "com.opera.browser", "com.opera.mini.native", "com.vivaldi.browser", "com.yandex.browser",
        "com.duckduckgo.mobile.android", "net.quetta.browser",
    )

    /**
     * Kendiliğinden önerilecek kayıtlar: tarayıcıda aynı site; uygulamada kullanıcının bağladıkları, bu uygulamanın adına
     * kaydedilenler ve uygulamanın doğrulanmış sitesindekiler.
     */
    fun matches(target: FillTarget, logins: List<SavedLogin>, linked: Set<String>): List<SavedLogin> = logins
        .filter { if (target.trusted && target.site.isNotEmpty()) sameSite(target, it) else it.guid in linked || ownedBy(target, it) }
        .sortedWith(compareByDescending<SavedLogin> { it.guid in linked }.thenByDescending { it.timeLastUsed })

    /** İçinde web sayfası açan uygulamada geçerli değildir: orada hangi sitenin göründüğüne uygulama karar verir. */
    private fun ownedBy(target: FillTarget, login: SavedLogin): Boolean = target.linkable && if (LoginMatching.isApp(login.origin)) {
        target.fromStore && LoginMatching.packageOf(login.origin) == target.packageName
    } else {
        target.sites.any { sameSite(target.copy(site = it, scheme = "https"), login) }
    }

    fun sameSite(target: FillTarget, login: SavedLogin): Boolean {
        // Şifresiz sayfaya, şifreli sitede kaydedilmiş parola önerilmez.
        if (target.scheme == "http" && login.origin.startsWith("https")) return false
        if (!login.origin.startsWith("http")) return false
        val page = bare(target.site)
        val saved = bare(LoginMatching.hostOf(login.origin))
        return saved.isNotEmpty() && '.' in saved && (page == saved || page.endsWith(".$saved"))
    }

    private fun bare(host: String) = host.lowercase().removeSuffix(".").removePrefix("www.").removePrefix("m.")

    private val COMMON = setOf("com", "net", "org", "android", "app", "apps", "mobile", "mobil", "client", "www", "tr", "gov", "edu", "bank", "prod", "release")

    /** Seçim listesinin sırası: söylenen siteye ya da uygulamanın adına benzeyenler üstte. Yalnızca sıradır, doldurma izni değildir. */
    fun ranked(target: FillTarget, logins: List<SavedLogin>): List<SavedLogin> {
        val words = (target.packageName.split('.', '_') + target.appName.lowercase(java.util.Locale.ROOT).split(' ')).filter { it.length > 2 && it !in COMMON }.toSet()
        return logins.sortedWith(
            compareByDescending<SavedLogin> { target.site.isNotEmpty() && sameSite(target.copy(scheme = "https"), it) }
                .thenByDescending { login -> login.host.split('.').any { part -> part !in COMMON && words.any { it == part || (part.length > 4 && part in it) } } }
                .thenByDescending { it.timeLastUsed },
        )
    }
}
