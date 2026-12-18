package com.gtarayici.browser.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {
    @Test fun versionComparison() {
        assertTrue(ExtensionManager.olderThan("1.76.4", "1.77.4"))
        assertTrue(ExtensionManager.olderThan("1.77", "1.77.4"))
        assertFalse(ExtensionManager.olderThan("1.77.4", "1.77.4"))
        assertFalse(ExtensionManager.olderThan("1.78.0b3", "1.77.4"))
    }

    @Test fun samePageIgnoresFragment() {
        assertTrue(samePage("https://a.com/x#t=1", "https://a.com/x"))
        assertFalse(samePage("https://music.youtube.com/", "https://site.com/film"))
        assertTrue(samePage(null, "https://a.com"))
        // Shorts kaydırması ve aynı sitede gezinme dikdörtgeni düşürmemeli.
        assertTrue(samePage("https://m.youtube.com/shorts/A", "https://www.youtube.com/shorts/B"))
        assertFalse(samePage("https://music.youtube.com/", "https://m.youtube.com/"))
    }
}
