package com.gtarayici.browser.passkeys

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RpIdTest {
    private fun allowed(host: String, rpId: String) = runBlocking { RpId.allowed(host, rpId) { it in setOf("com", "com.tr", "github.io") } }

    @Test
    fun `site only asks in its own name`() {
        assertEquals(true, allowed("webauthn.io", "webauthn.io"))
        assertEquals(true, allowed("giris.ornek.com.tr", "ornek.com.tr"))
        assertEquals(true, allowed("giris.ornek.com:8443", "ornek.com"))
        assertEquals(false, allowed("ornek.com", "giris.ornek.com"))
        assertEquals(false, allowed("sahteornek.com", "ornek.com"))
        assertEquals(false, allowed("ornek.com.tr", "com.tr"))
        assertEquals(false, allowed("biri.github.io", "github.io"))
        assertEquals(false, allowed("ornek.com", "com"))
        assertEquals(false, allowed("10.0.0.1", "0.0.1"))
        assertEquals(false, allowed("ornek.com", ""))
    }
}
