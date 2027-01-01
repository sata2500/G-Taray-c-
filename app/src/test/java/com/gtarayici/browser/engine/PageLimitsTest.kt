package com.gtarayici.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class PageLimitsTest {
    @Test
    fun `asiri uzun metin kisaltilir`() {
        assertEquals("kısa", PageLimits.cut("kısa", 10))
        assertEquals("aaa…", PageLimits.cut("a".repeat(5_000_000), 3))
        assertEquals("aa…", PageLimits.cut("aa\uD83D\uDE00bb", 3))
    }

    @Test
    fun `motorun soru basligindan adres alinir`() {
        assertEquals("https://site.com", PageLimits.promptOrigin("The page at https://site.com says:"))
        assertEquals(null, PageLimits.promptOrigin("[JavaScript Application]"))
    }
}
