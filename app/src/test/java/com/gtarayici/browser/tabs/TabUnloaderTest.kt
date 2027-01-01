package com.gtarayici.browser.tabs

import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.MediaSessionState
import mozilla.components.browser.state.state.createTab
import mozilla.components.concept.engine.mediasession.MediaSession
import org.junit.Assert.assertEquals
import org.junit.Test

class TabUnloaderTest {
    private val minute = 60_000L
    private val now = 1_000L * minute

    @Test
    fun unloadsOnlyOldBackgroundTabsWithoutMedia() {
        val old = createTab("https://a.com", id = "old", lastAccess = now - 31 * minute, createdAt = now - 40 * minute)
        val fresh = createTab("https://b.com", id = "fresh", lastAccess = now - 5 * minute, createdAt = now - 40 * minute)
        val selected = createTab("https://c.com", id = "selected", lastAccess = now - 60 * minute, createdAt = now - 60 * minute)
        val media = createTab("https://d.com", id = "media", lastAccess = now - 60 * minute, createdAt = now - 60 * minute)
            .copy(
                mediaSessionState = MediaSessionState(
                    controller = object : MediaSession.Controller {
                        override fun pause() = Unit
                        override fun stop() = Unit
                        override fun play() = Unit
                        override fun seekTo(time: Double, fast: Boolean) = Unit
                        override fun seekForward() = Unit
                        override fun seekBackward() = Unit
                        override fun nextTrack() = Unit
                        override fun previousTrack() = Unit
                        override fun skipAd() = Unit
                        override fun muteAudio(mute: Boolean) = Unit
                    },
                    playbackState = MediaSession.PlaybackState.PAUSED,
                ),
            )
        val notLoaded = createTab("https://e.com", id = "notLoaded", lastAccess = now - 60 * minute, createdAt = now - 60 * minute)
        val state = BrowserState(tabs = listOf(old, fresh, selected, media, notLoaded), selectedTabId = "selected")

        val result = TabUnloader.candidates(state, now) { it.id != "notLoaded" }

        assertEquals(listOf("old"), result)
    }

    @Test
    fun closesOnlyForgottenEmptyTabs() {
        val old = now - 31 * minute
        val empty = createTab("about:blank", id = "empty", lastAccess = old, createdAt = old)
        val fresh = createTab("about:blank", id = "fresh", lastAccess = now - minute, createdAt = old)
        val selected = createTab("about:blank", id = "selected", lastAccess = old, createdAt = old)
        val page = createTab("https://a.com", id = "page", lastAccess = old, createdAt = old)
        val back = empty.copy(id = "back", content = empty.content.copy(canGoBack = true))
        val state = BrowserState(tabs = listOf(empty, fresh, selected, page, back), selectedTabId = "selected")

        assertEquals(listOf("empty"), TabUnloader.emptyTabs(state, now))
    }

    private fun tabs(vararg ages: Long) = ages.mapIndexed { i, age -> createTab("https://$i.com", id = "$i", lastAccess = now - age * minute, createdAt = now - 200 * minute) }

    @Test
    fun countsFromTheMomentTheTabWasLeft() {
        val state = BrowserState(tabs = tabs(40, 41, 0), selectedTabId = "2")
        assertEquals(listOf("1"), TabUnloader.candidates(state, now, seen = mapOf("0" to now - minute)) { true })
    }

    @Test
    fun unloadsEarlierWhenThePhoneRunsOutOfMemory() {
        val gb = 1L shl 30
        val roomy = TabUnloader.memoryOf(false, 3 * gb, gb / 4, 8 * gb)
        val tight = TabUnloader.memoryOf(false, gb, gb / 4, 8 * gb)
        val low = TabUnloader.memoryOf(true, gb / 5, gb / 4, 8 * gb)
        assertEquals(listOf(30 * minute, 5 * minute, minute / 2), listOf(roomy, tight, low).map { TabUnloader.waitFor(it, false) })
        assertEquals(5 * minute, TabUnloader.waitFor(roomy, true))
        assertEquals(listOf(2, 8, 10), listOf(gb, 8 * gb, 16 * gb).map { TabUnloader.memoryOf(false, gb, 0, it).maxLoaded })
    }

    @Test
    fun keepsOnlyTheMostRecentTabsLoaded() {
        val state = BrowserState(tabs = tabs(9, 3, 7, 1, 0), selectedTabId = "4")
        assertEquals(listOf("0", "2"), TabUnloader.overLimit(state, now, 2) { true })
        assertEquals(emptyList<String>(), TabUnloader.overLimit(state, now, 4) { true })
    }

    @Test
    fun recentTabsGoSoonerWhenLeavingOrFarOverTheLimit() {
        val state = BrowserState(tabs = tabs(1, 1, 1, 0, 0), selectedTabId = "4")
        assertEquals(emptyList<String>(), TabUnloader.overLimit(state, now, 2) { true })
        assertEquals(listOf("0", "1"), TabUnloader.overLimit(state, now, 2, leaving = true) { true })
        assertEquals(listOf("0", "1", "2"), TabUnloader.overLimit(state, now, 1) { true })
    }
}
