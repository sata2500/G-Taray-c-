package com.gtarayici.browser.passwords

import android.os.SystemClock
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.settings.AppSettings

/**
 * Tarayıcıda parola doldurulmadan önce sorulan kimlik. Aynı hesap için bir dakika içinde yeniden sorulmaz: kimi site kullanıcı
 * adını ve parolayı ayrı sayfalarda ister. Telefonda hiçbir kilit yoksa sorulacak bir şey de yoktur.
 */
class FillGuard(private val lock: AppLock, private val settings: AppSettings) {
    private var lastGuid: String? = null
    private var lastAt = 0L

    fun ask(activity: FragmentActivity, guid: String, account: String, onAllowed: () -> Unit) {
        val fresh = guid == lastGuid && SystemClock.elapsedRealtime() - lastAt < KEEP_MS
        if (!settings.authBeforeFill.value || fresh || !lock.canLock(activity)) return onAllowed()
        lock.lock(KEY)
        lock.authenticate(activity, KEY, activity.getString(R.string.fill_auth_title), subtitle = account) { ok ->
            lock.lock(KEY)
            if (!ok) return@authenticate
            lastGuid = guid
            lastAt = SystemClock.elapsedRealtime()
            onAllowed()
        }
    }

    /** Uygulamadan çıkılınca süre beklenmez. */
    fun forget() {
        lastGuid = null
    }

    private companion object {
        const val KEY = "fill_login"
        const val KEEP_MS = 60_000L
    }
}
