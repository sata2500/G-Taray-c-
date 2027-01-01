package com.gtarayici.browser.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationTargetTest {
    private fun tab(id: String, url: String, at: Long) = NotificationTarget.Tab(id, url, at)

    @Test
    fun `ayni sayfa, sonra sitenin son sekmesi`() {
        val tabs = listOf(tab("1", "https://a.com/x", 1), tab("2", "https://a.com/y", 5), tab("3", "https://b.com/", 9))
        assertEquals("1", NotificationTarget.tab(tabs, "https://a.com/x")?.id)
        assertEquals("2", NotificationTarget.tab(tabs, "https://A.com")?.id)
        assertNull(NotificationTarget.tab(tabs, "http://a.com/x"))
        assertNull(NotificationTarget.tab(tabs, "about:blank"))
    }

    @Test
    fun `koken`() {
        assertEquals("https://a.com:8080", NotificationTarget.origin("https://kisi@A.com:8080/x?y#z"))
        assertNull(NotificationTarget.origin(null))
    }
}
