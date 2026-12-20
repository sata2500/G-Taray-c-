package com.gtarayici.browser.reading

import java.text.Normalizer
import java.util.Locale

/** Kitap metnini metin okuma motoruna hazırlar ve dilini tahmin eder. */
object TextCleaner {
    /** Görünmez karakterler: yumuşak tire, sıfır genişlikli boşluk/birleştirici, yön işaretleri, BOM. */
    private val INVISIBLE = Regex("[\\u00AD\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]")
    private val WHITESPACE = Regex("\\s+")
    /** Tamamı büyük harf, en az 5 harfli (kısaltmalar korunur) sözcükler (başlıklar): motor bunları kısaltma sanıp harf harf okuyor. */
    private val SHOUTING = Regex("(?<!\\p{L})\\p{Lu}{5,}(?!\\p{L})")

    fun forSpeech(text: String, locale: Locale): String {
        // NFKC: ayrık yazılmış harfler (s + birleşen çengel) tek harfe, bitişik harfler (ﬁ) ayrı harflere döner.
        var clean = Normalizer.normalize(text, Normalizer.Form.NFKC)
        clean = INVISIBLE.replace(clean, "")
        clean = WHITESPACE.replace(clean, " ").trim()
        clean = SHOUTING.replace(clean) { match ->
            match.value.lowercase(locale).replaceFirstChar { it.titlecase(locale) }
        }
        return clean
    }

    /**
     * Metnin dilini kabaca tahmin eder; şimdilik yalnızca Türkçe (kendine özgü ğ, ı, ş, İ harfleriyle) tanınır.
     * Emin olunamazsa null döner ve kitabın kendi dil etiketi kullanılır.
     */
    fun detectLanguage(texts: Sequence<String>): String? {
        var letters = 0
        var turkish = 0
        for (text in texts) {
            for (c in text) {
                if (!c.isLetter()) continue
                letters++
                if (c in "ğĞıİşŞ") turkish++
            }
            if (letters > 40_000) break
        }
        if (letters < 200) return null
        // Türkçe metinlerde bu harfler harflerin ~%4-6'sıdır; başka dillerde neredeyse hiç görülmez.
        return if (turkish * 100 >= letters) "tr-TR" else null
    }
}
