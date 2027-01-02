package com.gtarayici.browser.autofill.phone

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.core.content.edit
import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.data.MIGRATION_SQL
import com.gtarayici.browser.passwords.DataKeyCipher
import com.gtarayici.browser.passwords.PasswordStore
import java.security.MessageDigest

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

    /** Kullanıcının bu uygulama için daha önce seçtiği kayıtlar. */
    fun linked(target: FillTarget): Set<String> =
        if (target.linkable) fresh(LINKS).getStringSet(target.linkKey, null).orEmpty().toSet() else emptySet()

    fun link(target: FillTarget, guid: String) {
        if (target.linkable) fresh(LINKS).edit { putStringSet(target.linkKey, linked(target) + guid) }
    }

    fun target(screen: Screen): FillTarget {
        val name = screen.packageName
        val packages = app.packageManager
        val label = runCatching { packages.getApplicationLabel(packages.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)
        return FillTarget(name, label, signer(name), screen.site, screen.scheme, trusted = name in TargetRules.BROWSERS && fromStore(name))
    }

    private fun signer(name: String): String = runCatching {
        val info = app.packageManager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return ""
        val certificates = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory.take(1).toTypedArray()
        MessageDigest.getInstance("SHA-256").digest(certificates.first().toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    /** Telefonla gelen ya da uygulama mağazasından kurulan. Dosyadan kurulmuş "Chrome" sahte olabilir; ona güvenilmez. */
    private fun fromStore(name: String): Boolean = runCatching {
        val system = app.packageManager.getApplicationInfo(name, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            app.packageManager.getInstallSourceInfo(name).installingPackageName
        } else {
            @Suppress("DEPRECATION") app.packageManager.getInstallerPackageName(name)
        }
        system || installer in STORES
    }.getOrDefault(false)

    private companion object {
        const val LINKS = "gtarayici_app_links"
        val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.mipicks", "com.vivo.appstore", "com.heytap.market")
    }
}
