package com.gtarayici.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WipePlanTest {
    @Test
    fun `asil alan adi bulunur`() {
        assertEquals("ornek.com", WipePlan.domain("www.ornek.com"))
        assertEquals("ornek.com.tr", WipePlan.domain("m.haber.ornek.com.tr"))
        assertEquals("t.co", WipePlan.domain("t.co"))
        assertEquals("com.tr", WipePlan.domain("com.tr"))
        assertEquals("192.168.1.1", WipePlan.domain("192.168.1.1"))
    }

    @Test
    fun `yazilan site korunacak ada cevrilir`() {
        assertEquals("ornek.com", WipePlan.protect(" https://www.Ornek.com/giris?a=1 "))
        assertEquals("ornek.com", WipePlan.protect("hesap.ornek.com"))
        assertNull(WipePlan.protect("ornek"))
        assertNull(WipePlan.protect(""))
        assertNull(WipePlan.protect("iki kelime.com"))
    }

    @Test
    fun `korunan site ve alt alanlari silinmez`() {
        assertEquals(
            listOf("reklam.net", "haber.com.tr"),
            WipePlan.targets(listOf("www.ornek.com", "giris.ornek.com", "a.reklam.net", "b.reklam.net", "www.haber.com.tr", ""), setOf("ornek.com")),
        )
    }
}
