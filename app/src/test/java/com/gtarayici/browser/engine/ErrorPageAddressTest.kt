package com.gtarayici.browser.engine

import mozilla.components.concept.engine.request.ErrorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ErrorPageAddressTest {
    @Test
    fun suggestsHttpForHomeNetworkDevices() {
        assertEquals(
            "http://192.168.1.1/ayar",
            ErrorPageInterceptor.httpAddress(ErrorType.ERROR_CONNECTION_REFUSED, "https://192.168.1.1/ayar"),
        )
        assertEquals("http://modem.lan/", ErrorPageInterceptor.httpAddress(ErrorType.ERROR_SECURITY_BAD_CERT, "https://modem.lan/"))
    }

    @Test
    fun neverSuggestsHttpForInternetSites() {
        assertNull(ErrorPageInterceptor.httpAddress(ErrorType.ERROR_CONNECTION_REFUSED, "https://example.com/"))
        // Zaten http ise öneri yok.
        assertNull(ErrorPageInterceptor.httpAddress(ErrorType.ERROR_CONNECTION_REFUSED, "http://192.168.1.1/"))
        // Bağlantıyla ilgisi olmayan hata türünde öneri yok.
        assertNull(ErrorPageInterceptor.httpAddress(ErrorType.ERROR_FILE_NOT_FOUND, "https://192.168.1.1/"))
    }
}
