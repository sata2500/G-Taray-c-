package com.gtarayici.browser.network

import com.gtarayici.browser.settings.DnsProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class SecureDnsTest {
    @Test
    fun everyListedServiceIsReachedWithoutAskingThePhone() {
        DnsProvider.entries.filter { it.url.isNotEmpty() }.forEach { assertNotNull(it.name, SecureDns.addressOf(it.url)) }
        assertEquals("45.90.28.0", SecureDns.addressOf("https://abc123.dns.nextdns.io/x"))
        assertNull(SecureDns.addressOf("https://dns.ornek.com/dns-query"))
        // Benzer görünen başka ad bilinen hizmet sayılmaz.
        assertNull(SecureDns.addressOf("https://sahtedns.google/dns-query"))
        assertNull(SecureDns.addressOf(null))
    }

    @Test
    fun emptyAddressMeansFiltered() {
        assertTrue(SecureDns.isSinkhole(InetAddress.getByName("0.0.0.0")))
        assertTrue(SecureDns.isSinkhole(InetAddress.getByName("::")))
        assertTrue(SecureDns.isSinkhole(InetAddress.getByName("127.0.0.1")))
        assertFalse(SecureDns.isSinkhole(InetAddress.getByName("93.184.216.34")))
    }
}
