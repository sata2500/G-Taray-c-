package com.gtarayici.browser.sync

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Kayıtları sunucuya gitmeden önce şifreler. Her kayıt AES-256-GCM ile, rastgele bir başlangıç değeriyle şifrelenir;
 * koleksiyon ve kimlik "ek doğrulanan veri" olarak bağlanır, böylece sunucu bir kaydı başka bir kaydın yerine koyamaz.
 * Kayıt kimliği, kaydın doğal anahtarının (ör. profil + adres) anahtarlı özetidir: sunucu adresleri göremez ama
 * aynı yer imi her cihazda aynı kimliği alır.
 */
class SyncCrypto(private val keys: SyncKeys, private val random: SecureRandom = SecureRandom()) {
    private val key = SecretKeySpec(keys.encryption, "AES")

    fun recordId(collection: String, naturalKey: String): String {
        val mac = SyncKey.hmac(keys.ids, "$collection\u0000$naturalKey".toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.copyOf(24))
    }

    fun seal(collection: String, id: String, plain: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(collection, id))
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    /** Kutu bozuk, başka bir anahtarla ya da başka bir kayıt için şifrelenmişse istisna atar. */
    fun open(collection: String, id: String, sealed: String): String {
        val bytes = Base64.getDecoder().decode(sealed)
        require(bytes.size > IV_BYTES) { "kısa kutu" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(aad(collection, id))
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
    }

    private fun aad(collection: String, id: String) = "g-tarayici-sync/$collection/$id".toByteArray(Charsets.UTF_8)

    private companion object {
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
