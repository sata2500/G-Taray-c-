package com.gtarayici.browser.reflex

import android.Manifest
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.gtarayici.browser.update.Apks
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** İndirilen uygulama dosyasının içinden okunanlar (saf bilgi). */
data class ApkFacts(
    val name: String,
    val packageName: String,
    val permissions: Set<String>,
    /** Uygulamanın hizmetlerinin ve alıcılarının istediği sistem izinleri (erişilebilirlik, aygıt yöneticisi…). */
    val powers: Set<String>,
    /** Aynı paket telefonda yüklü ve imzası: aynıysa true, farklıysa false; yüklü değilse null. */
    val sameOwner: Boolean?,
    /** İmza sertifikalarının SHA-1 özetleri (takip yazılımı listeleri bunu kullanır). */
    val certificates: Set<String> = emptySet(),
    /** Herkesin elindeki Android deneme anahtarıyla imzalanmış. */
    val testKey: Boolean = false,
)

/** Uygulama dosyasının kurulmadan önceki değerlendirmesi. */
data class ApkVerdict(val level: Level, val findings: List<Finding>) {
    enum class Level { CALM, CAREFUL, DANGER }

    enum class Finding { OTHER_OWNER, FAKE_NAME, CONTROL, DEVICE_ADMIN, READ_NOTIFICATIONS, SMS, CALLS, OVERLAY, INSTALLER, UNREADABLE }

    companion object {
        private const val CONTROL = "android.permission.BIND_ACCESSIBILITY_SERVICE"
        private const val ADMIN = "android.permission.BIND_DEVICE_ADMIN"
        private const val NOTIFICATIONS = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
        private val SMS = setOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)
        private val CALLS = setOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, "android.permission.PROCESS_OUTGOING_CALLS")

        /** Sahteleri yaygın uygulamaların adları ve asıl paketlerinin başlangıcı. */
        private val KNOWN = mapOf(
            "e-devlet" to "tr.gov", "whatsapp" to "com.whatsapp", "telegram" to "org.telegram", "instagram" to "com.instagram",
            "facebook" to "com.facebook", "google play" to "com.google", "chrome" to "com.android.chrome", "youtube" to "com.google",
            "ziraat" to "com.ziraat", "garanti" to "com.garanti", "akbank" to "com.akbank", "yapı kredi" to "com.ykb", "papara" to "com.mobillium",
            "işcep" to "com.pozitron", "halkbank" to "com.tmobtech", "vakıfbank" to "com.vakifbank", "ptt" to "tr.gov", "trendyol" to "trendyol",
        )

        fun of(facts: ApkFacts?): ApkVerdict {
            if (facts == null) return ApkVerdict(Level.CAREFUL, listOf(Finding.UNREADABLE))
            // İki küçük harf kuralı da denenir: Türkçede "Instagram" → "ınstagram", İngilizcede "İşCep" → "i̇şcep" olur.
            val names = listOf(java.util.Locale.forLanguageTag("tr"), java.util.Locale.ROOT).map { facts.name.trim().lowercase(it) }
            val found = buildList {
                if (facts.sameOwner == false) add(Finding.OTHER_OWNER)
                val original = KNOWN.entries.firstOrNull { known -> names.any { it == known.key || it == known.key + " mobil" || it == known.key + " bankası" } }
                if (original != null && original.value !in facts.packageName && facts.sameOwner != true) add(Finding.FAKE_NAME)
                if (CONTROL in facts.powers) add(Finding.CONTROL)
                if (ADMIN in facts.powers) add(Finding.DEVICE_ADMIN)
                if (NOTIFICATIONS in facts.powers) add(Finding.READ_NOTIFICATIONS)
                if (facts.permissions.any { it in SMS }) add(Finding.SMS)
                if (facts.permissions.any { it in CALLS }) add(Finding.CALLS)
                if (Manifest.permission.SYSTEM_ALERT_WINDOW in facts.permissions) add(Finding.OVERLAY)
                if (Manifest.permission.REQUEST_INSTALL_PACKAGES in facts.permissions) add(Finding.INSTALLER)
            }
            // Banka zararlılarının imzası: ekranı yönetme ile SMS okuma, üstte pencere açma ya da uygulama kurma birlikte.
            val trojan = Finding.CONTROL in found && found.any { it == Finding.SMS || it == Finding.OVERLAY || it == Finding.INSTALLER || it == Finding.DEVICE_ADMIN }
            val level = when {
                Finding.OTHER_OWNER in found || Finding.FAKE_NAME in found || trojan -> Level.DANGER
                found.any { it != Finding.OVERLAY && it != Finding.INSTALLER } && facts.sameOwner != true -> Level.CAREFUL
                else -> Level.CALM
            }
            return ApkVerdict(level, found)
        }
    }
}

/** Uygulama dosyasını çalıştırmadan, Android'in kendi okuyucusuyla inceler; hiçbir şey telefondan dışarı gönderilmez. */
object ApkInspector {
    fun read(context: Context, file: File): ApkFacts? = runCatching {
        val manager = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_SIGNING_CERTIFICATES
        val info = archive(manager, file.path, flags) ?: return null
        val app = info.applicationInfo?.apply { sourceDir = file.path; publicSourceDir = file.path }
        val installed = runCatching { manager.getPackageInfo(info.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
        val signers = Apks.certificateDigests(info)
        val certificates = info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }.orEmpty().map { it.toByteArray() }
        ApkFacts(
            name = app?.let { manager.getApplicationLabel(it).toString() } ?: info.packageName,
            packageName = info.packageName,
            permissions = info.requestedPermissions.orEmpty().toSet(),
            powers = (info.services.orEmpty().mapNotNull { it.permission } + info.receivers.orEmpty().mapNotNull { it.permission }).toSet(),
            sameOwner = installed?.let { now -> signers.any { it in Apks.certificateDigests(now) } }.takeUnless { signers.isEmpty() },
            certificates = certificates.map(::sha1).toSet(),
            testKey = certificates.any(::isTestKey),
        )
    }.getOrNull()

    /** Yüklü uygulamanın imza sertifikalarının SHA-1 özetleri. */
    fun certificates(manager: PackageManager, name: String): Set<String> = runCatching {
        val info = manager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptySet()
        (if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory).orEmpty().map { sha1(it.toByteArray()) }.toSet()
    }.getOrDefault(emptySet())

    private fun sha1(bytes: ByteArray) = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

    private fun isTestKey(certificate: ByteArray): Boolean = runCatching {
        val subject = (CertificateFactory.getInstance("X.509").generateCertificate(certificate.inputStream()) as X509Certificate).subjectX500Principal.name
        "CN=Android Debug" in subject || "android@android.com" in subject
    }.getOrDefault(false)

    private fun archive(manager: PackageManager, path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) manager.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else manager.getPackageArchiveInfo(path, flags)
}
