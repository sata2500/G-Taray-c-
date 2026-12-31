package com.gtarayici.browser.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperToneTest {
    private fun gray(v: Int) = (255 shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun darkPictureGetsLightTextAndThinVeil() {
        val tone = WallpaperTone.of(IntArray(100) { gray(20) })
        assertTrue(tone.dark)
        assertTrue(tone.veil < 0.2f)
        assertEquals(gray(20), tone.average)
    }

    @Test
    fun brightPictureGetsDarkText() {
        val tone = WallpaperTone.of(IntArray(100) { gray(245) })
        assertEquals(false, tone.dark)
        assertTrue(tone.veil < 0.2f)
    }

    @Test
    fun mixedPictureNeedsMoreVeilThanFlatOne() {
        val mixed = WallpaperTone.of(IntArray(100) { gray(if (it % 2 == 0) 10 else 250) })
        assertTrue(mixed.veil > 0.4f)
        assertTrue(mixed.veil <= 0.85f)
    }

    @Test
    fun fewBrightPointsDoNotCount() {
        val stars = WallpaperTone.of(IntArray(100) { gray(if (it < 3) 255 else 15) })
        assertTrue(stars.dark && stars.veil < 0.2f)
    }
}
