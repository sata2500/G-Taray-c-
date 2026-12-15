package com.gtarayici.browser.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileVpnModeTest {
    @Test
    fun `genel ayar saklanmaz`() {
        assertNull(ProfileVpnMode.Global.encode())
        assertEquals(ProfileVpnMode.Global, ProfileVpnMode.decode(null))
    }

    @Test
    fun `kapali ve sunucu kurali geri okunur`() {
        assertEquals(ProfileVpnMode.Off, ProfileVpnMode.decode(ProfileVpnMode.Off.encode()))
        val server = ProfileVpnMode.Server("abc-123")
        assertEquals(server, ProfileVpnMode.decode(server.encode()))
    }

    @Test
    fun `bozuk deger genel ayara duser`() {
        assertEquals(ProfileVpnMode.Global, ProfileVpnMode.decode("server:"))
        assertEquals(ProfileVpnMode.Global, ProfileVpnMode.decode("bilinmeyen"))
    }
}
