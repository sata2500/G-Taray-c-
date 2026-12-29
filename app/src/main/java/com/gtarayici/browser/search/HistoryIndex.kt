package com.gtarayici.browser.search

import com.gtarayici.browser.data.Bookmark
import com.gtarayici.browser.data.HistoryEntry
import kotlin.math.ln

/**
 * Adres çubuğu önerileri için bellekte hazır tutulan geçmiş ve yer imi dizini. Başlıklar ve adresler bir kez katlanır
 * (bkz. [TextMatch]); her harfte veritabanı okunmaz ve binlerce kayıt yeniden katlanmaz.
 *
 * Sıralama: eşleşmenin yeri (site adının başı en değerli), ziyaret sıklığı ve tazelik birlikte tartılır; bir yıl önce çok
 * gidilen sayfa, bu hafta gidilenin önüne geçmez. Birkaç sözcük yazılınca her sözcük başlıkta ya da adreste aranır.
 */
class HistoryIndex private constructor(private val rows: List<Row>, private val sites: List<Site>) {
    data class Hit(val url: String, val title: String, val bookmark: Boolean)

    private class Row(val url: String, val title: String, val bookmark: Boolean, val weight: Double, val host: String, val foldedTitle: String, val foldedUrl: String)

    private class Site(val host: String, val origin: String, val weight: Double)

    fun search(query: String, limit: Int = 8): List<Hit> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map(TextMatch::variants)
        if (words.isEmpty()) return emptyList()
        return rows.asSequence()
            .mapNotNull { row -> place(row, words)?.let { it * row.weight to row } }
            .sortedByDescending { it.first }
            .distinctBy { it.second.url }
            .take(limit)
            .map { (_, row) -> Hit(row.url, row.title, row.bookmark) }
            .toList()
    }

    /** Yazılanla başlayan, en çok gidilen site; yoksa null. Yalnızca site adı tamamlanır, sayfa yolu tamamlanmaz. */
    fun complete(typed: String): Completion? {
        val text = typed.lowercase(java.util.Locale.ROOT)
        if (text.length < 2 || text.any { it.isWhitespace() || it == '/' || it == ':' }) return null
        val site = sites.firstOrNull { it.host.startsWith(text) && it.host.length > text.length } ?: return null
        return Completion(site.host.substring(text.length), site.origin)
    }

    data class Completion(val suffix: String, val url: String)

    private fun place(row: Row, words: List<List<String>>): Double? {
        var best = 0.0
        for (variants in words) {
            val score = variants.maxOf { word ->
                when {
                    row.host.startsWith(word) -> 4.0
                    startsWord(row.foldedTitle, word) -> 2.5
                    row.host.contains(word) -> 2.0
                    row.foldedTitle.contains(word) || row.foldedUrl.contains(word) -> 1.0
                    else -> 0.0
                }
            }
            if (score == 0.0) return null
            best = maxOf(best, score)
        }
        return best
    }

    private fun startsWord(text: String, word: String): Boolean {
        var at = text.indexOf(word)
        while (at >= 0) {
            if (at == 0 || !text[at - 1].isLetterOrDigit()) return true
            at = text.indexOf(word, at + 1)
        }
        return false
    }

    companion object {
        val EMPTY = HistoryIndex(emptyList(), emptyList())
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val BOOKMARK_VISITS = 3

        fun build(history: List<HistoryEntry>, bookmarks: List<Bookmark>, now: Long): HistoryIndex {
            val visits = history.associateBy { it.url }
            val rows = bookmarks.map { mark ->
                val seen = visits[mark.url]
                row(mark.url, mark.title, true, (seen?.visitCount ?: 0) + BOOKMARK_VISITS, seen?.lastVisited ?: mark.createdAt, now)
            } + history.map { row(it.url, it.title, false, it.visitCount, it.lastVisited, now) }
            // Arama motorunun sonuç sayfaları da o siteye gidilmiş demektir; bir kez uğranan site tamamlanmaz.
            val sites = rows.filter { it.host.isNotEmpty() && it.url.startsWith("http") }.groupBy { it.host }
                .filter { (_, list) -> list.size > 1 || list.first().bookmark || (visits[list.first().url]?.visitCount ?: 0) > 1 }
                .map { (host, list) -> Site(host, origin(list.maxBy { it.weight }.url), list.sumOf { it.weight }) }
                .sortedByDescending { it.weight }
            return HistoryIndex(rows, sites)
        }

        private fun row(url: String, title: String, bookmark: Boolean, visits: Int, last: Long, now: Long): Row {
            val shown = UrlInput.displayUrl(url)
            return Row(url, title, bookmark, weight(visits, last, now), host(shown), TextMatch.fold(title), TextMatch.fold(shown))
        }

        internal fun weight(visits: Int, last: Long, now: Long): Double {
            val freshness = when ((now - last) / DAY) {
                in Long.MIN_VALUE..1 -> 1.0
                in 2..7 -> 0.8
                in 8..30 -> 0.6
                in 31..90 -> 0.4
                else -> 0.2
            }
            return freshness * (1 + ln(1.0 + visits.coerceAtLeast(0)))
        }

        private fun host(shown: String) = shown.substringBefore('/').substringBefore('?').lowercase(java.util.Locale.ROOT)

        private fun origin(url: String): String = url.substringBefore("://") + "://" + url.substringAfter("://").substringBefore('/').substringBefore('?') + "/"
    }
}
