package com.gtarayici.browser.passkeys

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import org.json.JSONArray
import org.json.JSONObject

/** Kayıt isteğinin okunan hâli. */
class CreateOptions(json: String) {
    private val o = JSONObject(json)
    private val user = o.getJSONObject("user")
    val challenge: String = o.getString("challenge")
    val rpId: String = o.getJSONObject("rp").optString("id")
    val rpName: String = o.getJSONObject("rp").optString("name")
    val userId: String = user.getString("id")
    val userName: String = user.optString("name")
    val displayName: String = user.optString("displayName")

    /** ES256 isteniyor mu; liste boşsa standart gereği evet. */
    val supported: Boolean = o.optJSONArray("pubKeyCredParams").let { list ->
        list == null || list.length() == 0 || (0 until list.length()).any { list.getJSONObject(it).optInt("alg") == WebAuthn.ES256 }
    }
    val excluded: Set<String> = ids(o.optJSONArray("excludeCredentials"))
}

/** Giriş isteğinin okunan hâli. */
class GetOptions(json: String) {
    private val o = JSONObject(json)
    val challenge: String = o.getString("challenge")
    val rpId: String = o.optString("rpId")
    private val allowed = ids(o.optJSONArray("allowCredentials"))

    /** Bu siteye ait ve sitenin kabul ettiği anahtarlar. */
    fun matches(all: List<Passkey>): List<Passkey> = all.filter { it.rpId == rpId && (allowed.isEmpty() || it.credentialId in allowed) }
}

private fun ids(list: JSONArray?): Set<String> =
    if (list == null) emptySet() else (0 until list.length()).mapNotNull { list.getJSONObject(it).optString("id").trimEnd('=').ifEmpty { null } }.toSet()

/**
 * WebAuthn'ın geçiş anahtarı tarafı: anahtar üretme, kayıt ve giriş yanıtları (saf; Android'e bağlı değil). Yalnızca ES256.
 * Doğrulama belgesi verilmez ("none") ve sayaç sıfırdır: anahtar yedeklenip eşitlenebildiği için ikisi de anlamsızdır.
 */
object WebAuthn {
    const val ES256 = -7

    /** Tarayıcının söylediği köken için hazır özet; yerel uygulamada köken bizde hesaplanır. */
    class Client(val origin: String, val hash: ByteArray?, val packageName: String?)

    fun create(options: CreateOptions, client: Client, verified: Boolean, random: SecureRandom = SecureRandom()): Pair<Passkey, String> {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        val id = ByteArray(32).also(random::nextBytes)
        val public = pair.public as ECPublicKey
        val key = Passkey("", id.b64(), options.rpId, options.rpName, options.userId, options.userName, options.displayName, pair.private.encoded.b64())
        val data = authData(options.rpId, verified, attested = true) + ByteArray(16) + ByteBuffer.allocate(2).putShort(id.size.toShort()).array() + id + cose(public)
        val response = JSONObject()
            .put("clientDataJSON", clientData("webauthn.create", options.challenge, client).b64())
            .put("attestationObject", attestation(data).b64())
            .put("authenticatorData", data.b64())
            .put("publicKey", public.encoded.b64())
            .put("publicKeyAlgorithm", ES256)
            .put("transports", JSONArray().put("internal").put("hybrid"))
        return key to credential(key.credentialId, response, JSONObject().put("credProps", JSONObject().put("rk", true)))
    }

    fun get(key: Passkey, options: GetOptions, client: Client, verified: Boolean): String {
        val clientData = clientData("webauthn.get", options.challenge, client)
        val data = authData(key.rpId, verified, attested = false)
        val private = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key.privateKey.unb64()))
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(private)
            update(data)
            update(client.hash ?: sha256(clientData))
            sign()
        }
        val response = JSONObject()
            .put("clientDataJSON", clientData.b64())
            .put("authenticatorData", data.b64())
            .put("signature", signature.b64())
            .put("userHandle", key.userId)
        return credential(key.credentialId, response, JSONObject())
    }

    private fun credential(id: String, response: JSONObject, extensions: JSONObject) = JSONObject()
        .put("id", id).put("rawId", id).put("type", "public-key").put("authenticatorAttachment", "platform")
        .put("response", response).put("clientExtensionResults", extensions).toString()

    private fun clientData(type: String, challenge: String, client: Client): ByteArray = JSONObject()
        .put("type", type).put("challenge", challenge.trimEnd('=')).put("origin", client.origin).put("crossOrigin", false)
        .apply { client.packageName?.let { put("androidPackageName", it) } }
        .toString().replace("\\/", "/").toByteArray()

    /** Bayraklar: kullanıcı orada, (doğrulandıysa) kimliği doğrulandı, anahtar yedeklenebilir ve yedekli. */
    private fun authData(rpId: String, verified: Boolean, attested: Boolean): ByteArray {
        val flags = 0x01 or (if (verified) 0x04 else 0) or 0x08 or 0x10 or (if (attested) 0x40 else 0)
        return sha256(rpId.toByteArray()) + flags.toByte() + ByteArray(4)
    }

    private fun cose(key: ECPublicKey): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0xA5.toByte(), 0x01, 0x02, 0x03, 0x26, 0x20, 0x01, 0x21, 0x58, 0x20))
        write(fixed(key.w.affineX))
        write(byteArrayOf(0x22, 0x58, 0x20))
        write(fixed(key.w.affineY))
    }.toByteArray()

    private fun fixed(value: java.math.BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size >= 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else ByteArray(32 - bytes.size) + bytes
    }

    /** CBOR: {"fmt": "none", "attStmt": {}, "authData": …}. */
    private fun attestation(data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0xA3)
        text("fmt"); text("none")
        text("attStmt"); write(0xA0)
        text("authData"); write(0x59); write(data.size shr 8); write(data.size and 0xFF)
        write(data)
    }.toByteArray()

    private fun ByteArrayOutputStream.text(value: String) {
        write(0x60 or value.length)
        write(value.toByteArray())
    }

    internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
