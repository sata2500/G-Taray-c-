package com.gtarayici.browser.feed

/**
 * Haber sayfasının başındaki paylaşım görselini bulur (og:image, twitter:image, image_src). RSS'inde görsel olmayan
 * kaynaklar (ör. yalnızca başlık ve özet verenler) için kullanılır. Android'e bağlı değildir; birim testinde çalışır.
 */
internal object OgImage {
    private val META = Regex("""(?is)<meta\b[^>]*>""")
    private val LINK = Regex("""(?is)<link\b[^>]*>""")
    private val ATTR = Regex("""(?is)\b([a-z:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")

    /** Öncelik sırası: en çok kullanılan ve en büyük görseli verenler önce. */
    private val KEYS = listOf("og:image:secure_url", "og:image:url", "og:image", "twitter:image", "twitter:image:src")

    /** Belgenin <head> bölümünün bittiği yer; okuma burada kesilebilir. */
    fun headEnd(text: CharSequence): Int {
        val index = text.indexOf("</head", ignoreCase = true)
        return if (index >= 0) index else text.indexOf("<body", ignoreCase = true)
    }

    fun find(html: String, pageUrl: String): String? {
        val head = headEnd(html).let { if (it > 0) html.substring(0, it) else html }
        val found = HashMap<String, String>()
        for (tag in META.findAll(head)) {
            val attrs = attributes(tag.value)
            val key = (attrs["property"] ?: attrs["name"] ?: attrs["itemprop"])?.lowercase()?.trim() ?: continue
            val content = attrs["content"]?.trim().orEmpty()
            if (content.isEmpty()) continue
            val normalized = if (key == "image") "twitter:image:src" else key
            if (normalized in KEYS) found.putIfAbsent(normalized, content)
        }
        val candidate = KEYS.firstNotNullOfOrNull { found[it] }
            ?: LINK.findAll(head).map { attributes(it.value) }
                .firstOrNull { it["rel"]?.lowercase()?.split(' ')?.contains("image_src") == true }?.get("href")
            ?: return null
        val url = FeedParser.absoluteUrl(Html.decodeEntities(candidate), pageUrl) ?: return null
        // Sitelerin "görsel yoksa" diye koyduğu logo ve boş görseller.
        val lower = url.lowercase()
        if (PLACEHOLDER_HINTS.any { lower.contains(it) }) return null
        return url
    }

    private fun attributes(tag: String): Map<String, String> =
        ATTR.findAll(tag).associate { m ->
            m.groupValues[1].lowercase() to (m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] })
        }

    private val PLACEHOLDER_HINTS = listOf("default-share", "default_share", "no-image", "noimage", "placeholder", "/logo.", "_logo.", "-logo.")
}
