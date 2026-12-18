package com.gtarayici.browser.security

import com.gtarayici.browser.components
import com.gtarayici.browser.ui.feedback.UiText
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Uygulama kilidi. Kilitli profiller ve (isteğe bağlı) gizli sekmeler, uygulama her arka plana
 * gittiğinde yeniden kilitlenir.
 *
 * Açma yöntemleri:
 * - Uygulama parolası/PIN'i ayarlıysa: parola veya (varsa) parmak izi / yüz tanıma.
 * - Ayarlı değilse: parmak izi / yüz tanıma veya cihazın ekran kilidi (PIN, desen, şifre).
 *
 * Parola hiçbir zaman düz metin saklanmaz; PBKDF2 (SHA-256, 210.000 tur, rastgele tuz) özeti tutulur.
 */
class AppLock(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_lock", Context.MODE_PRIVATE)

    /** Bu oturumda kilidi açılmış alanlar ("profile:<id>" veya "private"). */
    private val unlocked = mutableStateMapOf<String, Boolean>()

    /** Kimlik doğrulama ekranı açıkken uygulama arka plana geçmiş sayılmaz. */
    @Volatile var authenticating = false
        private set

    var hasPassword by mutableStateOf(prefs.contains(KEY_HASH))
        private set

    // Hatalı deneme sayısı ve bekleme süresi diske yazılır: uygulamayı kapatıp açmak sayacı sıfırlamaz.
    private var failedAttempts = prefs.getInt(KEY_FAILED, 0)
    private var lockoutRound = prefs.getInt(KEY_ROUND, 0)

    fun isUnlocked(key: String): Boolean = unlocked[key] == true

    fun lockAll() {
        unlocked.clear()
        finishPasswordRequest(false)
    }

    /** Tek bir alanı yeniden kilitler (ör. gizli sekmelerden çıkınca gizli sekmeler). */
    fun lock(key: String) {
        unlocked.remove(key)
    }

    fun hasBiometrics(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    /** Herhangi bir kilit yöntemi kullanılabilir mi (parola, biyometri veya ekran kilidi)? */
    fun canLock(context: Context): Boolean = hasPassword || hasBiometrics(context) || deviceSecure(context)

    // --- Parola -------------------------------------------------------------------------

    fun setPassword(password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit {
            putString(KEY_SALT, salt.b64())
            putString(KEY_HASH, hash(password, salt).b64())
        }
        hasPassword = true
    }

    fun removePassword() {
        prefs.edit { remove(KEY_HASH).remove(KEY_SALT) }
        hasPassword = false
    }

    private fun verifyPassword(password: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null)?.unb64() ?: return false
        val expected = prefs.getString(KEY_HASH, null)?.unb64() ?: return false
        return MessageDigest.isEqual(hash(password, salt), expected)
    }

    /**
     * Kalan bekleme süresi (sn). Art arda 5 hatalı denemeden sonra 30 sn beklenir; her yeni 5 hatada süre ikiye
     * katlanır (en çok 1 saat). Saat geri alınırsa bekleme yeniden başlar (kısalmaz).
     */
    fun lockoutSeconds(): Int {
        val until = prefs.getLong(KEY_UNTIL, 0L)
        if (until == 0L) return 0
        val now = System.currentTimeMillis()
        val started = prefs.getLong(KEY_STARTED, 0L)
        if (now < started) {
            // Saat geri alınmış: beklemeyi şimdiden yeniden başlat.
            val length = until - started
            prefs.edit { putLong(KEY_STARTED, now).putLong(KEY_UNTIL, now + length) }
            return (length / 1000).toInt()
        }
        return ((until - now) / 1000).toInt().coerceAtLeast(0)
    }

    fun unlockWithPassword(key: String, password: String): Boolean =
        tryPassword(password).also { if (it) unlocked[key] = true }

    /** Parolayı deneme sınırıyla denetler; uygulama parolası sorulan her yer (ayarlar dahil) bunu kullanır. */
    fun tryPassword(password: String): Boolean {
        if (lockoutSeconds() > 0) return false
        return if (verifyPassword(password)) {
            failedAttempts = 0
            lockoutRound = 0
            prefs.edit { remove(KEY_FAILED).remove(KEY_ROUND).remove(KEY_UNTIL).remove(KEY_STARTED) }
            true
        } else {
            failedAttempts++
            if (failedAttempts >= MAX_ATTEMPTS) {
                failedAttempts = 0
                val length = (LOCKOUT_MS shl lockoutRound.coerceAtMost(7)).coerceAtMost(MAX_LOCKOUT_MS)
                lockoutRound++
                val now = System.currentTimeMillis()
                prefs.edit(commit = true) {
                    putInt(KEY_ROUND, lockoutRound).putLong(KEY_STARTED, now).putLong(KEY_UNTIL, now + length)
                }
            }
            prefs.edit(commit = true) { putInt(KEY_FAILED, failedAttempts) }
            false
        }
    }

    // --- Biyometri ----------------------------------------------------------------------

    /** Parola penceresi bekleyen doğrulama; pencereyi arayüz gösterir (bkz. UnlockDialog). */
    class PasswordRequest(val key: String, val title: String, val onResult: (Boolean) -> Unit)

    var passwordRequest by mutableStateOf<PasswordRequest?>(null)
        private set

    /** Parola penceresi kapandı: [ok] parolanın doğru girildiğini söyler. */
    fun finishPasswordRequest(ok: Boolean) {
        val request = passwordRequest ?: return
        passwordRequest = null
        request.onResult(ok)
    }

    /**
     * Kimlik doğrulaması ister. Parola ayarlıysa biyometri sorulur; kullanıcı "Parola kullan"ı seçerse ya da cihazda
     * biyometri yoksa parola penceresi açılır. Hiçbir kilit yöntemi yoksa kullanıcı bilgilendirilir ve alan açılır.
     *
     * [passwordField]: çağıran ekranda zaten parola alanı varsa (kilit ekranı) ayrıca pencere açılmaz.
     */
    fun authenticate(
        activity: FragmentActivity,
        key: String,
        title: String,
        passwordField: Boolean = false,
        onResult: (Boolean) -> Unit,
    ) {
        if (isUnlocked(key)) return onResult(true)
        val biometrics = hasBiometrics(activity)
        val askPassword = {
            if (passwordField) onResult(false) else passwordRequest = PasswordRequest(key, title, onResult)
        }
        if (hasPassword && !biometrics) return askPassword()
        if (!hasPassword && !biometrics && !deviceSecure(activity)) {
            activity.components.messenger.warning(UiText.res(R.string.lock_no_screen_lock))
            unlocked[key] = true
            return onResult(true)
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authenticating = false
                    unlocked[key] = true
                    onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authenticating = false
                    if (hasPassword && errorCode in USE_PASSWORD_ERRORS) askPassword() else onResult(false)
                }
            },
        )
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(activity.getString(R.string.lock_subtitle))
        when {
            hasPassword -> builder
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setNegativeButtonText(activity.getString(R.string.lock_use_password))
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> builder.setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            biometrics -> builder
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setNegativeButtonText(activity.getString(R.string.action_cancel))
            else -> @Suppress("DEPRECATION") builder.setDeviceCredentialAllowed(true)
        }
        authenticating = true
        prompt.authenticate(builder.build())
    }

    private fun deviceSecure(context: Context) =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    private fun hash(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256))
            .encoded

    private fun ByteArray.b64() = Base64.encodeToString(this, Base64.NO_WRAP)

    private fun String.unb64() = Base64.decode(this, Base64.NO_WRAP)

    companion object {
        const val PRIVATE = "private"

        /** Uygulama parolasının kendisini ayarlama izni (ayarlar). */
        const val APP_PASSWORD = "app_password"

        /** Bu sonuçlarda parolaya geçilir: "Parola kullan" ya da parmak izi geçici/kalıcı olarak kilitlendi. */
        internal val USE_PASSWORD_ERRORS = setOf(
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_LOCKOUT,
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
        )
        private const val KEY_HASH = "password_hash"
        private const val KEY_SALT = "password_salt"
        private const val ITERATIONS = 210_000
        private const val MAX_ATTEMPTS = 5
        private const val LOCKOUT_MS = 30_000L
        private const val MAX_LOCKOUT_MS = 60 * 60_000L
        private const val KEY_FAILED = "failed_attempts"
        private const val KEY_ROUND = "lockout_round"
        private const val KEY_UNTIL = "lockout_until"
        private const val KEY_STARTED = "lockout_started"
        const val MIN_PASSWORD_LENGTH = 4

        fun profileKey(id: String) = "profile:$id"
    }
}
