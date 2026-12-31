package com.gtarayici.browser.reading

import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Yazının öne çıkan cümleleri. Cümleler yazıdan aynen alınır, hiçbir şey yeniden yazılmaz; bu yüzden yanlış bilgi üretemez.
 * Telefonda çalışacak küçük dil modelleri ölçüldü: metinde olmayan sayı ve sözcük ekliyorlardı.
 */
object Highlights {
    /** Bu kadar cümlesi olmayan yazı zaten kısadır. */
    private const val MIN_SENTENCES = 8
    private const val MIN_WORDS = 6
    private const val MAX_WORDS = 45
    private const val TITLE_WEIGHT = 0.35
    private const val LEAD_WEIGHT = 0.25
    private const val PARAGRAPH_WEIGHT = 0.1
    /** Önceki cümleye bağlı başlayanlar tek başına anlaşılmaz. */
    private const val DEPENDENT_FACTOR = 0.6
    private const val REPEAT_FACTOR = 0.7

    /** Köklerinin bu kadarı ortaksa aynı cümle sayılır. */
    private const val SAME = 0.7

    /** Türkçe eklerle uzar; ilk beş harf kökü yeterince ayırır. */
    private const val STEM = 5

    private val WORD = Regex("[\\p{L}\\p{N}]+")
    private val BOUNDARY = Regex("(?<=[.!?…])[\"”’»)\\]]*\\s+(?=[\"“‘«(]?[\\p{Lu}\\p{N}])")
    private val LAST_TOKEN = Regex("([\\p{L}\\p{N}]+)\\.$")

    private val ABBREVIATIONS = setOf(
        "dr", "prof", "doç", "av", "sn", "vb", "vs", "bkz", "örn", "yy", "cad", "sok", "mah", "no", "tel", "st", "mr", "mrs", "ms", "jr", "etc", "inc", "ltd", "şti", "op", "yrd", "sf",
    )
    private val DEPENDENT = setOf(
        "bu", "bunu", "bunun", "buna", "bunlar", "o", "onu", "onun", "onlar", "şu", "ancak", "ama", "fakat", "ayrıca", "çünkü", "böylece", "öte", "yani", "üstelik", "oysa",
        "this", "that", "these", "those", "it", "he", "she", "they", "but", "however", "also", "and", "so",
    )
    private val STOP = DEPENDENT + setOf(
        "ve", "ile", "için", "bir", "daha", "çok", "gibi", "kadar", "olan", "olarak", "olduğu", "oldu", "olacak", "ise", "değil", "her", "ya", "da", "de", "ne", "en", "sonra", "önce", "göre", "var", "yok",
        "the", "of", "to", "in", "is", "are", "was", "were", "for", "on", "with", "as", "at", "by", "from", "be", "has", "have", "had", "an", "or", "not", "his", "her", "their", "its", "which", "who", "will", "would", "been", "than", "more",
    )

    private class Sentence(val text: String, val words: List<String>, val stems: Set<String>, val order: Int, val firstInParagraph: Boolean, val lead: Boolean)

    /** Yazıdaki sırasıyla en önemli cümleler; yazı kısaysa boş liste. */
    fun of(article: Article): List<String> {
        val locale = if (article.lang.startsWith("tr", true) || TextCleaner.detectLanguage(article.blocks.asSequence().map { it.text }) != null) Locale.forLanguageTag("tr") else Locale.ROOT
        val paragraphs = article.blocks.filter { it.kind == ArticleBlock.Kind.PARAGRAPH }
        val sentences = ArrayList<Sentence>()
        paragraphs.forEachIndexed { p, block ->
            split(block.text).forEachIndexed { i, text ->
                val words = words(text, locale)
                sentences += Sentence(text, words, stems(words), sentences.size, i == 0, p == 0)
            }
        }
        if (sentences.size < MIN_SENTENCES) return emptyList()

        // Kök kaç cümlede geçiyorsa yazının konusuna o kadar yakındır.
        val spread = HashMap<String, Int>()
        for (s in sentences) for (stem in s.stems) spread.merge(stem, 1, Int::plus)
        val title = stems(words(article.title, locale))
        val candidates = sentences.filter { it.words.size in MIN_WORDS..MAX_WORDS && !it.text.endsWith('?') && it.stems.isNotEmpty() }
        val score = candidates.associateWith { s ->
            var value = s.stems.sumOf { ln(spread.getValue(it).toDouble()) } / sqrt(s.stems.size.toDouble())
            val shared = if (title.isEmpty()) 0.0 else s.stems.count(title::contains).toDouble() / title.size
            value *= 1 + TITLE_WEIGHT * shared + (if (s.lead) LEAD_WEIGHT else 0.0) + (if (s.firstInParagraph) PARAGRAPH_WEIGHT else 0.0)
            if (s.words.first() in DEPENDENT) value *= DEPENDENT_FACTOR
            value
        }
        val wanted = (sentences.size / 6).coerceIn(3, 7)
        val chosen = ArrayList<Sentence>()
        while (chosen.size < wanted) {
            // Aynı şeyi söyleyen ikinci cümle yerine yeni bir şey söyleyen gelsin.
            val next = candidates.filter { s -> chosen.none { it === s || overlap(it, s) >= SAME } }.maxByOrNull { s ->
                score.getValue(s) * (1 - REPEAT_FACTOR * (chosen.maxOfOrNull { overlap(it, s) } ?: 0.0))
            } ?: break
            chosen += next
        }
        return chosen.sortedBy { it.order }.map { it.text }
    }

    private fun overlap(a: Sentence, b: Sentence): Double = a.stems.count(b.stems::contains).toDouble() / minOf(a.stems.size, b.stems.size)

    private fun words(text: String, locale: Locale) = WORD.findAll(text).map { it.value.lowercase(locale) }.toList()

    private fun stems(words: List<String>): Set<String> = words.filter { it.length > 2 && it !in STOP }.mapTo(LinkedHashSet()) { it.take(STEM) }

    /** Kısaltma ("Dr.") ve sıra sayısından ("19. Yüzyıl") sonra bölünmez. */
    internal fun split(text: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        for (match in BOUNDARY.findAll(text)) {
            val piece = text.substring(start, match.range.first)
            val last = LAST_TOKEN.find(piece)?.groupValues?.get(1)
            if (last != null && (last.length == 1 || last.lowercase(Locale.ROOT) in ABBREVIATIONS || (last.length <= 2 && last.all(Char::isDigit)))) continue
            out += text.substring(start, match.range.last + 1).trim()
            start = match.range.last + 1
        }
        text.substring(start).trim().takeIf { it.isNotEmpty() }?.let(out::add)
        return out
    }
}
