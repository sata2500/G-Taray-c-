package com.gtarayici.browser.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class TextCleanerTest {
    private val tr = Locale.forLanguageTag("tr-TR")

    @Test fun removesInvisibleCharacters() {
        assertEquals("kitaplık", TextCleaner.forSpeech("ki\u00ADtap\u200Blık", tr))
    }

    @Test fun composesDecomposedLetters() {
        // "s" + birleşen çengel → "ş"
        assertEquals("şeker", TextCleaner.forSpeech("s\u0327eker", tr))
    }

    @Test fun lowercasesShoutedWords() {
        assertEquals("Birinci Bölüm", TextCleaner.forSpeech("BİRİNCİ BÖLÜM", tr))
        // Kısa kısaltmalar olduğu gibi kalır.
        assertEquals("TBMM kararı", TextCleaner.forSpeech("TBMM kararı", tr))
    }

    @Test fun detectsTurkish() {
        val text = "Bir varmış bir yokmuş, evvel zaman içinde kalbur saman içinde, develer tellal iken pireler berber iken. ".repeat(10)
        assertEquals("tr-TR", TextCleaner.detectLanguage(sequenceOf(text)))
        val english = "Once upon a time there was a little girl who lived in a village near the forest. ".repeat(10)
        assertNull(TextCleaner.detectLanguage(sequenceOf(english)))
    }
}
