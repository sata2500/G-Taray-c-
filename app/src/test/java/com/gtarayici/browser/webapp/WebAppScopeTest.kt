package com.gtarayici.browser.webapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAppScopeTest {
    @Test
    fun `kapsam disi adresler taninir`() {
        assertTrue(WebAppScope.contains("https://site.com/", "https://site.com/sayfa?a=[1]#x"))
        assertTrue(WebAppScope.contains("https://site.com", "https://site.com"))
        assertTrue(WebAppScope.contains("https://site.com/uygulama/", "https://site.com/uygulama/a"))
        assertFalse(WebAppScope.contains("https://site.com/uygulama/", "https://site.com/baska"))
        assertFalse(WebAppScope.contains("https://site.com", "https://site.com.kotu.net/"))
        assertFalse(WebAppScope.contains("https://site.com", "https://site.com@kotu.net/"))
        assertFalse(WebAppScope.contains("https://site.com", "http://site.com/"))
        assertFalse(WebAppScope.contains("https://site.com", "https://site.com:8443/"))
        assertFalse(WebAppScope.contains("https://site.com/", "data:text/html,x"))
        assertFalse(WebAppScope.contains(null, "https://site.com/"))
    }
}
