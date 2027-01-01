package com.gtarayici.browser.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopSitesTest {
    @Test
    fun `mobil adres asil adresle ayni sitedir`() {
        assertEquals("youtube.com", DesktopSites.base("m.youtube.com"))
        assertEquals("tr.wikipedia.org", DesktopSites.base("tr.m.wikipedia.org"))
        assertEquals("twitter.com", DesktopSites.base("mobile.twitter.com"))
        assertEquals("m.com", DesktopSites.base("m.com"))
        assertEquals("music.youtube.com", DesktopSites.base("music.youtube.com"))
    }

    @Test
    fun `mobil adreste acilan masaustu asil adreste kapanir`() {
        val on = DesktopSites.set(emptyMap(), "m.youtube.com", true)
        assertTrue(DesktopSites.isOn(on, "youtube.com"))
        val off = DesktopSites.set(on, "youtube.com", false)
        assertFalse(DesktopSites.isOn(off, "m.youtube.com"))
        assertTrue(off.isEmpty())
    }

    @Test
    fun `YouTube kendi masaustu secimini birakir ve ayni sayfada kalir`() {
        assertEquals("https://m.youtube.com/?app=m&persist_app=1", YouTubeMobile.address("https://www.youtube.com", desktop = false))
        assertEquals(
            "https://m.youtube.com/watch?v=abc&t=5&app=m&persist_app=1",
            YouTubeMobile.address("https://m.youtube.com/watch?v=abc&app=desktop&persist_app=1&t=5#x", desktop = false),
        )
        assertEquals("https://www.youtube.com/?app=desktop&persist_app=1", YouTubeMobile.address("https://m.youtube.com/", desktop = true))
        assertEquals(null, YouTubeMobile.address("https://music.youtube.com/", desktop = false))
        assertEquals(null, YouTubeMobile.address("https://youtube.com.kotu.net/", desktop = false))
    }

    @Test
    fun `eski surumden kalan kayit da kapanir ve diger ayarlar kalir`() {
        val old = mapOf("m.youtube.com" to SitePrefs(desktop = true, zoom = 120), "a.com" to SitePrefs(desktop = true))
        val off = DesktopSites.set(old, "youtube.com", false)
        assertEquals(mapOf("m.youtube.com" to SitePrefs(zoom = 120), "a.com" to SitePrefs(desktop = true)), off)
    }
}
