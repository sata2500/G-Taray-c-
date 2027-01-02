package com.gtarayici.browser.sync

import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.Bookmark
import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.data.FormRow
import com.gtarayici.browser.data.HistoryEntry
import com.gtarayici.browser.data.LoginRow
import com.gtarayici.browser.data.Profile
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.PasswordStore
import org.json.JSONObject

/** Varsayılan profilin dışındaki profiller (ad, renk, kilit). Profiller eşitlemeyle silinmez. */
class ProfileSyncCollection(private val db: AppDatabase) : SyncCollection {
    override val name = SyncEngine.PROFILES
    override val syncsDeletes = false

    override suspend fun snapshot() = db.profiles().list().filter { it.id != DEFAULT_PROFILE_ID }.map { p ->
        SyncItem(p.id, JSONObject().put("n", p.name).put("c", p.colorIndex).put("l", p.locked).put("t", p.createdAt), 0)
    }

    override suspend fun apply(item: SyncItem): Boolean {
        if (item.key == DEFAULT_PROFILE_ID) return true
        val existing = db.profiles().list().firstOrNull { it.id == item.key }
        val b = item.body
        db.profiles().upsert(
            Profile(
                id = item.key,
                name = b.optString("n"),
                colorIndex = b.optInt("c"),
                contextId = existing?.contextId ?: "gtarayici-profile-${item.key}",
                locked = b.optBoolean("l"),
                createdAt = b.optLong("t", existing?.createdAt ?: System.currentTimeMillis()),
            ),
        )
        return true
    }

    override suspend fun remove(key: String) = Unit
}

/** Kayıtların ait olduğu profil bu cihazda var mı (yoksa kayıt bir sonraki eşitlemeye kalır). */
private class KnownProfiles(private val db: AppDatabase) {
    private var ids: Set<String>? = null

    suspend fun has(id: String): Boolean {
        if (id == DEFAULT_PROFILE_ID) return true
        if (ids?.contains(id) == true) return true
        ids = db.profiles().list().map { it.id }.toSet()
        return id in ids!!
    }
}

private fun key(vararg parts: String) = parts.joinToString("\n")

class BookmarkSyncCollection(private val db: AppDatabase) : SyncCollection {
    override val name = SyncEngine.BOOKMARKS
    private val profiles = KnownProfiles(db)

    override suspend fun snapshot() = db.bookmarks().everything().map { b ->
        SyncItem(key(b.profileId, b.url), JSONObject().put("t", b.title).put("f", b.folder).put("c", b.createdAt), b.createdAt)
    }

    override suspend fun apply(item: SyncItem): Boolean {
        val (profileId, url) = split(item.key) ?: return true
        if (!profiles.has(profileId)) return false
        val existing = db.bookmarks().find(profileId, url)
        val b = item.body
        db.bookmarks().upsert(
            Bookmark(
                id = existing?.id ?: 0,
                profileId = profileId,
                url = url,
                title = b.optString("t"),
                createdAt = b.optLong("c"),
                folder = b.optString("f"),
            ),
        )
        return true
    }

    override suspend fun remove(key: String) {
        split(key)?.let { (profileId, url) -> db.bookmarks().deleteByUrl(profileId, url) }
    }
}

class HistorySyncCollection(private val db: AppDatabase) : SyncCollection {
    override val name = SyncEngine.HISTORY
    private val profiles = KnownProfiles(db)

    override suspend fun snapshot() = db.history().everything().map { h ->
        SyncItem(key(h.profileId, h.url), JSONObject().put("t", h.title).put("v", h.lastVisited).put("n", h.visitCount), h.lastVisited)
    }

    override suspend fun apply(item: SyncItem): Boolean {
        val (profileId, url) = split(item.key) ?: return true
        if (!profiles.has(profileId)) return false
        val b = item.body
        db.history().upsert(HistoryEntry(profileId, url, b.optString("t"), b.optLong("v"), b.optInt("n", 1)))
        return true
    }

    override suspend fun remove(key: String) {
        split(key)?.let { (profileId, url) -> db.history().delete(profileId, url) }
    }
}

/**
 * Kayıtlı parolalar. Bu cihazda parolalar anahtar deposuyla şifreli durur; eşitleme için çözülür ve sunucuya
 * eşitleme anahtarıyla yeniden şifrelenerek gider. Hesap anahtarı: profil + site + kullanıcı adı.
 */
