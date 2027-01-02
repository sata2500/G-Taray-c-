package com.gtarayici.browser.passkeys

import java.util.Base64
import org.json.JSONObject

/** Kayıtlı geçiş anahtarı. Özel anahtar yalnızca şifreli kayıtta durur (bkz. autofill/FormStore). İkili alanlar base64url'dir. */
data class Passkey(
    val guid: String,
    val credentialId: String,
    val rpId: String,
    val rpName: String,
    val userId: String,
    val userName: String,
    val displayName: String,
    /** PKCS#8, P-256. */
    val privateKey: String,
) {
    val title: String get() = userName.ifEmpty { displayName }.ifEmpty { rpId }

    fun toJson(): String = JSONObject()
        .put("id", credentialId).put("rp", rpId).put("rpName", rpName).put("user", userId).put("name", userName).put("display", displayName).put("key", privateKey)
        .toString()

    override fun toString() = "Passkey($rpId)"

    companion object {
        fun parse(guid: String, text: String): Passkey {
            val o = JSONObject(text)
            return Passkey(guid, o.getString("id"), o.getString("rp"), o.optString("rpName"), o.optString("user"), o.optString("name"), o.optString("display"), o.getString("key"))
        }
    }
}

internal fun ByteArray.b64(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)

/** Dolgulu da olsa okur. */
internal fun String.unb64(): ByteArray = Base64.getUrlDecoder().decode(trimEnd('='))
