package com.gtarayici.browser.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeLightTest {
    @Test
    fun `cevredeki acilar hep artar`() {
        for ((w, h) in listOf(1080f to 2400f, 2400f to 1080f, 300f to 300f)) {
            val angles = (0..EdgeLight.SAMPLES).map { EdgeLight.angleAt(it / EdgeLight.SAMPLES.toFloat(), w, h) }
            assertEquals(0f, angles.first(), 0f)
            assertEquals(1f, angles.last(), 0f)
            angles.zipWithNext().forEach { (a, b) -> assertTrue("$a < $b", b > a) }
            // Alt kenarın ortası çeyrek, sol kenarın ortası yarım dönüştür.
            assertEquals(0.25f, EdgeLight.angleAt(0.25f, w, h), 0.001f)
            assertEquals(0.5f, EdgeLight.angleAt(0.5f, w, h), 0.001f)
        }
    }

    @Test
    fun `dururken her yer ayni mor, calisirken basi beyaz`() {
        val still = (0..20).map { EdgeLight.colorAt(it / 20f, 0f) }.distinct()
        assertEquals(1, still.size)
        assertTrue((still[0] and 0xFF) > (still[0] shr 8 and 0xFF))
        val front = EdgeLight.colorAt(0f, 1f)
        assertEquals(0xFFFFFFFF.toInt(), front)
        assertEquals("iki ışık karşılıklı döner", front, EdgeLight.colorAt(0.5f, 1f))
    }

    @Test
    fun `is bitince isik soner ve cizim durur`() {
        val light = EdgeLight()
        var now = 1_000L
        repeat(60) { now += 33; assertTrue(light.step(now, true)) }
        assertEquals(1f, light.strength, 0f)
        var steps = 0
        do { now += 33; steps++ } while (light.step(now, false))
        assertTrue("$steps", steps in 10..30)
        assertEquals(0f, light.strength, 0f)
        assertFalse(light.step(now + 33, false))
    }
}
