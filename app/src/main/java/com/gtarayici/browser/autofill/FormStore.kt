package com.gtarayici.browser.autofill

import com.gtarayici.browser.data.FormDao
import com.gtarayici.browser.data.FormRow
import com.gtarayici.browser.passkeys.Passkey
import com.gtarayici.browser.passwords.LoginCipher
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Formlara doldurulan adres ve kartlar ile geçiş anahtarları. Parolalar gibi profile özeldir ve diskte yalnızca Android anahtar deposundaki
 * anahtarla şifrelenmiş durur. Çözülemeyen kayıt (ör. anahtarı yitmiş) atlanır.
 */
class FormStore(
    private val dao: () -> FormDao,
    private val cipher: LoginCipher,
    private val activeProfileId: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun addresses(profileId: String): Flow<List<SavedAddress>> =
        dao().all(profileId, ADDRESS).map { rows -> rows.mapNotNull(::address) }.flowOn(Dispatchers.Default)

    fun cards(profileId: String): Flow<List<SavedCard>> =
        dao().all(profileId, CARD).map { rows -> rows.mapNotNull(::card) }.flowOn(Dispatchers.Default)

    fun passkeys(profileId: String): Flow<List<Passkey>> =
        dao().all(profileId, PASSKEY).map { rows -> rows.mapNotNull(::passkey) }.flowOn(Dispatchers.Default)

    suspend fun passkeys(): List<Passkey> = io { dao().allOnce(activeProfileId(), PASSKEY).mapNotNull(::passkey) }

    suspend fun addresses(): List<SavedAddress> = io { dao().allOnce(activeProfileId(), ADDRESS).mapNotNull(::address) }

    suspend fun cards(): List<SavedCard> = io { dao().allOnce(activeProfileId(), CARD).mapNotNull(::card) }

    /** Aynı adres zaten varsa onun kimliği. */
    suspend fun knownAddress(address: SavedAddress): SavedAddress? = addresses().firstOrNull { it.sameAs(address) }

    suspend fun knownCard(number: String): SavedCard? = cards().firstOrNull { it.number == number }

    suspend fun save(address: SavedAddress) = write(address.guid, ADDRESS, address.toJson())

    suspend fun save(card: SavedCard) = write(card.guid, CARD, card.toJson())

    suspend fun save(key: Passkey) = write(key.guid, PASSKEY, key.toJson())

    private suspend fun write(guid: String, kind: String, data: String) = io {
        val existing = guid.takeIf { it.isNotEmpty() }?.let { dao().get(it) }
        val now = clock()
        dao().upsert(
            existing?.copy(data = cipher.encrypt(data), timeLastUsed = now)
                ?: FormRow(UUID.randomUUID().toString(), activeProfileId(), kind, cipher.encrypt(data), 0, now, now),
        )
    }

    /** Doldurulan kayıt: en son kullanılan listede öne geçer. */
    suspend fun used(guid: String) = io {
        dao().get(guid)?.let { dao().upsert(it.copy(timesUsed = it.timesUsed + 1, timeLastUsed = clock())) } ?: Unit
    }

    /** Siler ve "Geri al" için silinen satırı döner. */
    suspend fun delete(guid: String): FormRow? = io { dao().get(guid)?.also { dao().delete(guid) } }

    suspend fun restore(row: FormRow) = io { dao().upsert(row) }

    /** Yedek için şifresi çözülmüş kayıtlar (yedek ayrıca parolayla şifrelenir). */
    suspend fun exportAll(): List<FormRow> = io { dao().everything().mapNotNull { row -> open(row)?.let { row.copy(data = it) } } }

    /** Yedekten gelen kayıt; aynısı varsa atlanır. */
    suspend fun import(row: FormRow): Boolean = io {
        if (row.kind !in KINDS) return@io false
        val same = dao().allOnce(row.profileId, row.kind).any { existing ->
            val data = open(existing) ?: return@any false
            same(row.kind, data, row.data)
        }
        if (same) return@io false
        dao().upsert(row.copy(guid = UUID.randomUUID().toString(), data = cipher.encrypt(row.data)))
        true
    }

    /** Eşitlemeyle gelen kayıt: [guid] ya da aynı içerikli kayıt varsa onun yerine yazılır. */
    suspend fun syncUpsert(row: FormRow) = io {
        if (row.kind !in KINDS) return@io
        val existing = dao().get(row.guid) ?: dao().allOnce(row.profileId, row.kind).firstOrNull { old -> open(old)?.let { same(row.kind, it, row.data) } == true }
        dao().upsert(row.copy(guid = existing?.guid ?: row.guid, data = cipher.encrypt(row.data), timesUsed = existing?.timesUsed ?: 0))
    }

    private fun same(kind: String, a: String, b: String) = runCatching {
        when (kind) {
            CARD -> SavedCard.parse("", a).number == SavedCard.parse("", b).number
            PASSKEY -> Passkey.parse("", a).credentialId == Passkey.parse("", b).credentialId
            else -> SavedAddress.parse("", a).sameAs(SavedAddress.parse("", b))
        }
    }.getOrDefault(false)

    /** Eski biçimdeki kayıtları hızlı biçime geçirir (bkz. passwords/DataKeyCipher). */
    suspend fun upgrade() = io {
        dao().everything().filter { cipher.isOld(it.data) }.forEach { row -> open(row)?.let { dao().reseal(row.guid, row.data, cipher.encrypt(it)) } }
    }

    private fun open(row: FormRow): String? = runCatching { cipher.decrypt(row.data) }.getOrNull()
    private fun address(row: FormRow) = runCatching { SavedAddress.parse(row.guid, cipher.decrypt(row.data)) }.getOrNull()
    private fun card(row: FormRow) = runCatching { SavedCard.parse(row.guid, cipher.decrypt(row.data)) }.getOrNull()

    private fun passkey(row: FormRow) = runCatching { Passkey.parse(row.guid, cipher.decrypt(row.data)) }.getOrNull()

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        const val ADDRESS = "address"
        const val CARD = "card"
        const val PASSKEY = "passkey"
        private val KINDS = setOf(ADDRESS, CARD, PASSKEY)
    }
}
