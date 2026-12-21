package com.gtarayici.browser.feed

/**
 * Ana sayfadaki haber akışının konuları. [FOR_YOU] ayrı bir kaynak listesi değildir: öne çıkan kaynakların ve
 * kullanıcının sık açtığı kaynakların karışımıdır.
 */
enum class FeedTopic { FOR_YOU, GUNDEM, DUNYA, EKONOMI, TEKNOLOJI, BILIM, SPOR }

/**
 * Bir RSS/Atom kaynağı. [core] kaynaklar "Senin için" sekmesinde her zaman okunur; diğerleri konusu açıldığında
 * ya da kullanıcı o kaynaktan haber açtıkça okunur (gereksiz veri harcanmasın diye).
 * [optIn] kaynaklar (Google Haberler) kullanıcı açmadıkça hiç istenmez.
 */
data class FeedSource(
    val id: String,
    val name: String,
    val url: String,
    val topics: Set<FeedTopic>,
    val core: Boolean = false,
    val optIn: Boolean = false,
)

/**
 * Varsayılan kaynaklar. Hepsi 16 Aralık 2026'da GitHub Actions üzerinden denendi: yanıt veriyor, RSS 2.0 ya da
 * Atom döndürüyor. Kullanıcı istemediği kaynağı ayarlardan ya da habere uzun basarak gizleyebilir.
 */
object FeedCatalog {
    val ALL: List<FeedSource> = listOf(
        // Gündem
        FeedSource("trt-gundem", "TRT Haber", "https://www.trthaber.com/gundem_articles.rss", setOf(FeedTopic.GUNDEM), core = true),
        FeedSource("ntv-gundem", "NTV", "https://www.ntv.com.tr/gundem.rss", setOf(FeedTopic.GUNDEM), core = true),
        FeedSource("bbc-turkce", "BBC Türkçe", "https://feeds.bbci.co.uk/turkce/rss.xml", setOf(FeedTopic.GUNDEM, FeedTopic.DUNYA), core = true),
        FeedSource("habernexus", "Habernexus", "https://habernexus.com/rss.xml", setOf(FeedTopic.GUNDEM), core = true),
        FeedSource("aa-guncel", "Anadolu Ajansı", "https://www.aa.com.tr/tr/rss/default?cat=guncel", setOf(FeedTopic.GUNDEM)),
        FeedSource("haberturk", "Habertürk", "https://www.haberturk.com/rss", setOf(FeedTopic.GUNDEM)),
        FeedSource("hurriyet", "Hürriyet", "https://www.hurriyet.com.tr/rss/anasayfa", setOf(FeedTopic.GUNDEM)),
        FeedSource("sozcu", "Sözcü", "https://www.sozcu.com.tr/feeds-rss-category-sozcu", setOf(FeedTopic.GUNDEM)),
        FeedSource("cumhuriyet", "Cumhuriyet", "https://www.cumhuriyet.com.tr/rss/son_dakika.xml", setOf(FeedTopic.GUNDEM)),
        // Dünya
        FeedSource("ntv-dunya", "NTV", "https://www.ntv.com.tr/dunya.rss", setOf(FeedTopic.DUNYA), core = true),
        FeedSource("trt-dunya", "TRT Haber", "https://www.trthaber.com/dunya_articles.rss", setOf(FeedTopic.DUNYA)),
        FeedSource("aa-dunya", "Anadolu Ajansı", "https://www.aa.com.tr/tr/rss/default?cat=dunya", setOf(FeedTopic.DUNYA)),
        // Ekonomi
        FeedSource("trt-ekonomi", "TRT Haber", "https://www.trthaber.com/ekonomi_articles.rss", setOf(FeedTopic.EKONOMI), core = true),
        FeedSource("ntv-ekonomi", "NTV", "https://www.ntv.com.tr/ekonomi.rss", setOf(FeedTopic.EKONOMI)),
        FeedSource("aa-ekonomi", "Anadolu Ajansı", "https://www.aa.com.tr/tr/rss/default?cat=ekonomi", setOf(FeedTopic.EKONOMI)),
        // Teknoloji
        FeedSource("webtekno", "Webtekno", "https://www.webtekno.com/rss.xml", setOf(FeedTopic.TEKNOLOJI), core = true),
        FeedSource("shiftdelete", "ShiftDelete.Net", "https://shiftdelete.net/feed", setOf(FeedTopic.TEKNOLOJI)),
        FeedSource("donanimhaber", "DonanımHaber", "https://www.donanimhaber.com/rss/tum/", setOf(FeedTopic.TEKNOLOJI)),
        FeedSource("ntv-teknoloji", "NTV", "https://www.ntv.com.tr/teknoloji.rss", setOf(FeedTopic.TEKNOLOJI)),
        // Bilim
        FeedSource("evrimagaci", "Evrim Ağacı", "https://evrimagaci.org/rss.xml", setOf(FeedTopic.BILIM), core = true),
        FeedSource("trt-bilim", "TRT Haber", "https://www.trthaber.com/bilim_teknoloji_articles.rss", setOf(FeedTopic.BILIM, FeedTopic.TEKNOLOJI)),
        FeedSource("aa-bilim", "Anadolu Ajansı", "https://www.aa.com.tr/tr/rss/default?cat=bilim-teknoloji", setOf(FeedTopic.BILIM)),
        // Spor
        FeedSource("trt-spor", "TRT Haber", "https://www.trthaber.com/spor_articles.rss", setOf(FeedTopic.SPOR), core = true),
        FeedSource("aa-spor", "Anadolu Ajansı", "https://www.aa.com.tr/tr/rss/default?cat=spor", setOf(FeedTopic.SPOR)),
        // Google Haberler: kullanıcı açarsa. İstekler Google'a gider.
        FeedSource("google-gundem", "Google Haberler", "https://news.google.com/rss?hl=tr&gl=TR&ceid=TR:tr", setOf(FeedTopic.GUNDEM), core = true, optIn = true),
        FeedSource(
            "google-teknoloji",
            "Google Haberler",
            "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=tr&gl=TR&ceid=TR:tr",
            setOf(FeedTopic.TEKNOLOJI),
            optIn = true,
        ),
    )

    val GOOGLE_IDS: Set<String> = ALL.filter { it.optIn }.map { it.id }.toSet()

    fun byId(id: String): FeedSource? = ALL.firstOrNull { it.id == id }

    /**
     * Bir konu için okunacak kaynaklar. "Senin için": öne çıkanlar ile kullanıcının haber açtığı kaynaklar.
     * Gizlenen kaynaklar ve açılmamış Google kaynakları hiç okunmaz.
     */
    fun sourcesFor(
        topic: FeedTopic,
        hidden: Set<String>,
        google: Boolean,
        clicked: Set<String>,
        /** "Senin için" akışının sonuna gelindi: tüm kaynaklar okunur. */
        wide: Boolean = false,
    ): List<FeedSource> =
        ALL.filter { source ->
            source.id !in hidden &&
                (!source.optIn || google) &&
                when (topic) {
                    FeedTopic.FOR_YOU -> wide || source.core || source.id in clicked
                    else -> topic in source.topics
                }
        }
}
