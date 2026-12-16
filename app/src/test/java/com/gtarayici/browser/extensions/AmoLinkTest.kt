package com.gtarayici.browser.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmoLinkTest {
    @Test fun eklentiSayfasiBaglantilari() {
        assertEquals(AmoRef.Addon("onetab"), AmoLink.parse("https://addons.mozilla.org/tr/firefox/addon/onetab/"))
        assertEquals(AmoRef.Addon("tree-style-tab"), AmoLink.parse("https://addons.mozilla.org/firefox/addon/tree-style-tab/?utm_source=x"))
        assertEquals(AmoRef.Addon("ublock-origin"), AmoLink.parse("https://addons.mozilla.org/en-US/android/addon/ublock-origin/"))
        assertEquals("onetab", AmoLink.addonPageSlug("https://addons.mozilla.org/tr/firefox/addon/onetab/reviews/"))
        assertNull(AmoLink.addonPageSlug("https://addons.mozilla.org/tr/firefox/extensions/"))
        assertNull(AmoLink.addonPageSlug("https://example.com/addon/onetab/"))
    }

    @Test fun kisaAdKimlikVeArama() {
        assertEquals(AmoRef.Addon("onetab"), AmoLink.parse("  onetab "))
        assertEquals(AmoRef.Addon("uBlock0@raymondhill.net"), AmoLink.parse("uBlock0@raymondhill.net"))
        assertEquals(AmoRef.Query("tree style tab"), AmoLink.parse("tree style tab"))
        assertNull(AmoLink.parse("   "))
    }

    @Test fun xpiDosyalari() {
        assertEquals(AmoRef.File("https://example.org/a/eklenti-1.0.xpi"), AmoLink.parse("https://example.org/a/eklenti-1.0.xpi"))
        // Şifresiz bağlantıdan dosya indirilmez; başka sitelerin sıradan sayfaları eklenti değildir.
        assertNull(AmoLink.parse("http://example.org/a.xpi"))
        assertNull(AmoLink.parse("https://example.org/"))
    }
}
