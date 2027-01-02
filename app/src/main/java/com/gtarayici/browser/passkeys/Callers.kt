package com.gtarayici.browser.passkeys

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.RequiresApi
import androidx.credentials.provider.CallingAppInfo
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.phone.FillTarget
import com.gtarayici.browser.autofill.phone.PhoneVault
import com.gtarayici.browser.passwords.LoginMatching
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Anahtarı kim istiyor? Bilinen bir tarayıcı (adı ve imzası listede) hangi sitede olduğunu söyleyebilir. Başka uygulama
 * yalnızca sitesinin kendisine güvendiğini yayımladığı durumda anahtar alabilir (Digital Asset Links).
 */
@RequiresApi(34)
class Callers(private val context: Context) {
    /** Güvenilmeyen istekte null. Ağ kullanabilir. */
    fun client(caller: CallingAppInfo, rpId: String, hash: ByteArray?): WebAuthn.Client? {
        if (rpId.isEmpty()) return null
        if (caller.isOriginPopulated()) {
            val origin = runCatching { caller.getOrigin(browsers()) }.getOrNull() ?: return null
            return WebAuthn.Client(origin, hash, null)
        }
        val certificates = caller.signingInfo.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }.orEmpty()
        val current = caller.signingInfo.apkContentsSigners.firstOrNull() ?: return null
        val prints = certificates.map { WebAuthn.sha256(it.toByteArray()).colons() }.toSet()
        val links = runCatching { fetch("https://$rpId/.well-known/assetlinks.json") }.getOrNull() ?: return null
        if (!AssetLinks.trusts(links, caller.packageName, prints)) return null
        // Yerel uygulamada özet gönderilmez; gönderilse de imzalanan her zaman bizim yazdığımız kökendir.
        return WebAuthn.Client("android:apk-key-hash:" + WebAuthn.sha256(current.toByteArray()).b64(), null, caller.packageName)
    }

    /**
     * Parolayı kim istiyor: bilinen bir tarayıcının söylediği site ya da uygulamanın kendisi. Site adına konuşan tanınmayan
     * uygulamaya null döner.
     */
    fun target(caller: CallingAppInfo, vault: PhoneVault): FillTarget? {
        if (!caller.isOriginPopulated()) return vault.target(caller.packageName)
        val origin = runCatching { caller.getOrigin(browsers()) }.getOrNull() ?: return null
        val host = LoginMatching.hostOf(origin).ifEmpty { return null }
        return FillTarget(caller.packageName, caller.packageName, "", host, origin.substringBefore("://"), trusted = true)
    }

    /** Google'ın yayımladığı tarayıcı listesi ve kendimiz. */
    private fun browsers(): String {
        val list = JSONObject(context.resources.openRawResource(R.raw.gecis_tarayicilar).bufferedReader().use { it.readText() })
        val own = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners.orEmpty()
        val signatures = JSONArray()
        own.forEach { signatures.put(JSONObject().put("build", "release").put("cert_fingerprint_sha256", WebAuthn.sha256(it.toByteArray()).colons())) }
        list.getJSONArray("apps").put(
            JSONObject().put("type", "android").put("info", JSONObject().put("package_name", context.packageName).put("signatures", signatures)),
        )
        return list.toString()
    }

    private fun fetch(address: String): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            if (connection.responseCode != 200) return null
            return connection.inputStream.use { it.readNBytes(MAX_LINKS + 1) }.takeIf { it.size <= MAX_LINKS }?.decodeToString()
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_LINKS = 1 shl 20
    }
}

internal fun ByteArray.colons() = joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }

object AssetLinks {
    /** Site, bu adı ve imzayı taşıyan uygulamaya giriş bilgilerini veriyor mu? */
    fun trusts(json: String, packageName: String, prints: Set<String>): Boolean = runCatching {
        val list = JSONArray(json)
        (0 until list.length()).any { index ->
            val entry = list.optJSONObject(index) ?: return@any false
            val target = entry.optJSONObject("target") ?: return@any false
            "delegate_permission/common.get_login_creds" in strings(entry.optJSONArray("relation")) &&
                target.optString("namespace") == "android_app" && target.optString("package_name") == packageName &&
                strings(target.optJSONArray("sha256_cert_fingerprints")).any { it.uppercase(java.util.Locale.ROOT) in prints }
        }
    }.getOrDefault(false)

    private fun strings(list: JSONArray?) = if (list == null) emptyList() else (0 until list.length()).map { list.optString(it) }
}
