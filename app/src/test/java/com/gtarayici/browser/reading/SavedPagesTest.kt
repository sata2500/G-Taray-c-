package com.gtarayici.browser.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPagesTest {
    private val address = "file:///data/user/0/app/files/saklanan/1b2c-3d~www.ornek.com.html"

    @Test
    fun `adresten kayit ve site bulunur`() {
        assertEquals("1b2c-3d", SavedPages.idOf(address))
        assertEquals("www.ornek.com", SavedPages.hostOf(address))
        assertEquals("1b2c-3d", SavedPages.idOf(address.replace("~", "%7E") + "#bolum"))
        assertTrue(SavedPages.isSaved(address))
    }

    @Test
    fun `baska adresler saklanmis sayfa sayilmaz`() {
        assertNull(SavedPages.idOf("https://ornek.com/saklanan/1~a.html"))
        assertNull(SavedPages.hostOf("file:///sdcard/kitap.html"))
        assertFalse(SavedPages.isSaved("file:///data/saklanan/belge.html"))
    }

    @Test
    fun `ayni sayfanin adresleri esit sayilir`() {
        assertEquals(SavedPages.key("https://www.ornek.com/yazi/"), SavedPages.key("http://ornek.com/yazi#yorumlar"))
        assertFalse(SavedPages.key("https://ornek.com/a?s=1") == SavedPages.key("https://ornek.com/a?s=2"))
    }

    @Test
    fun `site adi sade gosterilir`() {
        assertEquals("ornek.com", SavedPages.siteOf("https://kisi@www.Ornek.com:8080/yol?x#y"))
    }
}
