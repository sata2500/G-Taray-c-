package com.gtarayici.browser.viewer

/**
 * Türkçe kelimelere görünmez heceleme işareti (U+00AD) ekler. Android'in heceleme sözlüklerinde Türkçe yoktur; işaretler
 * olmayınca iki yana yaslı metinde uzun kelimeler bölünmüyor ve sözcük araları açılıyordu.
 *
 * Kural düzenlidir: her hecede tek ünlü vardır ve ünlüden hemen önceki ünsüz o heceye aittir ("o-ku-ma", "Türk-çe",
 * "sa-at"). Yalnızca ekranda gösterilen metin için kullanılır; seslendirilen ve saklanan metin değişmez.
 */
object TurkishHyphenation {
    private const val SOFT_HYPHEN = '\u00AD'
    private const val VOWELS = "aeıioöuüâîûAEIİOÖUÜÂÎÛ"

    /** Satır sonunda tek harf kalmasın, sonraki satıra da en az üç harf geçsin. */
    private const val MIN_BEFORE = 2
    private const val MIN_AFTER = 3
    private const val MIN_WORD = 6

    fun appliesTo(language: String?, sample: String): Boolean =
        if (language.isNullOrBlank()) sample.any { it in "ğışĞİŞ" } else language.startsWith("tr", ignoreCase = true)

    fun soften(text: String): String {
        if (text.length < MIN_WORD || SOFT_HYPHEN in text) return text
        val out = StringBuilder(text.length + text.length / 4)
        var i = 0
        while (i < text.length) {
            val start = i
            while (i < text.length && text[i].isLetter()) i++
            if (i > start) word(text, start, i, out) else out.append(text[i++])
        }
        return out.toString()
    }

    private fun word(text: String, start: Int, end: Int, out: StringBuilder) {
        if (end - start < MIN_WORD) {
            out.append(text, start, end)
            return
        }
        var vowelBefore = false
        for (i in start until end) {
            // Hece, ünlüden önceki ünsüzle başlar; iki ünlü yan yanaysa aralarında biter.
            val startsSyllable = if (isVowel(text[i])) i > start && isVowel(text[i - 1]) else i + 1 < end && isVowel(text[i + 1])
            if (startsSyllable && vowelBefore && i - start >= MIN_BEFORE && end - i >= MIN_AFTER) out.append(SOFT_HYPHEN)
            if (isVowel(text[i])) vowelBefore = true
            out.append(text[i])
        }
    }

    private fun isVowel(c: Char) = c in VOWELS
}
