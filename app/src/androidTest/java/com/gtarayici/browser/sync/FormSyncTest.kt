package com.gtarayici.browser.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.autofill.SavedAddress
import com.gtarayici.browser.autofill.SavedCard
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.passkeys.Passkey
import com.gtarayici.browser.passwords.LoginCipher
import com.gtarayici.browser.passwords.PasswordStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Parolalar, kartlar, adresler ve geçiş anahtarları iki telefon arasında gerçek veritabanıyla eşitlenir. */
@RunWith(AndroidJUnit4::class)
class FormSyncTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private class Server : SyncTransport {
        val records = ArrayList<RemoteRecord>()
        override suspend fun pull(since: Long) = RemotePage(records.filter { it.seq > since }, false, records.maxOfOrNull { it.seq } ?: 0)
        override suspend fun push(records: List<OutgoingRecord>): Long {
            records.forEach { r -> this.records += RemoteRecord(r.collection, r.id, r.data, (this.records.maxOfOrNull { it.seq } ?: 0) + 1) }
            return this.records.size.toLong()
        }
    }

    private inner class Phone(private val server: Server, keys: SyncKeys) {
        private val cipher = object : LoginCipher {
            override fun encrypt(text: String) = "x" + text.reversed()
            override fun decrypt(text: String) = text.drop(1).reversed()
        }
        private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val forms = FormStore({ db.forms() }, cipher, { DEFAULT_PROFILE_ID })
        val passwords = PasswordStore(context, db.logins(), cipher, { DEFAULT_PROFILE_ID })
        private val state = SyncState(account = "a")
        private val engine = SyncEngine(SyncCrypto(keys), server)
        suspend fun sync() = engine.sync(listOf(LoginSyncCollection(db, passwords), FormSyncCollection(db, forms)), state)
    }

    @Test
    fun everythingReachesTheNewPhone() = runBlocking {
        val server = Server()
        val keys = SyncKey.generate().derive()
        val old = Phone(server, keys)
        val new = Phone(server, keys)
        old.passwords.save(mozilla.components.concept.storage.LoginEntry(origin = "https://ornek.com", formActionOrigin = "https://ornek.com", username = "ayse", password = "gizli-parola"))
        old.forms.save(SavedCard(holder = "Ada", number = "4111111111111111", month = 7, year = 2030))
        old.forms.save(SavedAddress(name = "Ada", street = "Çiçek Sok. 5"))
        old.forms.save(Passkey("", "kimlik", "ornek.com", "Örnek", "dXNlcg", "ayse", "Ayşe", "ozel-anahtar"))
        new.forms.save(SavedCard(holder = "Ada", number = "4111111111111111", month = 7, year = 2030))
        old.sync()
        assertEquals(4, server.records.size)
        assertFalse(server.records.any { "4111" in it.data || "ornek" in it.data || "ozel" in it.data })
        new.sync()
        assertEquals("gizli-parola", new.passwords.all().single().password)
        assertEquals("4111111111111111", new.forms.cards().single().number)
        assertEquals("Çiçek Sok. 5", new.forms.addresses().single().street)
        assertEquals("ozel-anahtar", new.forms.passkeys().single().privateKey)
        // İkinci eşitlemede gidip gelen bir şey kalmaz.
        old.sync()
        new.sync()
        assertEquals(0, old.sync().let { it.received + it.sent })
        assertEquals(0, new.sync().let { it.received + it.sent })
        // Yeni telefonda değişen ve silinen, eskisine de geçer.
        new.forms.save(new.forms.cards().single().copy(year = 2033))
        new.forms.delete(new.forms.passkeys().single().guid)
        new.sync()
        old.sync()
        assertEquals(2033, old.forms.cards().single().year)
        assertTrue(old.forms.passkeys().isEmpty())
        assertEquals(1, old.forms.addresses().size)
    }
}
