package com.gtarayici.browser.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Uygulama parolasının özeti: PBKDF2-HMAC-SHA256, rastgele tuz. Tur sayısı özetle birlikte saklanır; öneri yükselince
 * eski özetler okunmaya devam eder ve doğru parola girildiğinde güncel tur sayısıyla yenilenir.
 */
internal class PasswordHash(val salt: ByteArray, val hash: ByteArray, val iterations: Int) {
    fun matches(password: String): Boolean = MessageDigest.isEqual(derive(password, salt, iterations), hash)

    val outdated: Boolean get() = iterations < ITERATIONS

    companion object {
        /** OWASP'ın PBKDF2-HMAC-SHA256 için önerdiği tur sayısı. */
        const val ITERATIONS = 600_000

        /** 0.38 ve öncesinde kullanılan (ayrıca saklanmayan) tur sayısı. */
        const val LEGACY_ITERATIONS = 210_000

        fun create(password: String, iterations: Int = ITERATIONS): PasswordHash {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            return PasswordHash(salt, derive(password, salt, iterations), iterations)
        }

        private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }
    }
}
