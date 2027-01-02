package com.gtarayici.browser.passwords

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import androidx.core.content.edit
import java.security.MessageDigest

/**
 * Hangi kayıt hangi uygulamada kullanılır. Tarayıcı ile doldurma hizmeti ayrı süreçlerde çalışır ve aynı dosyayı kullanır; bu
 * yüzden her okunuşta diskteki son hâli alınır. Bağ, uygulamanın adına ve imzasına birlikte verilir: aynı adı taşıyan, başkasının
 * imzaladığı uygulama parolayı alamaz.
 */
class AppLinks(context: Context) {
    private val app = context.applicationContext
    private val packages: PackageManager get() = app.packageManager

    @Suppress("DEPRECATION")
    private val prefs get() = app.getSharedPreferences("gtarayici_app_links", Context.MODE_MULTI_PROCESS)

    /** Bu uygulamaya bağlanmış kayıtlar. */
    fun linked(packageName: String, signer: String = signer(packageName)): Set<String> =
        if (signer.isEmpty()) emptySet() else prefs.getStringSet(key(packageName, signer), null).orEmpty().toSet()

    fun link(packageName: String, guid: String, signer: String = signer(packageName)) {
        if (signer.isNotEmpty()) write(key(packageName, signer), linked(packageName, signer) + guid)
    }

    fun unlink(packageName: String, guid: String) {
        prefs.all.keys.filter { it.substringBefore('|') == packageName }.forEach { key -> write(key, prefs.getStringSet(key, null).orEmpty() - guid) }
    }

    /** Kaydın bağlı olduğu uygulamalar; telefonda kurulu olmayan (ya da imzası değişmiş) uygulama sayılmaz. */
    fun appsOf(guid: String): List<String> = prefs.all
        .filter { (_, guids) -> (guids as? Set<*>)?.contains(guid) == true }
        .keys.map { it.substringBefore('|') to it.substringAfter('|') }
        .filter { (name, signer) -> signer(name) == signer }.map { it.first }.distinct()

    private fun write(key: String, guids: Set<String>) = prefs.edit(commit = true) { if (guids.isEmpty()) remove(key) else putStringSet(key, guids) }

    private fun key(packageName: String, signer: String) = "$packageName|$signer"

    /** Uygulamanın imzasının özeti; kurulu değilse boş. */
    fun signer(name: String): String = runCatching {
        val info = packages.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return ""
        val certificates = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory.take(1).toTypedArray()
        MessageDigest.getInstance("SHA-256").digest(certificates.first().toByteArray()).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }.getOrDefault("")

    /** Telefonla gelen ya da uygulama mağazasından kurulan. Dosyadan kurulmuş "Chrome" sahte olabilir; ona güvenilmez. */
    fun fromStore(name: String): Boolean = runCatching {
        val system = packages.getApplicationInfo(name, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            packages.getInstallSourceInfo(name).installingPackageName
        } else {
            @Suppress("DEPRECATION") packages.getInstallerPackageName(name)
        }
        system || installer in STORES
    }.getOrDefault(false)

    /**
     * Uygulamanın kendisine ait olduğunu kanıtladığı siteler. Kanıtı Android toplar: sitede yayımlanan dosyadaki imza, uygulamanın
     * imzasıyla karşılaştırılır. Böylece sitede kaydedilen parola, uygulamasında da kendiliğinden önerilir. Ağ kullanılmaz.
     */
    fun verifiedSites(name: String): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptySet()
        return runCatching {
            app.getSystemService(DomainVerificationManager::class.java)?.getDomainVerificationUserState(name)?.hostToStateMap.orEmpty()
                .filterValues { it == DomainVerificationUserState.DOMAIN_STATE_VERIFIED }.keys
                .mapTo(HashSet()) { it.lowercase(java.util.Locale.ROOT).removePrefix("*.") }
        }.getOrDefault(emptySet())
    }

    fun label(name: String): String = runCatching { packages.getApplicationLabel(packages.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)

    private companion object {
        val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.mipicks", "com.vivo.appstore", "com.heytap.market")
    }
}
