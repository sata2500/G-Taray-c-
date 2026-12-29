package com.gtarayici.browser.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpnFileNameTest {
    @Test
    fun readableNames() {
        assertEquals("USA Chicago UDP", vpnNameFromFile("usa-chicago-udp.ovpn"))
        assertEquals("WG Canada", vpnNameFromFile("WG-Canada.conf.conf"))
        assertEquals("Germany Dus1 TCP", vpnNameFromFile("germany-dus1-tcp.ovpn"))
        assertEquals("France Via UK TCP", vpnNameFromFile("france-via-uk-tcp.ovpn"))
    }

    @Test
    fun meaninglessNamesAreIgnored() {
        assertNull(vpnNameFromFile(""))
        assertNull(vpnNameFromFile("12345.ovpn"))
    }

    @Test
    fun sameProviderSharesAuthority() {
        fun config(host: String, ca: String) = "client\nremote $host 443\n<ca>\n$ca\n</ca>\n"
        assertEquals(OpenVpnConfig.authority(config("a", "AB\nCD")), OpenVpnConfig.authority(config("b", "AB\r\nCD")))
        assertNotEquals(OpenVpnConfig.authority(config("a", "AB")), OpenVpnConfig.authority(config("a", "XY")))
        assertNull(OpenVpnConfig.authority("client\nremote a 1"))
    }
}
