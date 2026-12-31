package com.gtarayici.browser.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SamePageTest {
    @Test fun samePageIgnoresFragment() {
        assertTrue(samePage("https://a.com/x#t=1", "https://a.com/x"))
        assertFalse(samePage("https://music.youtube.com/", "https://site.com/film"))
        assertTrue(samePage(null, "https://a.com"))
        // Shorts kaydırması ve aynı sitede gezinme dikdörtgeni düşürmemeli.
        assertTrue(samePage("https://m.youtube.com/shorts/A", "https://www.youtube.com/shorts/B"))
        assertFalse(samePage("https://music.youtube.com/", "https://m.youtube.com/"))
    }
}
