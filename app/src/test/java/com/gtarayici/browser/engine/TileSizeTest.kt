package com.gtarayici.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TileSizeTest {
    @Test
    fun oneColumnOnPhones() {
        assertEquals(listOf(768, 1088, 1088, 1280, 1472), listOf(720, 1080, 1088, 1264, 1440).map { TileSize.forScreen(it, it * 2).width })
    }

    @Test
    fun anyScreenIsCoveredWithLittleWaste() {
        for (side in 320..3000) {
            val width = TileSize.forScreen(side * 2, side).width
            val columns = (side + width - 1) / width
            assertTrue("$side: $width", width in 64..1600 && columns * width - side < 64 * columns)
        }
    }
}
