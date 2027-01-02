package com.gtarayici.browser.autofill

import com.gtarayici.browser.data.FormDao
import com.gtarayici.browser.data.FormRow
import com.gtarayici.browser.passwords.LoginCipher
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormStoreTest {
    private class FakeDao : FormDao {
        val rows = MutableStateFlow<Map<String, FormRow>>(emptyMap())
        private fun list(profileId: String, kind: String, all: Map<String, FormRow>) =
            all.values.filter { it.profileId == profileId && it.kind == kind }.sortedByDescending { it.timeLastUsed }
        override fun all(profileId: String, kind: String) = rows.map { list(profileId, kind, it) }
        override suspend fun allOnce(profileId: String, kind: String) = list(profileId, kind, rows.value)
        override suspend fun everything() = rows.value.values.toList()
        override suspend fun get(guid: String) = rows.value[guid]
        override suspend fun upsert(row: FormRow) { rows.value += row.guid to row }
        override suspend fun reseal(guid: String, old: String, data: String) {
            rows.value[guid]?.takeIf { it.data == old }?.let { rows.value += guid to it.copy(data = data) }
        }
        override suspend fun delete(guid: String) { rows.value -= guid }
        override suspend fun clear(profileId: String) { rows.value = rows.value.filterValues { it.profileId != profileId } }
    }

    private val cipher = object : LoginCipher {
        override fun encrypt(text: String) = "x" + text.reversed()
        override fun decrypt(text: String) = text.drop(1).reversed()
    }
    private val dao = FakeDao()
    private var profile = "a"
    private var now = 1L
    private val store = FormStore({ dao }, cipher, { profile }) { now++ }
    private val card = SavedCard(holder = "Ada Örnek", number = "4111111111111111", month = 7, year = 2030)

    @Test
    fun `kart sifreli ve profile ozel saklanir`() = runBlocking {
        store.save(card)
        assertFalse(dao.rows.value.values.single().data.contains("4111111111111111"))
        assertEquals("4111111111111111", store.cards().single().number)
        profile = "b"
        assertTrue(store.cards().isEmpty())
    }

    @Test
    fun `duzenleme yeni kayit acmaz, silinen geri gelir, kullanilan one gecer`() = runBlocking {
        store.save(card)
        store.save(SavedCard(holder = "İki", number = "5555555555554444"))
        val first = store.knownCard("4111111111111111")!!
        store.save(first.copy(year = 2031))
        assertEquals(2, store.cards().size)
        store.used(first.guid)
        assertEquals(2031, store.cards().first().year)
        val row = store.delete(first.guid)
        assertNotNull(row)
        assertEquals(1, store.cards().size)
        store.restore(row!!)
        assertEquals(2, store.cards().size)
    }

    @Test
    fun `yedekten ayni kayit ikinci kez eklenmez`() = runBlocking {
        store.save(card)
        store.save(SavedAddress(name = "Ada", street = "Çiçek Sok. 5"))
        val backup = store.exportAll()
        assertEquals(2, backup.size)
        assertTrue(backup.none { store.import(it) })
        profile = "b"
        assertTrue(backup.all { store.import(it.copy(guid = "", profileId = "b")) })
        assertFalse(store.import(backup.first().copy(kind = "bozuk")))
    }

    @Test
    fun `kart numarasi`() {
        assertTrue(CardNumbers.valid("4111 1111 1111 1111"))
        assertFalse(CardNumbers.valid("4111 1111 1111 1112"))
        assertFalse(CardNumbers.valid("123"))
        assertEquals("Troy", CardNumbers.network("9792030000000000"))
        assertEquals("Visa", CardNumbers.network("4111"))
        assertEquals("Mastercard", CardNumbers.network("5555"))
        assertEquals("4111 1111", CardNumbers.grouped("41111111"))
        assertEquals("•••• 1111", card.masked)
    }

    @Test
    fun `son kullanma tarihi`() {
        listOf("7/30", "07/2030", "0730", "072030").forEach { assertEquals(it, 7 to 2030, CardNumbers.expiry(it)) }
        assertNull(CardNumbers.expiry("13/30"))
        assertNull(CardNumbers.expiry("7"))
        assertEquals("07/30", card.expiry)
        assertFalse(card.expired(LocalDate.of(2030, 7, 31)))
        assertTrue(card.expired(LocalDate.of(2030, 8, 1)))
    }

    @Test
    fun `adres`() {
        val address = SavedAddress(name = "Ada Örnek", street = "Çiçek Sok. 5\nDaire 2", city = "Kadıköy", region = "İstanbul", postalCode = "34000")
        assertEquals(address, SavedAddress.parse("", address.toJson()))
        assertTrue(address.sameAs(address.copy(name = "ADA örnek", street = "çiçek sok 5 daire 2")))
        assertFalse(address.sameAs(address.copy(street = "Başka Sok. 1")))
        assertEquals("Çiçek Sok. 5 Daire 2, Kadıköy, İstanbul", address.summary)
        assertTrue(SavedAddress().isEmpty)
    }

    @Test
    fun `gecis anahtari saklanir, yedekten ve esitlemeden ikinci kez eklenmez`() = runBlocking {
        val key = com.gtarayici.browser.passkeys.Passkey("", "kimlik", "ornek.com", "Örnek", "dXNlcg", "ayse", "Ayşe", "gizli")
        store.save(key)
        assertFalse(dao.rows.value.values.single().data.contains("gizli"))
        val saved = store.passkeys().single()
        assertEquals(key, saved.copy(guid = ""))
        val row = store.exportAll().single()
        assertFalse(store.import(row))
        store.syncUpsert(row.copy(guid = "baska-cihaz", data = key.copy(userName = "yeni").toJson(), timeLastUsed = 99))
        assertEquals(saved.copy(userName = "yeni"), store.passkeys().single())
        store.syncUpsert(row.copy(guid = "ikinci", data = key.copy(credentialId = "k2").toJson()))
        assertEquals(2, store.passkeys().size)
        store.syncUpsert(row.copy(guid = "bozuk", kind = "bilinmeyen"))
        assertEquals(2, dao.rows.value.size)
    }
}
