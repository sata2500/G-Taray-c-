package com.gtarayici.browser.bridge

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Köprünün uçtan uca şifreli kanalı; karşılığı `tools/device-bridge/kanal.mjs`. Aradaki sunucu yalnızca şifreli
 * çerçeveleri taşır: gizli değer bağlantının # sonrasındadır ve sunucuya hiç gitmez.
 */
object BridgeProtocol {
    const val OPEN = 1
    const val OKAY = 2
    const val DATA = 3
    const val CLOSE = 4
    const val CREDIT = 5
    const val HELLO = 6
    const val LISTEN = 7
    const val LISTENING = 8
    const val BYE = 9

    /** Bir akışta karşı taraf okumadan yollanabilecek en çok veri. */
    const val WINDOW = 1024 * 1024
    const val CHUNK = 128 * 1024

    private val random = SecureRandom()

    class Message(val type: Int, val stream: Int, val payload: ByteArray) {
        val text get() = String(payload, Charsets.UTF_8)
        fun encode(): ByteArray = ByteBuffer.allocate(5 + payload.size).put(type.toByte()).putInt(stream).put(payload).array()

        companion object {
            fun decode(data: ByteArray): Message {
                require(data.size >= 5) { "ileti kısa" }
                val b = ByteBuffer.wrap(data)
                return Message(b.get().toInt(), b.getInt(), data.copyOfRange(5, data.size))
            }
        }
    }

    class Keys(val toPhone: ByteArray, val toHost: ByteArray)

    fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    fun randomSecret(): String = base64Url(ByteArray(32).also(random::nextBytes))
    fun randomToken(): String = ByteArray(24).also(random::nextBytes).hex()

    /** Odanın adı gizli değerden türer; sunucu addan gizliyi bulamaz. */
    fun roomOf(secret: String): String = sha256("gt-kopru-oda $secret".toByteArray()).hex().take(32)

    fun link(server: String, secret: String, publicKey: String) = "$server/k#$secret.$publicKey"

    /** İzin penceresinde ve bağlanan aracın çıktısında görünen dört haneli kod; ikisi aynıysa bağlanan doğru araçtır. */
    fun shortCode(hostKey: String): String {
        val n = ByteBuffer.wrap(sha256(hostKey.toByteArray())).getInt().toLong() and 0xffffffffL
        return (n % 10000).toString().padStart(4, '0')
    }

    fun encodePublic(key: ECPublicKey): String {
        fun fixed(v: BigInteger) = v.toByteArray().let { a -> ByteArray(32).also { out -> val n = minOf(32, a.size); a.copyInto(out, 32 - n, a.size - n) } }
        return base64Url(byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY))
    }

    fun deriveKeys(private: PrivateKey, hostKey: String, phoneKey: String, secret: String, epoch: Int = 0, peer: String = hostKey): Keys {
        val shared = KeyAgreement.getInstance("ECDH").run { init(private); doPhase(decodePublic(peer), true); generateSecret() }
        fun make(direction: String) = hkdf(shared, Base64.getUrlDecoder().decode(secret), "gt-kopru-1 $direction $hostKey $phoneKey${if (epoch > 0) " $epoch" else ""}".toByteArray(), 32)
        return Keys(toPhone = make("ana>telefon"), toHost = make("telefon>ana"))
    }

    private fun decodePublic(encoded: String): ECPublicKey {
        val raw = Base64.getUrlDecoder().decode(encoded)
        require(raw.size == 65 && raw[0].toInt() == 4) { "anahtar biçimi" }
        val params = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
        val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
        // Eğri dışındaki nokta özel anahtarı sızdırabilir; her sağlayıcı bunu denetlemez.
        val p = (params.curve.field as java.security.spec.ECFieldFp).p
        val (x, y) = point.affineX to point.affineY
        require(x < p && y < p && (y * y - (x * x * x + params.curve.a * x + params.curve.b)).mod(p).signum() == 0) { "anahtar eğride değil" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params)) as ECPublicKey
    }

    fun hkdf(input: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        fun mac(key: ByteArray, vararg parts: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256"))
            parts.forEach(::update)
            doFinal()
        }
        val prk = mac(salt, input)
        val out = ByteArrayOutputStream()
        var last = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            last = mac(prk, last, info, byteArrayOf(i++.toByte()))
            out.write(last)
        }
        return out.toByteArray().copyOf(length)
    }

    fun seal(key: ByteArray, seq: Long, plain: ByteArray): ByteArray {
        val head = ByteBuffer.allocate(8).putLong(seq).array()
        return head + cipher(Cipher.ENCRYPT_MODE, key, head).doFinal(plain)
    }

    /** Sırası [seq] olmayan ya da bozulmuş çerçevede hata verir. */
    fun open(key: ByteArray, seq: Long, frame: ByteArray): ByteArray {
        require(frame.size >= 24 && sequenceOf(frame) == seq) { "çerçeve sırası" }
        return cipher(Cipher.DECRYPT_MODE, key, frame.copyOf(8)).doFinal(frame, 8, frame.size - 8)
    }

    fun sequenceOf(frame: ByteArray): Long = ByteBuffer.wrap(frame).getLong()

    private fun cipher(mode: Int, key: ByteArray, head: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(4) + head))
        updateAAD(head)
    }

    private fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
    private fun base64Url(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    fun int(n: Int): ByteArray = ByteBuffer.allocate(4).putInt(n).array()
}

/** Akış denetimi: karşı taraf yer açtıkça yollar; [write]'ın [done]'ı verinin tümü yola çıkınca çalışır. */
class BridgeSender(private val emit: (ByteArray) -> Unit) {
    private class Item(val data: ByteArray, var at: Int, val done: () -> Unit)

    private var credit = BridgeProtocol.WINDOW
    private val queue = ArrayDeque<Item>()

    fun write(data: ByteArray, done: () -> Unit = {}) {
        queue += Item(data, 0, done)
        pump()
    }

    fun grant(bytes: Int) {
        credit += bytes
        pump()
    }

    private fun pump() {
        while (true) {
            val item = queue.firstOrNull() ?: return
            while (item.at < item.data.size && credit > 0) {
                val n = minOf(item.data.size - item.at, credit, BridgeProtocol.CHUNK)
                emit(item.data.copyOfRange(item.at, item.at + n))
                item.at += n
                credit -= n
            }
            if (item.at < item.data.size) return
            queue.removeFirst()
            item.done()
        }
    }
}
