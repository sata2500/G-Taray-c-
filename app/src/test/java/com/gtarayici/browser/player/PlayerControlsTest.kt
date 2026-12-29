package com.gtarayici.browser.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsTest {
    @Test
    fun `basili tutunca 2 kat, saga hizlanir, sola yavaslar`() {
        assertEquals(2f, HoldSpeed.at(0f))
        assertEquals(2f, HoldSpeed.at(12f))
        assertEquals(2.5f, HoldSpeed.at(26f))
        assertEquals(4f, HoldSpeed.at(90f))
        assertEquals(1.75f, HoldSpeed.at(-26f))
        assertEquals(1f, HoldSpeed.at(-104f))
    }

    @Test
    fun `hiz sinirlari asilmaz`() {
        assertEquals(4f, HoldSpeed.at(5_000f))
        assertEquals(0.25f, HoldSpeed.at(-5_000f))
    }

    @Test
    fun `ses telefonun sinirinda durur, israr edilince yukselir`() {
        assertEquals(0f, VolumeScale.fromFinger(-1f))
        assertEquals(0.5f, VolumeScale.fromFinger(0.5f))
        assertEquals(1f, VolumeScale.fromFinger(1.1f))
        assertEquals(1.25f, VolumeScale.fromFinger(1.4f), 0.001f)
        assertEquals(VolumeScale.MAX, VolumeScale.fromFinger(9f))
    }

    @Test
    fun `parmak ayni yerden baslar`() {
        for (level in listOf(0f, 0.4f, 1f, 1.5f, 2f)) assertEquals(level, VolumeScale.fromFinger(VolumeScale.toFinger(level)), 0.001f)
    }

    @Test
    fun `konumdaki bolum bulunur`() {
        val chapters = listOf(Chapter(0, "Giriş"), Chapter(60_000, "Konu"), Chapter(120_000, "Son"))
        assertEquals("Giriş", Chapters.at(chapters, 0)?.title)
        assertEquals("Konu", Chapters.at(chapters, 119_999)?.title)
        assertEquals("Son", Chapters.at(chapters, 999_999)?.title)
        assertNull(Chapters.at(emptyList(), 5))
    }

    @Test
    fun `hiz yazilari`() {
        assertEquals(listOf("1×", "0,25×", "1,5×", "4×", "1,05×"), listOf(1f, 0.25f, 1.5f, 4f, 1.05f).map(::speedLabel))
        assertTrue(HoldSpeed.STEPS.contains(HoldSpeed.START))
    }
}
