package com.gtarayici.browser.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurkishHyphenationTest {
    private fun shown(text: String) = TurkishHyphenation.soften(text).replace('\u00AD', '-')

    @Test
    fun splitsAtSyllables() {
        assertEquals("de-ne-mesi", shown("denemesi"))
        assertEquals("Türk-çe-leş-tir-mek", shown("Türkçeleştirmek"))
        assertEquals("sa-at-lerce", shown("saatlerce"))
        assertEquals("İs-tan-bul", shown("İstanbul"))
        assertEquals("kork-mak-tan", shown("korkmaktan"))
    }

    @Test
    fun keepsShortWordsAndSmallRests() {
        assertEquals("okuma kitap ve", shown("okuma kitap ve"))
        assertEquals("oku-malı", shown("okumalı"))
    }

    @Test
    fun textIsUnchangedWithoutMarks() {
        val text = "Uzun cümlelerde, \"tırnak\" ve 1923'te gibi sayılar bozulmaz.\nYeni satır."
        assertEquals(text, TurkishHyphenation.soften(text).replace("\u00AD", ""))
    }

    @Test
    fun onlyTurkishText() {
        assertTrue(TurkishHyphenation.appliesTo("tr-TR", ""))
        assertTrue(TurkishHyphenation.appliesTo(null, "Işık"))
        assertFalse(TurkishHyphenation.appliesTo("en", "Işık"))
        assertFalse(TurkishHyphenation.appliesTo(null, "Light"))
    }
}
