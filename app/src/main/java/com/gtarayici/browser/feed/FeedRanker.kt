package com.gtarayici.browser.feed

import kotlin.math.exp
import kotlin.math.ln

/**
 * Haberleri sıralar. Puan tazeliğe dayanır (yarı ömür [HALF_LIFE_HOURS] saat); "Senin için" sekmesinde
 * kullanıcının sık açtığı kaynaklar öne çıkar. Hiçbir veri telefondan çıkmaz: tıklama sayıları yalnızca yerelde tutulur.
 * Aynı kaynaktan arka arkaya en çok iki haber gelir ve bir kaynağın payı sınırlıdır, akış tek bir siteye dönmez.
 */
object FeedRanker {
    const val HALF_LIFE_HOURS = 6.0
    const val LIMIT = 30

    fun rank(
        items: List<FeedItem>,
        clicks: Map<String, Int>,
        personal: Boolean,
        now: Long = System.currentTimeMillis(),
        limit: Int = LIMIT,
    ): List<FeedItem> {
        val unique = dedupe(items)
        val maxClicks = clicks.values.maxOrNull() ?: 0
        val scored = unique
            .map { it to score(it, clicks, maxClicks, personal, now) }
            .sortedByDescending { it.second }
            .map { it.first }
        val perSource = if (personal) 6 else 10
        return diversify(scored, perSource, limit)
    }

    internal fun score(item: FeedItem, clicks: Map<String, Int>, maxClicks: Int, personal: Boolean, now: Long): Double {
        val ageHours = ((now - item.published).coerceAtLeast(0)) / 3_600_000.0
        val fresh = exp(-ln(2.0) * ageHours / HALF_LIFE_HOURS)
        val affinity = if (personal && maxClicks > 0) (clicks[item.sourceId] ?: 0).toDouble() / (maxClicks + 3) else 0.0
        val picture = if (item.image != null) 1.05 else 1.0
        return fresh * (1 + 1.5 * affinity) * picture
    }

    /** Aynı bağlantı ya da aynı başlık (farklı kaynaklardan da olsa) bir kez gösterilir; ilk gelen kalır. */
    internal fun dedupe(items: List<FeedItem>): List<FeedItem> {
        val links = HashSet<String>()
        val titles = HashSet<String>()
        return items.sortedByDescending { it.published }.filter { item ->
            val link = item.link.substringBefore('#').substringBefore("?utm_").trimEnd('/')
            val title = item.title.lowercase().filter { it.isLetterOrDigit() }
            links.add(link) and (title.isEmpty() || titles.add(title))
        }
    }

    /** Sırayı korur; aynı kaynaktan üçüncü ardışık haberi ve kaynak başına [perSource] üstünü sona doğru iter. */
    internal fun diversify(sorted: List<FeedItem>, perSource: Int, limit: Int): List<FeedItem> {
        val pending = sorted.toMutableList()
        val result = mutableListOf<FeedItem>()
        val counts = HashMap<String, Int>()
        while (pending.isNotEmpty() && result.size < limit) {
            val lastTwoSame = result.size >= 2 && result[result.size - 1].sourceId == result[result.size - 2].sourceId
            val blocked = if (lastTwoSame) result.last().sourceId else null
            // Önce kurala uyan ilk haber; yoksa yalnızca kaynak payına uyan; o da yoksa sıradaki (tek kaynak kaldıysa
            // akış boş kalmasın).
            val index = pending.indexOfFirst { it.sourceId != blocked && (counts[it.sourceId] ?: 0) < perSource }
                .takeIf { it >= 0 }
                ?: pending.indexOfFirst { (counts[it.sourceId] ?: 0) < perSource }.takeIf { it >= 0 }
                ?: 0
            val next = pending.removeAt(index)
            counts[next.sourceId] = (counts[next.sourceId] ?: 0) + 1
            result += next
        }
        return result
    }
}
