package com.gtarayici.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class SyncKeyTest {
    private val key = SyncKey.generate(SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) })

    @Test
    fun textIsSevenGroupsOfFour() {
        assertTrue(key.text, Regex("^([0-9A-HJKMNP-TV-Z]{4}-){6}[0-9A-HJKMNP-TV-Z]{4}$").matches(key.text))
    }

    @Test
    fun parseRoundTripsAndIgnoresSpacingAndCase() {
        assertEquals(key, SyncKey.parse(key.text))
        assertEquals(key, SyncKey.parse(key.text.replace("-", " ").lowercase()))
        assertEquals(key, SyncKey.parse(" " + key.text.replace("-", "") + "\n"))
    }

    @Test
    fun lookAlikeLettersAreRead() {
        val withLookAlikes = key.text.replace('1', 'L').replace('0', 'O')
        assertEquals(key, SyncKey.parse(withLookAlikes))
    }

    @Test
    fun typosAreRejected() {
        val chars = key.text.toCharArray()
        val i = chars.indexOfFirst { it != '-' }
        chars[i] = if (chars[i] == 'A') 'B' else 'A'
        assertNull(SyncKey.parse(String(chars)))
        assertNull(SyncKey.parse(key.text.dropLast(1)))
        assertNull(SyncKey.parse(key.text + "A"))
        assertNull(SyncKey.parse("UUUU-UUUU-UUUU-UUUU-UUUU-UUUU-UUUU"))
        assertNull(SyncKey.parse(""))
    }

    @Test
    fun deriveIsStableAndSeparatesValues() {
        val a = key.derive()
        val b = SyncKey.parse(key.text)!!.derive()
        assertEquals(a.account, b.account)
        assertEquals(a.token, b.token)
        assertTrue(a.encryption.contentEquals(b.encryption))
        assertEquals(32, a.account.length)
        assertEquals(64, a.token.length)
        assertEquals(32, a.encryption.size)
        assertNotEquals(a.token.substring(0, 32), a.account)
        assertTrue(!a.encryption.contentEquals(a.ids))
        assertNotEquals(a.account, SyncKey.generate().derive().account)
    }

    @Test
    fun toStringHidesTheKey() {
        assertTrue(key.toString().none { it.isDigit() })
    }

    @Test
    fun linkRoundTrips() {
        val link = SyncLink("https://gtarayici-sync.ornek.workers.dev", key)
        assertEquals(link, SyncLink.parse(link.encode()))
        assertNull(SyncLink.parse("https://example.com"))
        assertNull(SyncLink.parse("gtarayici-sync:?u=http%3A%2F%2Fornek.dev&k=${key.text}"))
        assertNull(SyncLink.parse("gtarayici-sync:?u=https%3A%2F%2Fornek.dev&k=YANLIS"))
    }

    @Test
    fun serverAddressesAreNormalized() {
        assertEquals("https://ornek.workers.dev", SyncLink.normalizeServer(" ornek.workers.dev/ "))
        assertEquals("https://ornek.workers.dev", SyncLink.normalizeServer("https://ornek.workers.dev/"))
        assertNull(SyncLink.normalizeServer("http://ornek.workers.dev"))
        assertNull(SyncLink.normalizeServer("https://ornek.workers.dev/?a=1"))
        assertNull(SyncLink.normalizeServer(""))
    }
}
