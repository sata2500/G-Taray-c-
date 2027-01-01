package com.gtarayici.browser.push

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Bir aboneliğin anahtarları: site iletiyi [publicKey] ve [auth] ile şifreler, yalnızca bu telefon çözebilir. */
class PushKeys(val privateKey: ByteArray, val publicKey: ByteArray, val auth: ByteArray)

/**
 * Web push iletilerinin şifresi: RFC 8291 (aes128gcm) ve eski taslak (aesgcm). İletiyi taşıyan sunucu içeriği göremez.
 */
object WebPushCrypto {
    private const val TAG = 16
    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    fun generate(): PushKeys {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val auth = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return PushKeys(fixed((pair.private as ECPrivateKey).s), point((pair.public as ECPublicKey).w), auth)
    }

    /** aes128gcm: tuz, kayıt boyu ve gönderenin anahtarı iletinin başındadır. */
    fun decrypt(body: ByteArray, keys: PushKeys): ByteArray {
        require(body.size > 21 + TAG) { "ileti kısa" }
        val salt = body.copyOf(16)
        val record = ByteBuffer.wrap(body, 16, 4).getInt()
        val idLength = body[20].toInt() and 0xff
        require(idLength == 65 && body.size > 21 + idLength + TAG && record > TAG + 1) { "ileti başlığı bozuk" }
        val sender = body.copyOfRange(21, 21 + idLength)
        val info = "WebPush: info".toByteArray() + 0 + keys.publicKey + sender
        val input = hkdf(keys.auth, secret(sender, keys), info, 32)
        val key = hkdf(salt, input, "Content-Encoding: aes128gcm".toByteArray() + 0, 16)
        val nonce = hkdf(salt, input, "Content-Encoding: nonce".toByteArray() + 0, 12)
        return records(body.copyOfRange(21 + idLength, body.size), record, key, nonce) { plain, last ->
            // Dolgu sondadır: son kayıtta 2, öncekilerde 1 ile ayrılır.
            val end = plain.indexOfLast { it != 0.toByte() }
            require(end >= 0 && plain[end] == (if (last) 2 else 1).toByte()) { "dolgu bozuk" }
            plain.copyOf(end)
        }
    }

    /** aesgcm (eski): tuz ve gönderenin anahtarı ayrı başlıklarla gelir. */
    fun decryptOld(body: ByteArray, encryption: String, cryptoKey: String, keys: PushKeys): ByteArray {
        val salt = Base64.getUrlDecoder().decode(field(encryption, "salt") ?: error("tuz yok"))
        val record = field(encryption, "rs")?.toIntOrNull() ?: 4096
        val sender = Base64.getUrlDecoder().decode(field(cryptoKey, "dh") ?: error("anahtar yok"))
        require(salt.size == 16 && sender.size == 65 && record > 2) { "ileti başlığı bozuk" }
        val input = hkdf(keys.auth, secret(sender, keys), "Content-Encoding: auth".toByteArray() + 0, 32)
        val context = "P-256".toByteArray() + 0 + length(keys.publicKey) + keys.publicKey + length(sender) + sender
        val key = hkdf(salt, input, "Content-Encoding: aesgcm".toByteArray() + 0 + context, 16)
        val nonce = hkdf(salt, input, "Content-Encoding: nonce".toByteArray() + 0 + context, 12)
        return records(body, record + TAG, key, nonce) { plain, _ ->
            val padding = ((plain[0].toInt() and 0xff) shl 8) or (plain[1].toInt() and 0xff)
            require(plain.size >= 2 + padding) { "dolgu bozuk" }
            plain.copyOfRange(2 + padding, plain.size)
        }
    }

    private fun field(header: String, name: String): String? =
        header.split(',', ';').map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.trim('"')?.trimEnd('=')

    private fun records(data: ByteArray, size: Int, key: ByteArray, nonce: ByteArray, unpad: (ByteArray, Boolean) -> ByteArray): ByteArray {
        var out = ByteArray(0)
        var at = 0
        var index = 0
        while (at < data.size) {
            val end = minOf(at + size, data.size)
            val iv = nonce.copyOf()
            for (i in 0 until 4) iv[11 - i] = (iv[11 - i].toInt() xor (index ushr (8 * i))).toByte()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, iv))
            out += unpad(cipher.doFinal(data, at, end - at), end == data.size)
            at = end
            index++
        }
        return out
    }

    private fun secret(sender: ByteArray, keys: PushKeys): ByteArray {
        require(sender[0] == 4.toByte()) { "anahtar biçimi" }
        val w = ECPoint(BigInteger(1, sender.copyOfRange(1, 33)), BigInteger(1, sender.copyOfRange(33, 65)))
        // Eğri üzerinde olmayan nokta (özel anahtarı sızdırmaya yönelik saldırı) kabul edilmez.
        require(onCurve(w)) { "anahtar eğri üzerinde değil" }
        val factory = KeyFactory.getInstance("EC")
        return KeyAgreement.getInstance("ECDH").run {
            init(factory.generatePrivate(ECPrivateKeySpec(BigInteger(1, keys.privateKey), curve)))
            doPhase(factory.generatePublic(ECPublicKeySpec(w, curve)), true)
            generateSecret()
        }
    }

    private fun onCurve(p: ECPoint): Boolean {
        val prime = (curve.curve.field as java.security.spec.ECFieldFp).p
        val (x, y) = p.affineX to p.affineY
        if (x.signum() < 0 || x >= prime || y.signum() < 0 || y >= prime) return false
        return y.multiply(y).mod(prime) == x.pow(3).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(prime)
    }

    internal fun hkdf(salt: ByteArray, input: ByteArray, info: ByteArray, size: Int): ByteArray {
        val prk = hmac(salt, input)
        return hmac(prk, info + 1).copyOf(size)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    private fun length(data: ByteArray) = byteArrayOf((data.size shr 8).toByte(), data.size.toByte())
    private fun point(w: ECPoint) = byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)

    private fun fixed(value: BigInteger): ByteArray {
        val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(32 - bytes.size) + bytes
    }
}
