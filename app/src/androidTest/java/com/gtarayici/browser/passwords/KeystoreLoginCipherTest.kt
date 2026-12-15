package com.gtarayici.browser.passwords

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Parolalar ve VPN sunucu listesi cihazın anahtar deposundaki anahtarla şifrelenir. Bu, birim testlerde
 * denenemez (anahtar deposu yalnızca gerçek Android'de var).
 */
@RunWith(AndroidJUnit4::class)
class KeystoreLoginCipherTest {
    @Test
    fun sifrelenenGeriCozulur() {
        val cipher = KeystoreLoginCipher()
        val plain = "kullanıcı:parola🔑"
        val sealed = cipher.encrypt(plain)
        assertFalse(sealed.contains("parola"))
        assertEquals(plain, cipher.decrypt(sealed))
    }

    @Test
    fun ayniMetinHerSeferindeFarkliSifrelenir() {
        val cipher = KeystoreLoginCipher()
        assertNotEquals(cipher.encrypt("aynı"), cipher.encrypt("aynı"))
    }

    @Test
    fun yeniNesneAyniAnahtariKullanir() {
        val sealed = KeystoreLoginCipher().encrypt("kalıcı")
        assertEquals("kalıcı", KeystoreLoginCipher().decrypt(sealed))
    }

    @Test(expected = Exception::class)
    fun bozulanSifreReddedilir() {
        val cipher = KeystoreLoginCipher()
        val sealed = cipher.encrypt("değişmemeli")
        val tampered = sealed.dropLast(4) + if (sealed.endsWith("AAAA")) "BBBB" else "AAAA"
        cipher.decrypt(tampered)
    }
}