class LoginSyncCollection(private val db: AppDatabase, private val passwords: PasswordStore) : SyncCollection {
    override val name = SyncEngine.LOGINS
    private val profiles = KnownProfiles(db)
    private val rows = HashMap<String, LoginRow>()

    override suspend fun snapshot(): List<SyncItem> {
        rows.clear()
        return passwords.exportAll().map { (row, plain) ->
            val k = key(row.profileId, LoginMatching.normalizeOrigin(row.origin), plain.username)
            rows[k] = row
            SyncItem(
                k,
                JSONObject()
                    .put("o", row.origin)
                    .put("fa", row.formActionOrigin ?: "")
                    .put("r", row.httpRealm ?: "")
                    .put("uf", row.usernameField)
                    .put("pf", row.passwordField)
                    .put("u", plain.username)
                    .put("pw", plain.password)
                    .put("tc", row.timeCreated)
                    .put("tp", row.timePasswordChanged),
                row.timePasswordChanged,
            )
        }
    }

    override suspend fun apply(item: SyncItem): Boolean {
        val profileId = item.key.substringBefore('\n')
        if (!profiles.has(profileId)) return false
        val b = item.body
        val origin = b.optString("o")
        val password = b.optString("pw")
        if (origin.isEmpty() || password.isEmpty()) return true
        val template = LoginRow(
            guid = "",
            profileId = profileId,
            origin = origin,
            host = LoginMatching.hostOf(origin),
            formActionOrigin = b.optString("fa").ifEmpty { null },
            httpRealm = b.optString("r").ifEmpty { null },
            usernameField = b.optString("uf"),
            passwordField = b.optString("pf"),
            username = "",
            password = "",
            timesUsed = 0,
            timeCreated = b.optLong("tc"),
            timeLastUsed = b.optLong("tc"),
            timePasswordChanged = b.optLong("tp"),
        )
        rows[item.key] = passwords.syncUpsert(rows[item.key], template, b.optString("u"), password)
        return true
    }

    override suspend fun remove(key: String) {
        rows.remove(key)?.let { passwords.delete(it.guid) }
    }
}

/**
 * Adresler, kartlar ve geçiş anahtarları. Kart numarası ve geçiş anahtarı her cihazda aynı kaydı gösterir; adresin böyle bir
 * kimliği olmadığı için ilk kaydedildiği cihazdaki kimliği kullanılır.
 */
class FormSyncCollection(private val db: AppDatabase, private val forms: FormStore) : SyncCollection {
    override val name = SyncEngine.FORMS
    private val profiles = KnownProfiles(db)
    private val guids = HashMap<String, String>()

    override suspend fun snapshot(): List<SyncItem> {
        guids.clear()
        return forms.exportAll().mapNotNull { row ->
            val data = runCatching { JSONObject(row.data) }.getOrNull() ?: return@mapNotNull null
            val identity = when (row.kind) {
                FormStore.CARD -> data.optString("number")
                FormStore.PASSKEY -> data.optString("id")
                else -> row.guid
            }
            val k = key(row.profileId, row.kind, identity)
            guids[k] = row.guid
            SyncItem(k, JSONObject().put("d", data).put("c", row.timeCreated), row.timeLastUsed)
        }
    }

    override suspend fun apply(item: SyncItem): Boolean {
        val parts = item.key.split('\n')
        if (parts.size != 3) return true
        val (profileId, kind, identity) = parts
        if (!profiles.has(profileId)) return false
        val data = item.body.optJSONObject("d") ?: return true
        val guid = guids.getOrPut(item.key) { if (kind == FormStore.ADDRESS) identity else java.util.UUID.randomUUID().toString() }
        forms.syncUpsert(FormRow(guid, profileId, kind, data.toString(), 0, item.body.optLong("c"), item.modified))
        return true
    }

    override suspend fun remove(key: String) {
        guids.remove(key)?.let { forms.delete(it) }
    }
}

private fun split(key: String): Pair<String, String>? {
    val i = key.indexOf('\n')
    return if (i <= 0 || i == key.length - 1) null else key.substring(0, i) to key.substring(i + 1)
}
