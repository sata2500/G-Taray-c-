package com.gtarayici.browser.engine

/** Bir sayfanın dikey hareketlerle ilişkisi (bkz. helper/gestures.js). */
data class PageGesture(
    /** Ekranı kaplayan kısa video akışı (Shorts, Reels, TikTok). */
    val feed: Boolean = false,
    /** Aşağı çekerek yenileme bu sayfada olabilir mi. */
    val pull: Boolean = true,
    /** Sitenin ekranın altında sabit duran düğme çubuğunun yüksekliği (dp); yoksa 0. */
    val bottom: Int = 0,
    /** Sayfanın kendi işaretlerinden çıkan türü (article, recipe, product, video, files, discussion); yoksa boş. */
    val kind: String = "",
)

/**
 * Sayfaların son bildirimleri (en yenisi sonda). Kısa video akışında adres her videoda değişir ve yeni bildirim bir an
 * sonra gelir; o arada aynı sitenin son bildirimi geçerlidir. Bildirimi olmayan site olağan sayfadır.
 */
data class PageGestures(private val pages: List<Pair<String, PageGesture>> = emptyList()) {
    fun with(page: String, gesture: PageGesture) =
        PageGestures((pages.filter { it.first != page } + (page to gesture)).takeLast(MAX))

    fun of(url: String?): PageGesture {
        if (url == null) return PageGesture()
        return (pages.lastOrNull { it.first == url } ?: pages.lastOrNull { origin(it.first) == origin(url) })?.second ?: PageGesture()
    }

    /** Sayfanın türü; yalnızca bu adresin kendi bildirimi geçerlidir. */
    fun kindOf(url: String?): String = pages.lastOrNull { it.first.substringBefore('#') == url?.substringBefore('#') }?.second?.kind.orEmpty()

    private fun origin(url: String) = url.substringBefore('?').split('/').take(3).joinToString("/")

    private companion object {
        const val MAX = 24
    }
}
