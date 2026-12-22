package com.gtarayici.browser.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHostsTest {
    @Test
    fun recognisesHomeNetworkAddresses() {
        listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "192.168.1.1", "172.16.0.1", "172.31.255.254", "169.254.1.1",
            "::1", "[::1]", "yazici.local", "modem.lan", "nas.home.arpa", "router.home", "app.localhost", "x.internal",
        ).forEach { assertTrue(it, LocalHosts.isLocal(it)) }
    }

    @Test
    fun internetAddressesAreNotLocal() {
        listOf("example.com", "8.8.8.8", "172.32.0.1", "192.169.1.1", "256.1.1.1", "1.2.3", "localhost.com", "local").forEach {
            assertFalse(it, LocalHosts.isLocal(it))
        }
    }

    @Test
    fun hostOfStripsSchemePortPathAndUser() {
        assertEquals("192.168.1.1", LocalHosts.hostOf("192.168.1.1:8080/ayar?x=1"))
        assertEquals("modem.lan", LocalHosts.hostOf("https://admin@modem.lan/"))
        assertEquals("example.com", LocalHosts.hostOf("example.com#bolum"))
    }

    @Test
    fun localAddressesOpenOverHttp() {
        assertEquals("http://192.168.1.1", UrlInput.toLoadableUrl("192.168.1.1", SearchEngine.DUCKDUCKGO))
        assertEquals("http://192.168.1.1:8080/ayar", UrlInput.toLoadableUrl("192.168.1.1:8080/ayar", SearchEngine.DUCKDUCKGO))
        assertEquals("https://example.com", UrlInput.toLoadableUrl("example.com", SearchEngine.DUCKDUCKGO))
        // Kullanıcı şemayı yazdıysa ona dokunulmaz.
        assertEquals("https://192.168.1.1", UrlInput.toLoadableUrl("https://192.168.1.1", SearchEngine.DUCKDUCKGO))
    }

    @Test
    fun queryOfReadsSearchResultPages() {
        assertEquals("hava durumu", SearchEngine.queryOf("https://duckduckgo.com/?q=hava+durumu&ia=web"))
        assertEquals("İstanbul", SearchEngine.queryOf("https://www.google.com/search?client=x&q=%C4%B0stanbul#top"))
        assertEquals("kedi", SearchEngine.queryOf("https://yandex.com.tr/search/?text=kedi"))
        assertNull(SearchEngine.queryOf("https://example.com/?q=kedi"))
        assertNull(SearchEngine.queryOf("https://duckduckgo.com/?q="))
    }

    @Test
    fun lanAddressesNeedPermissionButThePhoneItselfDoesNot() {
        listOf("192.168.1.1", "10.0.0.5", "yazici.local", "[fd00::1]", "[fe80::1]").forEach { assertTrue(it, LocalHosts.isLan(it)) }
        listOf("localhost", "127.0.0.1", "[::1]", "example.com", "fdroid.org", "8.8.8.8", "").forEach { assertFalse(it, LocalHosts.isLan(it)) }
    }
}
