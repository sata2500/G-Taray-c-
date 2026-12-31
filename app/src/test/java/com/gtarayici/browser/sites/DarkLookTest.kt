package com.gtarayici.browser.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkLookTest {
    @Test
    fun `motora giden ayar sinirlarin disina cikmaz`() {
        val json = DarkLook(brightness = 5, warmth = 400, black = true).toJson(on = true, off = listOf("b.com", "a.com"))
        assertEquals(60, json.getInt("brightness"))
        assertEquals(100, json.getInt("sepia"))
        assertTrue(json.getBoolean("black"))
        assertEquals("""["a.com","b.com"]""", json.getJSONArray("off").toString())
    }
}
