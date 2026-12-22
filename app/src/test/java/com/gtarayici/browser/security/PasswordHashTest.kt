package com.gtarayici.browser.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordHashTest {
    @Test
    fun acceptsOnlyTheRightPassword() {
        val hash = PasswordHash.create("doğru parola")
        assertTrue(hash.matches("doğru parola"))
        assertFalse(hash.matches("yanlış"))
        assertFalse(hash.outdated)
        assertEquals(600_000, hash.iterations)
    }

    @Test
    fun oldHashesStillWorkButAreRenewed() {
        val old = PasswordHash.create("1234", PasswordHash.LEGACY_ITERATIONS)
        assertTrue(old.matches("1234"))
        assertTrue(old.outdated)
        // Tur sayısı yanlış okunursa parola tutmaz; bu yüzden özetle birlikte saklanır.
        assertFalse(PasswordHash(old.salt, old.hash, PasswordHash.ITERATIONS).matches("1234"))
    }
}
