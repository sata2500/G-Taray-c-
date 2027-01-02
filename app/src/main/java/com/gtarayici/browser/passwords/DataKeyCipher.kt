package com.gtarayici.browser.passwords

import android.util.Base64
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Çok sayıda kaydı hızlı şifreler. Anahtar deposundaki anahtarla her işlem telefonun güvenlik çipine gider ve kimi telefonda
 * yarım saniye sürer: 300 parolayı açmak dakikalar alıyordu. Burada kayıtlar rastgele bir veri anahtarıyla şifrelenir; çip
 * yalnızca bu anahtarı, süreç başına bir kez açar. Veri anahtarı diskte yalnızca çipin anahtarıyla şifreli durur.
 *
 * Eski biçimdeki kayıtlar ([isOld]) okunmaya devam eder; [PasswordStore.upgrade] onları arka planda yeni biçime geçirir.
 */
class DataKeyCipher(private val file: File, private val wrapper: LoginCipher = KeystoreLoginCipher()) : LoginCipher {
    private val random = SecureRandom()

    // Hata kalıcı sayılmaz: anahtar deposu o an yanıt vermezse bir sonraki kullanımda yeniden denenir.
    private val key by lazy { SecretKeySpec(loadOrCreate(), "AES") }

    override fun encrypt(plain: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return PREFIX + Base64.encodeToString(iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        if (isOld(stored)) return wrapper.decrypt(stored)
        val sealed = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES)) }
        return String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
    }

    override fun isOld(stored: String): Boolean = !stored.startsWith(PREFIX)

    /**
     * Tarayıcı ve doldurma hizmeti ayrı süreçlerdir; ikisi aynı anda ilk kez anahtar üretmesin diye dosya kilitlenir.
     * Var olan ama açılamayan anahtarın yerine yenisi yazılmaz: kayıtlar o zaman geri dönülmez biçimde yiterdi.
     */
    private fun loadOrCreate(): ByteArray {
        file.parentFile?.mkdirs()
        RandomAccessFile(File(file.path + ".kilit"), "rw").use { lock ->
            lock.channel.lock().use {
                if (file.exists()) return Base64.decode(wrapper.decrypt(file.readText()), Base64.NO_WRAP)
                val fresh = ByteArray(KEY_BYTES).also(random::nextBytes)
                val sealed = wrapper.encrypt(Base64.encodeToString(fresh, Base64.NO_WRAP))
                check(wrapper.decrypt(sealed) == Base64.encodeToString(fresh, Base64.NO_WRAP)) { "anahtar doğrulanamadı" }
                val temporary = File(file.path + ".yeni")
                temporary.outputStream().use { it.write(sealed.toByteArray()); it.fd.sync() }
                if (!temporary.renameTo(file)) throw IOException("anahtar yazılamadı")
                return fresh
            }
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val IV_BYTES = 12
        private const val KEY_BYTES = 32
        private const val PREFIX = "k2:"

        /** Yedeğe ve başka telefona taşınmaz: çipin anahtarı olmadan işe yaramaz. */
        fun of(context: android.content.Context) = DataKeyCipher(File(context.noBackupFilesDir, "veri-anahtari"))
    }
}
