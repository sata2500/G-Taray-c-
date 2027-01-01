package com.gtarayici.browser.marks

import com.gtarayici.browser.data.PageMark
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkPagesTest {
    @Test
    fun `ayni sayfanin baglantilari ayni anahtari verir`() {
        val key = MarkPages.key("https://www.Ornek.com/Haber/1/?id=5&utm_source=x#yorumlar")
        assertEquals("ornek.com/Haber/1?id=5", key)
        assertEquals(key, MarkPages.key("http://ornek.com/Haber/1?fbclid=abc&id=5"))
        assertEquals("ornek.com", MarkPages.key("https://ornek.com/"))
        assertNotEquals(key, MarkPages.key("https://ornek.com/Haber/1?id=6"))
        assertNull(MarkPages.key("about:blank"))
        assertNull(MarkPages.key("file:///sdcard/a.html"))
    }

    @Test
    fun `paylasilan metin`() {
        fun mark(id: String, quote: String, note: String, at: Long) = PageMark(id, "p", "a.com/x", "https://a.com/x", "Başlık", quote, "", "", "yellow", note, at)
        assertEquals("Başlık\nhttps://a.com/x\n• bir\n• iki\n  notum", MarkPages.export(listOf(mark("2", "iki", "notum", 2), mark("1", "bir", "", 1))))
    }

    @Test
    fun `secim cubugu`() {
        var count = 0
        val action = MarkSelectionAction("Vurgula", { true }) { count++ }
        val id = action.getAllActions().single()
        assertArrayEquals(arrayOf("kopyala", id, "paylaş", "tümü"), action.sortedActions(arrayOf("kopyala", "paylaş", "tümü", id)))
        assertTrue(action.isActionAvailable(id, "metin"))
        assertFalse(action.isActionAvailable("kopyala", "metin"))
        assertNull(action.getActionTitle("kopyala"))
        assertFalse(action.performAction("kopyala", "metin"))
        assertTrue(action.performAction(id, "metin"))
        assertEquals(1, count)
        assertFalse(MarkSelectionAction("Vurgula", { false }) {}.isActionAvailable(id, "metin"))
    }
}
