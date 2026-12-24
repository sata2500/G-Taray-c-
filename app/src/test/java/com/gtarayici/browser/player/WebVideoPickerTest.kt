package com.gtarayici.browser.player

import com.gtarayici.browser.downloads.manager.MediaKind
import com.gtarayici.browser.downloads.manager.NowPlaying
import com.gtarayici.browser.downloads.manager.PageResource
import com.gtarayici.browser.player.WebVideoPicker.StreamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebVideoPickerTest {
    private fun now(src: String? = null, duration: Double = 600.0, live: Boolean = false, playing: Boolean = true, muted: Boolean = false, protected: Boolean = false, height: Int = 720) =
        NowPlaying(src, 12.0, duration, live, playing, muted, protected, 1280, height)

    private fun stream(url: String) = PageResource(url, MediaKind.STREAM)

    @Test
    fun `asil video acilir, onizleme ve sessiz video acilmaz`() {
        assertTrue(WebVideoPicker.worthOpening(now()))
        assertTrue(WebVideoPicker.worthOpening(now(duration = 0.0, live = true)))
        assertFalse(WebVideoPicker.worthOpening(null))
        assertFalse(WebVideoPicker.worthOpening(now(duration = 15.0)))
        assertFalse(WebVideoPicker.worthOpening(now(muted = true)))
        assertFalse(WebVideoPicker.worthOpening(now(playing = false)))
        assertFalse(WebVideoPicker.worthOpening(now(protected = true)))
        assertFalse(WebVideoPicker.worthOpening(now(height = 90)))
    }

    @Test
    fun `video ogesinin kendi adresi kesindir`() {
        val other = PageResource("https://a.com/reklam.mp4", MediaKind.VIDEO, durationSeconds = 30)
        assertEquals(
            listOf("https://a.com/film.mp4"),
            WebVideoPicker.order(listOf(other), now(src = "https://a.com/film.mp4"), emptyMap()).map { it.url },
        )
    }

    @Test
    fun `suresi oynayan videoya uyan yayin once denenir`() {
        val ad = stream("https://a.com/reklam.m3u8")
        val film = stream("https://a.com/film.m3u8")
        val child = stream("https://a.com/film-720.m3u8")
        val locked = stream("https://a.com/drm.m3u8")
        val unreadable = stream("https://a.com/yok.m3u8")
        val infos = mapOf(
            ad.url to StreamInfo(30.0, 5, live = false, protected = false),
            film.url to StreamInfo(601.0, 3, live = false, protected = false, children = setOf(child.url)),
            child.url to StreamInfo(601.0, 0, live = false, protected = false),
            locked.url to StreamInfo(600.0, 3, live = false, protected = true),
        )
        assertEquals(listOf(film.url, ad.url), WebVideoPicker.order(listOf(ad, child, locked, unreadable, film), now(), infos).map { it.url })
    }

    @Test
    fun `korumali videoda hicbir kaynak denenmez`() {
        assertTrue(WebVideoPicker.order(listOf(stream("https://a.com/x.m3u8")), now(protected = true), emptyMap()).isEmpty())
    }
}
