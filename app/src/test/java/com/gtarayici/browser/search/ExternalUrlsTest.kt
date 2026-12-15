package com.gtarayici.browser.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalUrlsTest {
    @Test
    fun webAddressesAreAllowed() {
        assertTrue(ExternalUrls.isAllowed("https://example.com"))
        assertTrue(ExternalUrls.isAllowed("http://example.com/a?b=c"))
        assertTrue(ExternalUrls.isAllowed("HTTPS://Example.com"))
        assertTrue(ExternalUrls.isAllowed("  https://example.com  "))
    }

    @Test
    fun localAndPrivilegedAddressesAreRejected() {
        listOf(
            "file:///data/data/com.gtarayici.browser/files/x.html",
            "about:config",
            "about:blank",
            "javascript:alert(1)",
            "resource://android/assets/x",
            "moz-extension://abc/page.html",
            "content://com.example/x",
            "data:text/html,<b>x</b>",
            "chrome://browser/content/x",
            "intent://x#Intent;end",
        ).forEach { assertFalse(it, ExternalUrls.isAllowed(it)) }
    }

    @Test
    fun malformedAddressesAreRejected() {
        listOf("", "https:", "https:evil", ":https://x", "example.com", "https://").forEach {
            assertFalse(it, ExternalUrls.isAllowed(it))
        }
    }
}
