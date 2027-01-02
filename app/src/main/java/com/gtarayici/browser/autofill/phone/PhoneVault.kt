package com.gtarayici.browser.autofill.phone

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.data.MIGRATION_SQL
import com.gtarayici.browser.passwords.AppLinks
import com.gtarayici.browser.passwords.DataKeyCipher
import com.gtarayici.browser.passwords.PasswordStore

/**
 * Doldurma sürecinin kayıtlara erişimi. Tarayıcı ayrı süreçte çalıştığı için ayarlar her okunuşta diskteki son hâliyle alınır.
 * Veritabanını yeni sürüme yalnızca tarayıcı geçirir: güncellemeden sonra tarayıcı bir kez açılana dek öneri verilmez.
 */
class PhoneVault(context: Context) {
    private val app = context.applicationContext
    private var database: AppDatabase? = null

    private val cipher by lazy { DataKeyCipher.of(app) }
    val passwords by lazy { PasswordStore(app, requireNotNull(database).logins(), cipher, ::activeProfile) }
    val forms by lazy { FormStore({ requireNotNull(database).forms() }, cipher, ::activeProfile) }

    /** Arka planda çağrılır. */
    fun open(): Boolean {
        if (database != null) return true
        val file = app.getDatabasePath(AppDatabase.FILE)
        if (!file.exists()) return false
        val version = runCatching { SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version } }.getOrDefault(0)
        if (version != MIGRATION_SQL.keys.max() + 1) return false
        database = AppDatabase.create(app)
        return true
    }

    @Suppress("DEPRECATION")
    private fun fresh(name: String) = app.getSharedPreferences(name, Context.MODE_MULTI_PROCESS)

    private fun activeProfile() = fresh("gtarayici_profiles").getString("active_profile", null) ?: DEFAULT_PROFILE_ID

    private fun setting(key: String) = fresh("gtarayici_settings").getBoolean(key, true)
    val saves get() = setting("save_passwords")
    val addresses get() = setting("autofill_addresses")
    val cards get() = setting("autofill_cards")

    val links = AppLinks(app)

    /** Kullanıcının bu uygulama için seçtiği kayıtlar. */
    fun linked(target: FillTarget): Set<String> = if (target.linkable) links.linked(target.packageName, target.signer) else emptySet()

    fun link(target: FillTarget, guid: String) {
        if (target.linkable) links.link(target.packageName, guid, target.signer)
    }

    /** Uygulama bir sitenin kaydını kullanıyorsa aynı hesabın parolası orada güncellenir, ikinci kayıt açılmaz. */
    suspend fun save(target: FillTarget, username: String, password: String) {
        val matches = TargetRules.matches(target, passwords.all(), linked(target))
        // Kullanıcı adı okunamadıysa ancak tek hesap varken onun parolası olduğu bilinir.
        val known = if (username.isEmpty()) matches.singleOrNull() else matches.firstOrNull { it.username == username }
        if (known != null) passwords.edit(known.guid, known.username, password)
        val guid = known?.guid ?: passwords.add(target.origin, username, password)
        guid?.let { link(target, it) }
    }

    fun target(screen: Screen): FillTarget = target(screen.packageName, screen.site, screen.scheme)

    fun target(name: String, site: String = "", scheme: String = ""): FillTarget {
        val store = links.fromStore(name)
        return FillTarget(name, links.label(name), links.signer(name), site, scheme, trusted = store && name in TargetRules.BROWSERS, fromStore = store, sites = links.verifiedSites(name))
    }
}
