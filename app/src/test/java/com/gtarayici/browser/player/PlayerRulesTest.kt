package com.gtarayici.browser.player

import com.gtarayici.browser.sites.SitePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerRulesTest {
    @Test
    fun `muzik ve akis siteleri kendiliginden acilmaz, secim ustundur`() {
        assertTrue(TakeoverRules.allowed("m.youtube.com", null))
        assertFalse(TakeoverRules.allowed("music.youtube.com", null))
        assertFalse(TakeoverRules.allowed("www.tiktok.com", null))
        assertTrue(TakeoverRules.allowed("www.tiktok.com", true))
        assertFalse(TakeoverRules.allowed("film.example", false))
    }

    @Test
    fun `kurallar iki ayar da aciksa islerlik kazanir`() {
        val sites = mapOf("reddit.com" to SitePrefs(player = true), "film.example" to SitePrefs(player = false))
        val rules = TakeoverRules.of(player = true, auto = true, sites = sites)
        assertTrue(rules.on)
        assertTrue("film.example" in rules.off && "tiktok.com" in rules.off)
        assertFalse("reddit.com" in rules.off)
        assertFalse(TakeoverRules.of(player = true, auto = false, sites = sites).on)
        assertFalse(TakeoverRules.of(player = false, auto = true, sites = sites).on)
    }

    @Test
    fun `sponsor bolumleri dogru videodan okunur ve atlanir`() {
        val json = """[{"videoID":"baska","segments":[{"segment":[0,9],"actionType":"skip"}]},
            {"videoID":"aqz","segments":[{"segment":[10.5,40],"actionType":"skip"},{"segment":[50,60],"actionType":"mute"}]}]"""
        val segments = SponsorSegments.parse(json, "aqz")
        assertEquals(listOf(10_500L..40_000L), segments)
        assertEquals(40_000L, SponsorSegments.skipTo(segments, 12_000))
        assertNull(SponsorSegments.skipTo(segments, 40_000))
        assertNull(SponsorSegments.skipTo(segments, 5_000))
        assertTrue(SponsorSegments.parse(json, "yok").isEmpty())
        assertEquals("ba78", SponsorSegments.prefix("abc"))
    }
}
