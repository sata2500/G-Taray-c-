package com.gtarayici.browser.ui

import com.gtarayici.browser.engine.PageGesture
import com.gtarayici.browser.engine.PageGestures
import com.gtarayici.browser.ui.components.PullGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullGestureTest {
    private val gesture = PullGesture(slop = 20f)

    @Test
    fun slowDownwardPullRefreshes() {
        gesture.down(500f, 300f, 10_000)
        assertFalse("eşik aşılmadan başlamaz", gesture.accepts(500f, 315f))
        assertTrue(gesture.accepts(520f, 500f))
        assertTrue(gesture.deliberate(10_600))
    }

    @Test
    fun flickIsNotAPull() {
        gesture.down(500f, 300f, 10_000)
        gesture.accepts(500f, 1200f)
        assertFalse(gesture.deliberate(10_150))
    }

    @Test
    fun pullRightAfterScrollingIsIgnored() {
        gesture.down(500f, 300f, 10_000)
        gesture.accepts(500f, 900f)
        gesture.end(10_200, pulled = false)
        gesture.down(500f, 300f, 10_500)
        assertFalse(gesture.accepts(500f, 900f))
        gesture.end(10_900, pulled = false)
        // Kısa bir aradan sonra yeniden çekilebilir.
        gesture.down(500f, 300f, 11_500)
        assertTrue(gesture.accepts(500f, 900f))
    }

    @Test
    fun flickAfterAFlickIsStillScrolling() {
        gesture.down(500f, 300f, 10_000)
        gesture.accepts(500f, 1200f)
        gesture.end(10_170, pulled = gesture.deliberate(10_170))
        gesture.down(500f, 300f, 10_400)
        gesture.accepts(500f, 1200f)
        assertFalse(gesture.deliberate(10_750))
    }

    @Test
    fun repeatedPullsAreAllowed() {
        gesture.down(500f, 300f, 10_000)
        gesture.accepts(500f, 900f)
        gesture.end(10_500, pulled = true)
        gesture.down(500f, 300f, 10_700)
        assertTrue(gesture.accepts(500f, 900f))
    }

    @Test
    fun sidewaysUpwardAndTwoFingerMovesAreRejectedForTheWholeGesture() {
        gesture.down(500f, 300f, 10_000)
        gesture.accepts(600f, 330f)
        assertFalse(gesture.accepts(600f, 1200f))
        gesture.end(11_000, pulled = false)

        gesture.down(500f, 800f, 20_000)
        gesture.accepts(500f, 700f)
        assertFalse(gesture.accepts(500f, 1400f))
        gesture.end(21_000, pulled = false)

        gesture.down(500f, 300f, 30_000)
        gesture.secondFinger()
        assertFalse(gesture.accepts(500f, 900f))
    }

    @Test
    fun doubleTapDragZoomIsNotAPull() {
        gesture.down(500f, 300f, 10_000)
        gesture.end(10_060, pulled = false)
        gesture.down(500f, 300f, 10_200)
        assertFalse(gesture.accepts(500f, 900f))
    }

    @Test
    fun distanceIsLongerThanDefaultButFitsShortScreens() {
        assertEquals(336, PullGesture.distance(2400, 3f))
        assertEquals(216, PullGesture.distance(1080, 3f))
        assertEquals(192, PullGesture.distance(500, 3f))
    }

    @Test
    fun feedStateSurvivesAddressChangesOfTheSameSite() {
        val shorts = PageGestures().with("https://m.youtube.com/shorts/a", PageGesture(feed = true, pull = false))
        assertTrue(shorts.of("https://m.youtube.com/shorts/b").feed)
        assertFalse(shorts.of("https://example.com/").feed)
        assertTrue(shorts.of("https://example.com/").pull)
        val watch = shorts.with("https://m.youtube.com/watch?v=1", PageGesture())
        assertFalse(watch.of("https://m.youtube.com/watch?v=2").feed)
        assertTrue("açık sekmenin kendi bildirimi önceliklidir", watch.of("https://m.youtube.com/shorts/a").feed)
        assertEquals(PageGesture(), watch.of(null))
    }
}
