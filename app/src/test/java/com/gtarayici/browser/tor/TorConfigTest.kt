package com.gtarayici.browser.tor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorConfigTest {
    private val print = "2B280B23E1107BB62ABFC40DDCC8824814F80A72"

    @Test
    fun `kopru satirlari ayiklanir`() {
        val text = """
            Bridge obfs4 192.0.2.7:443 $print cert=abc+/ iat-mode=0
            webtunnel [2001:db8::1]:443 $print url=https://ornek.com/yol
            192.0.2.8:9001 $print
            merhaba dünya
            obfs4 ornek.com:443 $print
            bilinmeyen 192.0.2.7:443 $print
        """
        assertEquals(
            listOf("obfs4 192.0.2.7:443 $print cert=abc+/ iat-mode=0", "webtunnel [2001:db8::1]:443 $print url=https://ornek.com/yol", "192.0.2.8:9001 $print"),
            TorConfig.bridges(text),
        )
        assertEquals("obfs4", TorConfig.transport(TorConfig.bridges(text)[0]))
        assertNull(TorConfig.transport("192.0.2.8:9001 $print"))
        assertEquals(listOf(TorConfig.SNOWFLAKE), TorConfig.bridges(TorConfig.SNOWFLAKE))
    }

    @Test
    fun `yollar`() {
        assertEquals(listOf(TorRoad.Direct, TorRoad.Snowflake), TorConfig.roads(TorPath.AUTO, "", false, null))
        assertEquals(listOf(TorRoad.Snowflake, TorRoad.Direct), TorConfig.roads(TorPath.AUTO, "", false, "Snowflake"))
        assertEquals(listOf(TorRoad.Direct), TorConfig.roads(TorPath.SNOWFLAKE, "", true, "Snowflake"))
        // Geçersiz köprüde sessizce doğrudan bağlanılmaz.
        assertTrue(TorConfig.roads(TorPath.CUSTOM, "bozuk", false, null).isEmpty())
    }

    @Test
    fun `yapilandirma ve durum satirlari`() {
        val direct = TorConfig.torrc(emptyList(), emptyMap(), 1080)
        assertTrue("Socks5Proxy 127.0.0.1:1080" in direct)
        assertFalse("UseBridges" in direct)
        val bridged = TorConfig.torrc(listOf(TorConfig.SNOWFLAKE), mapOf("snowflake" to 5555), null)
        assertTrue("ClientTransportPlugin snowflake socks5 127.0.0.1:5555" in bridged)
        assertEquals(45, TorConfig.progress("NOTICE BOOTSTRAP PROGRESS=45 TAG=requesting_descriptors SUMMARY=\"x\""))
        assertNull(TorConfig.progress(null))
        assertEquals(41234, TorConfig.port("\"127.0.0.1:41234\""))
        assertNull(TorConfig.port(""))
    }
}

class ProxyRouterTest {
    private val prefs = mutableMapOf<String, Any>()
    private val router = ProxyRouter({ name, value -> prefs[name] = value }, { prefs -= it })
    private val dead = ProxyRouter.DEAD_PORT

    private fun apply() = router.onApplied(router.helper.value)

    @Test
    fun `tunel varken onceden baglanma kapali`() {
        val name = "network.http.speculative-parallel-limit"
        val seen = mutableListOf<Any?>()
        fun step(change: () -> Unit) { change(); seen += prefs[name] }
        step { router.vpn(1080, privateOnly = true) }
        step { router.vpn(null, false) }
        step { router.vpn(1080, privateOnly = false) }
        step { router.vpn(null, false) }
        step { router.tor(dead) }
        step { router.tor(null) }
        assertEquals(listOf<Any?>(0, null, 0, null, 0, null), seen)
    }

    @Test
    fun `VPN tek basina`() {
        router.vpn(1080, privateOnly = false)
        assertEquals(1080, prefs["network.proxy.socks_port"])
        assertTrue(router.isPrivateReady)
        router.vpn(1080, privateOnly = true)
        assertEquals(0, prefs["network.proxy.type"])
        // Eklenti dinlemeye başlayana kadar gizli sekmeler bekler.
        assertFalse(router.isPrivateReady)
        apply()
        assertTrue(router.isPrivateReady)
        router.vpn(null, privateOnly = true)
        assertTrue(router.isPrivateReady)
        assertEquals(HelperRoute(), router.helper.value)
    }

    @Test
    fun `Tor acikken motorun yolu olu kapidir`() {
        router.vpn(null, privateOnly = false)
        router.tor(dead)
        assertEquals(0, prefs["network.proxy.type"])
        assertFalse(router.isPrivateReady)
        apply()
        assertEquals(1, prefs["network.proxy.type"])
        assertEquals(dead, prefs["network.proxy.socks_port"])
        router.tor(9150, "a")
        assertFalse(router.isPrivateReady)
        assertEquals(HelperRoute(9150, null, strict = true, salt = "a"), router.helper.value)
        apply()
        assertTrue(router.isPrivateReady)
        // Eklentiyle bağlantı koparsa motorun yolu kapalı kalır, gizli sayfa açılmaz.
        router.onHelperLost()
        assertFalse(router.isPrivateReady)
        router.tor(null)
        assertEquals(0, prefs["network.proxy.type"])
        assertFalse("network.proxy.failover_direct" in prefs)
    }

    @Test
    fun `Tor ve VPN birlikte`() {
        router.vpn(1080, privateOnly = false)
        router.tor(9150)
        assertEquals(1080, router.helper.value.normal)
        assertEquals(1080, router.upstream.value)
        router.vpn(1080, privateOnly = true)
        assertNull(router.helper.value.normal)
        assertEquals(9150, router.helper.value.private)
    }
}
