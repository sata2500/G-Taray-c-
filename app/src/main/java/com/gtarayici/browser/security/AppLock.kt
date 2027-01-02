package com.gtarayici.browser.security

import com.gtarayici.browser.components
import com.gtarayici.browser.ui.feedback.UiText
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Uygulama kilidi. Kilitli profiller ve (isteğe bağlı) gizli sekmeler, uygulama her arka plana
 * gittiğinde yeniden kilitlenir.
 *
 * Açma yöntemleri:
 * - Uygulama parolası/PIN'i ayarlıysa: parola veya (varsa) parmak izi / yüz tanıma.
 * - Ayarlı değilse: parmak izi / yüz tanıma veya cihazın ekran kilidi (PIN, desen, şifre).
 *
 * Parola hiçbir zaman düz metin saklanmaz; PBKDF2 özeti tutulur (bkz. [PasswordHash]).
 */
class AppLock(context: Context) {
    private val app = context.applicationContext

    /**
     * Telefon genelinde doldurma kendi sürecinde çalışır ve aynı parolayı sorar: kayıt her okunuşta diskteki son hâliyle
     * alınır, yoksa deneme sınırı iki süreçte ayrı ayrı sayılırdı.
     */
    @Suppress("DEPRECATION")
    private val prefs get() = app.getSharedPreferences("gtarayici_lock", Context.MODE_MULTI_PROCESS)
    private val resolver = context.contentResolver

    /** Parola denemeleri sırayla yapılır; aynı anda birden çok deneme sınırı aşamaz. */
    private val attempts = Mutex()

    /** Bu oturumda kilidi açılmış alanlar ("profile:<id>" veya "private"). */
    private val unlocked = mutableStateMapOf<String, Boolean>()

    private val later = android.os.Handler(android.os.Looper.getMainLooper())
    private val pending = HashMap<String, Runnable>()

    /** Kimlik doğrulama ekranı açıkken uygulama arka plana geçmiş sayılmaz. */
    @Volatile var authenticating = false
        private set

    var hasPassword by mutableStateOf(prefs.contains(KEY_HASH))
        private set

    // Hatalı deneme sayısı ve bekleme süresi diske yazılır: uygulamayı kapatıp açmak sayacı sıfırlamaz.
    private val failedAttempts get() = prefs.getInt(KEY_FAILED, 0)
    private val lockoutRound get() = prefs.getInt(KEY_ROUND, 0)

    fun isUnlocked(key: String): Boolean = unlocked[key] == true

    fun lockAll() {
        unlocked.clear()
        finishPasswordRequest(false)
    }

    /** Tek bir alanı yeniden kilitler (ör. gizli sekmelerden çıkınca gizli sekmeler). */
    fun lock(key: String) {
        unlocked.remove(key)
    }

    /** Sayfadan çıkıldıktan kısa süre sonra kilitler; o arada geri dönen ([keep]) yeniden doğrulamaz. */
    fun lockLater(key: String) {
        pending.remove(key)?.let(later::removeCallbacks)
        val work = Runnable { pending.remove(key); lock(key) }
        pending[key] = work
        later.postDelayed(work, LOCK_LATER_MS)
    }

    fun keep(key: String) {
        pending.remove(key)?.let(later::removeCallbacks)
    }

    fun hasBiometrics(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    /** Herhangi bir kilit yöntemi kullanılabilir mi (parola, biyometri veya ekran kilidi)? */
    fun canLock(context: Context): Boolean = hasPassword || hasBiometrics(context) || deviceSecure(context)

    // --- Parola -------------------------------------------------------------------------

    /** Özet hesaplamak bilerek yavaştır; ana iş parçacığında yapılmaz. */
    suspend fun setPassword(password: String) {
        store(withContext(Dispatchers.Default) { PasswordHash.create(password) })
        hasPassword = true
    }

    private fun store(hash: PasswordHash) = prefs.edit {
        putString(KEY_SALT, hash.salt.b64())
        putString(KEY_HASH, hash.hash.b64())
        putInt(KEY_ITERATIONS, hash.iterations)
    }

    fun removePassword() {
        prefs.edit { remove(KEY_HASH).remove(KEY_SALT).remove(KEY_ITERATIONS) }
        hasPassword = false
    }

    private fun stored(): PasswordHash? {
        val salt = prefs.getString(KEY_SALT, null)?.unb64() ?: return null
        val hash = prefs.getString(KEY_HASH, null)?.unb64() ?: return null
        return PasswordHash(salt, hash, prefs.getInt(KEY_ITERATIONS, PasswordHash.LEGACY_ITERATIONS))
    }

    private fun clock() = Lockout.Clock(
        elapsed = SystemClock.elapsedRealtime(),
        bootCount = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0),
    )

