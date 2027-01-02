package com.gtarayici.browser.passwords

import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.data.LoginDao
import com.gtarayici.browser.data.LoginRow
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.Login
import mozilla.components.concept.storage.LoginEntry

/** Ekranda gösterilen, şifresi çözülmüş kayıt. */
data class SavedLogin(
    val guid: String,
    val origin: String,
    val username: String,
    val password: String,
    val timesUsed: Long,
    val timeLastUsed: Long,
    val timePasswordChanged: Long,
) {
    val host: String get() = LoginMatching.displayHost(origin)
}

/**
 * Kayıtlı parolalar. Her profilin parolaları ayrıdır; motor hangi sekmenin sorduğunu söylemediği için etkin
 * profilinkiler kullanılır. Parolalar diskte yalnızca şifreli durur.
 */
class PasswordStore(
    context: Context,
    private val dao: LoginDao,
    private val cipher: LoginCipher,
    private val activeProfileId: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences("gtarayici_logins", Context.MODE_PRIVATE)
    private val upgrading = Mutex()
    private val _upgrade = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Eski kayıtlar hızlı biçime geçirilirken (biten, toplam); iş yoksa null. */
    val upgradeProgress: StateFlow<Pair<Int, Int>?> = _upgrade.asStateFlow()

    private val _neverSaveVersion = MutableStateFlow(0)

    /** İstisna listesi değiştikçe artar; ekran [neverSave] listesini yeniden okur. */
    val neverSaveVersion: StateFlow<Int> = _neverSaveVersion.asStateFlow()

    /** Parola kaydedilmesi istenmeyen siteler (etkin profil). */
    fun neverSave(): Set<String> = prefs.getStringSet(neverKey(), null).orEmpty().toSet()

    /** Eski biçimdeki kayıtlar [upgrade] ilerledikçe eklenir; liste onları beklemez. */
    fun logins(profileId: String): Flow<List<SavedLogin>> =
        dao.all(profileId).conflate().map { rows -> rows.filterNot(::isOld).mapNotNull(::open) }.flowOn(Dispatchers.Default)

    /** Etkin profilin bütün kayıtları (telefon genelinde doldurma ve parola denetimi). */
    suspend fun all(): List<SavedLogin> = io { dao.allOnce(activeProfileId()).mapNotNull(::open) }

    /** Hemen okunabilen kayıtlar: Android doldurma hizmetini birkaç saniyeden fazla beklemez. */
    suspend fun ready(): List<SavedLogin> = io { dao.allOnce(activeProfileId()).filterNot(::isOld).mapNotNull(::open) }

    /**
     * 0.68 ve öncesinin kayıtları tek tek güvenlik çipinde açılıp veri anahtarıyla yeniden şifrelenir. Bir kez yapılır; yarıda
     * kalırsa kaldığı yerden sürer. Açılamayan kayda dokunulmaz.
     */
    suspend fun upgrade() = upgrading.withLock {
        io {
            val old = dao.everything().filter(::isOld)
            try {
                old.forEachIndexed { index, row ->
                    _upgrade.value = index to old.size
                    open(row)?.let { dao.reseal(row.guid, row.username, row.password, cipher.encrypt(it.username), cipher.encrypt(it.password)) }
                }
            } finally {
                _upgrade.value = null
            }
        }
    }

    private fun isOld(row: LoginRow) = cipher.isOld(row.username) || cipher.isOld(row.password)

    /** Motorun sorduğu alan adına ait kayıtlar. */
    suspend fun forDomain(domain: String): List<Login> = io {
        dao.allOnce(activeProfileId())
            .filter { LoginMatching.belongsTo(it.host, domain) && !LoginMatching.isApp(it.origin) }
            .mapNotNull { row -> open(row)?.let { row.toLogin(it) } }
    }

    /** Kaydedilecek giriş mevcut bir kaydı mı güncelliyor (aynı site + aynı kullanıcı adı)? */
    suspend fun findLoginToUpdate(entry: LoginEntry): Login? = io {
        dao.allOnce(activeProfileId())
            .filter { it.host == LoginMatching.hostOf(entry.origin) }
            .mapNotNull { row -> open(row)?.let { row to it } }
            .firstOrNull { (_, login) -> LoginMatching.sameAccount(login.origin, login.username, entry.origin, entry.username) }
            ?.let { (row, login) -> row.toLogin(login) }
    }

    /** Aynı hesap varsa parolası güncellenir, yoksa eklenir. Yazılan kaydın kimliğini döner. */
    suspend fun save(entry: LoginEntry, guid: String? = null): String? = io {
        if (entry.password.isEmpty()) return@io null
        val profile = activeProfileId()
        val now = clock()
        val existing = guid?.let { dao.get(it) }
            ?: dao.allOnce(profile).filter { it.host == LoginMatching.hostOf(entry.origin) }.firstOrNull { row ->
                open(row)?.let { LoginMatching.sameAccount(it.origin, it.username, entry.origin, entry.username) } == true
            }
        val previous = existing?.let(::open)
        val id = existing?.guid ?: UUID.randomUUID().toString()
        dao.upsert(
            LoginRow(
                guid = id,
                profileId = existing?.profileId ?: profile,
                origin = entry.origin,
                host = LoginMatching.hostOf(entry.origin),
                formActionOrigin = entry.formActionOrigin ?: existing?.formActionOrigin,
                httpRealm = entry.httpRealm ?: existing?.httpRealm,
                usernameField = entry.usernameField.ifEmpty { existing?.usernameField.orEmpty() },
                passwordField = entry.passwordField.ifEmpty { existing?.passwordField.orEmpty() },
                username = cipher.encrypt(entry.username),
                password = cipher.encrypt(entry.password),
                timesUsed = existing?.timesUsed ?: 0,
                timeCreated = existing?.timeCreated ?: now,
                timeLastUsed = existing?.timeLastUsed ?: now,
                timePasswordChanged = if (existing != null && previous?.password == entry.password) existing.timePasswordChanged else now,
            ),
        )
        id
    }

    /** Elle düzenleme (parola ekranı). */
    suspend fun edit(guid: String, username: String, password: String) = io {
        val row = dao.get(guid) ?: return@io
        val previous = open(row)
        dao.upsert(
            row.copy(
                username = cipher.encrypt(username),
                password = cipher.encrypt(password),
                timePasswordChanged = if (previous?.password == password) row.timePasswordChanged else clock(),
            ),
        )
    }

    /** Elle ekleme (parola ekranı). */
    suspend fun add(origin: String, username: String, password: String): String? =
        save(LoginEntry(origin = origin, formActionOrigin = origin, httpRealm = null, usernameField = "", passwordField = "", username = username, password = password))

    /** Yedek için tüm profillerin kayıtları, şifresi çözülmüş olarak (yedek ayrıca parolayla şifrelenir). */
    suspend fun exportAll(): List<Pair<LoginRow, SavedLogin>> = io {
        dao.everything().mapNotNull { row -> open(row)?.let { row to it } }
    }

    /** Başka uygulamadan alınan parolalar. Aynı hesap varsa atlanır: telefondaki kaydın üzerine eski parola yazılmaz. */
    suspend fun addAll(entries: List<PasswordCsv.Entry>): Int {
        val now = clock()
        val profile = activeProfileId()
        return import(
            entries.map { entry ->
                val row = LoginRow(
                    guid = "", profileId = profile, origin = entry.origin, host = LoginMatching.hostOf(entry.origin), formActionOrigin = entry.origin, httpRealm = null,
                    usernameField = "", passwordField = "", username = "", password = "", timesUsed = 0, timeCreated = now, timeLastUsed = now, timePasswordChanged = now,
                )
                Triple(row, entry.username, entry.password)
            },
        )
    }

    /** (kayıt, kullanıcı adı, parola) üçlülerini bir kerede ekler; aynı profilde aynı hesap varsa atlar. Eklenen sayısını döner. */
    suspend fun import(items: List<Triple<LoginRow, String, String>>): Int = io {
        fun account(profile: String, origin: String, user: String) = Triple(profile, LoginMatching.normalizeOrigin(origin), user)
        val known = dao.everything().mapNotNullTo(HashSet()) { row -> open(row)?.let { account(row.profileId, it.origin, it.username) } }
        val fresh = items.filter { (row, user, password) -> password.isNotEmpty() && known.add(account(row.profileId, row.origin, user)) }
            .map { (row, user, password) -> row.copy(guid = UUID.randomUUID().toString(), username = cipher.encrypt(user), password = cipher.encrypt(password)) }
        dao.upsertAll(fresh)
        fresh.size
    }

    /**
     * Eşitlemeden gelen kayıt: [existing] aynı hesabın bu cihazdaki kaydıdır (yoksa yeni eklenir). Kullanım sayıları
     * cihaza özeldir ve korunur. Yazılan satırı döner.
     */
    suspend fun syncUpsert(existing: LoginRow?, template: LoginRow, username: String, password: String): LoginRow = io {
        val row = template.copy(
            guid = existing?.guid ?: UUID.randomUUID().toString(),
            username = cipher.encrypt(username),
            password = cipher.encrypt(password),
            timesUsed = existing?.timesUsed ?: 0,
            timeLastUsed = existing?.timeLastUsed ?: template.timeLastUsed,
        )
        dao.upsert(row)
        row
    }

    suspend fun touch(guid: String) = io {
        val row = dao.get(guid) ?: return@io
        dao.upsert(row.copy(timesUsed = row.timesUsed + 1, timeLastUsed = clock()))
    }

    suspend fun delete(guid: String): LoginRow? = io { dao.get(guid)?.also { dao.delete(guid) } }

    /** "Geri al" için silinen kaydı aynen geri koyar. */
    suspend fun restore(row: LoginRow) = io { dao.upsert(row) }

    fun isNeverSave(origin: String): Boolean = LoginMatching.normalizeOrigin(origin) in neverSave()

    fun addNeverSave(origin: String) = updateNeverSave { it + LoginMatching.normalizeOrigin(origin) }

    fun removeNeverSave(origin: String) = updateNeverSave { it - origin }

    private fun updateNeverSave(change: (Set<String>) -> Set<String>) {
        prefs.edit { putStringSet(neverKey(), change(neverSave())) }
        _neverSaveVersion.value++
    }

    private fun neverKey() = "never_save:${activeProfileId()}"

    /** Şifresi çözülemeyen kayıt (ör. anahtar silinmiş) gösterilmez; uygulamayı çökertmez. */
    private fun open(row: LoginRow): SavedLogin? = runCatching {
        SavedLogin(
            guid = row.guid,
            origin = row.origin,
            username = cipher.decrypt(row.username),
            password = cipher.decrypt(row.password),
            timesUsed = row.timesUsed,
            timeLastUsed = row.timeLastUsed,
            timePasswordChanged = row.timePasswordChanged,
        )
    }.getOrNull()

    private fun LoginRow.toLogin(plain: SavedLogin) = Login(
        guid = guid,
        username = plain.username,
        password = plain.password,
        origin = origin,
        formActionOrigin = formActionOrigin,
        httpRealm = httpRealm,
        usernameField = usernameField,
        passwordField = passwordField,
        timesUsed = timesUsed,
        timeCreated = timeCreated,
        timeLastUsed = timeLastUsed,
        timePasswordChanged = timePasswordChanged,
    )

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}
