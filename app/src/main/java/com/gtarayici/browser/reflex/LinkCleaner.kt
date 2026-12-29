package com.gtarayici.browser.reflex

/**
 * Paylaşılan ya da kopyalanan bağlantıdan sizi izlemeye yarayan parametreleri çıkarır (reklam kampanyası, "kim paylaştı"
 * kimliği). Yalnız bilinen adlar silinir; sayfanın açılması için gerekenlere dokunulmaz.
 */
object LinkCleaner {
    private val PREFIXES = listOf("utm_", "mtm_", "pk_", "hsa_", "__hs", "vero_", "oly_")
    private val NAMES = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "ysclid", "twclid", "ttclid", "li_fat_id",
        "igshid", "igsh", "mc_cid", "mc_eid", "_hsenc", "_hsmi", "mkt_tok", "s_cid", "_openstat", "wickedid", "srsltid", "epik",
    )

    /** Yalnız bu sitelerde izleme için kullanılan adlar. */
    private val BY_SITE = mapOf(
        "youtube.com" to setOf("si", "pp", "feature"),
        "youtu.be" to setOf("si", "feature"),
        "open.spotify.com" to setOf("si", "sp_cid"),
        "x.com" to setOf("s", "t", "ref_src"),
        "twitter.com" to setOf("s", "t", "ref_src"),
        "tiktok.com" to setOf("_r", "_t", "is_from_webapp", "sender_device"),
    )

    fun clean(url: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return url
        val fragment = url.indexOf('#').let { if (it < 0) "" else url.substring(it) }
        val base = url.removeSuffix(fragment)
        val at = base.indexOf('?')
        if (at < 0) return url
        val host = base.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').lowercase()
        val local = BY_SITE.filterKeys { host == it || host.endsWith(".$it") }.values.flatten().toSet()
        val all = base.substring(at + 1).split('&')
        val kept = all.filterNot { part ->
            val name = part.substringBefore('=').lowercase()
            name in NAMES || name in local || PREFIXES.any { name.startsWith(it) }
        }
        if (kept.size == all.size) return url
        return base.substring(0, at) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + fragment
    }
}