    /**
     * Kalan bekleme süresi (sn). Art arda 5 hatalı denemeden sonra 30 sn beklenir; her yeni 5 hatada süre ikiye
     * katlanır (en çok 1 saat). Telefonun saatini değiştirmek süreyi etkilemez (bkz. [Lockout]).
     */
    fun lockoutSeconds(): Int {
        val length = prefs.getLong(KEY_LOCK_LENGTH, 0L)
        if (length <= 0L) return 0
        val lockout = Lockout(length, prefs.getLong(KEY_LOCK_ELAPSED, 0L), prefs.getInt(KEY_LOCK_BOOT, -1))
        val now = clock()
        if (!lockout.sameBoot(now)) save(lockout.restartedAt(now))
        // Yukarı yuvarlanır: "0 saniye bekleyin" denip deneme reddedilmesin.
        return ((lockout.remaining(now) + 999) / 1000).toInt()
    }

    private fun save(lockout: Lockout) = prefs.edit(commit = true) {
        putLong(KEY_LOCK_LENGTH, lockout.lengthMs)
        putLong(KEY_LOCK_ELAPSED, lockout.startedElapsed)
        putInt(KEY_LOCK_BOOT, lockout.bootCount)
    }

    suspend fun unlockWithPassword(key: String, password: String): Boolean =
        tryPassword(password).also { if (it) unlocked[key] = true }

    /** Parolayı deneme sınırıyla denetler; uygulama parolası sorulan her yer (ayarlar dahil) bunu kullanır. */
    suspend fun tryPassword(password: String): Boolean = attempts.withLock {
        if (lockoutSeconds() > 0) return false
        val stored = stored() ?: return false
        // Deneme, sonucu beklenmeden sayılır: hesap sürerken uygulamayı kapatmak hakkı geri vermez.
        val failed = failedAttempts + 1
        prefs.edit(commit = true) { putInt(KEY_FAILED, failed) }
        if (withContext(Dispatchers.Default) { stored.matches(password) }) {
            prefs.edit(commit = true) {
                remove(KEY_FAILED).remove(KEY_ROUND).remove(KEY_LOCK_LENGTH).remove(KEY_LOCK_ELAPSED).remove(KEY_LOCK_BOOT)
            }
            if (stored.outdated) store(withContext(Dispatchers.Default) { PasswordHash.create(password) })
            return true
        }
        if (failed >= MAX_ATTEMPTS) {
            val now = clock()
            val round = lockoutRound
            save(Lockout(Lockout.length(round), now.elapsed, now.bootCount))
            prefs.edit(commit = true) { putInt(KEY_ROUND, round + 1).putInt(KEY_FAILED, 0) }
        }
        false
    }

    // --- Biyometri ----------------------------------------------------------------------

    /** Parola penceresi bekleyen doğrulama; pencereyi arayüz gösterir (bkz. UnlockDialog). */
    class PasswordRequest(val key: String, val title: String, val subtitle: String?, val onResult: (Boolean) -> Unit)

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
        subtitle: String? = null,
        onResult: (Boolean) -> Unit,
    ) {
        if (isUnlocked(key)) return onResult(true)
        val biometrics = hasBiometrics(activity)
        val askPassword = {
            if (passwordField) onResult(false) else passwordRequest = PasswordRequest(key, title, subtitle, onResult)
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
            .setSubtitle(subtitle ?: activity.getString(R.string.lock_subtitle))
            // Yüz tanındıktan sonra ayrıca "Onayla" beklenmez.
            .setConfirmationRequired(false)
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
        private const val LOCK_LATER_MS = 60_000L
        private const val KEY_HASH = "password_hash"
        private const val KEY_SALT = "password_salt"
        private const val KEY_ITERATIONS = "password_iterations"
        private const val MAX_ATTEMPTS = 5
        private const val KEY_FAILED = "failed_attempts"
        private const val KEY_ROUND = "lockout_round"
        private const val KEY_LOCK_LENGTH = "lockout_length"
        private const val KEY_LOCK_ELAPSED = "lockout_elapsed"
        private const val KEY_LOCK_BOOT = "lockout_boot"
        const val MIN_PASSWORD_LENGTH = 4

        fun profileKey(id: String) = "profile:$id"
    }
}
