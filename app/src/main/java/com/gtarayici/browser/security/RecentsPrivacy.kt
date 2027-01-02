package com.gtarayici.browser.security

import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Ekran görüntüsü engeli ve "son uygulamalar" önizlemesi. İkisi ayrıdır: kullanıcı gizli sekmede ekran görüntüsüne izin verse
 * de sayfa son uygulamalarda görünmez. Android 13'ten eskisinde bunun tek yolu, uygulamadan çıkarken pencereyi güvenli yapmaktır.
 */
class RecentsPrivacy(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private var secure = false
    private var hidden = false
    private var away = false

    init {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) activity.lifecycle.addObserver(this)
    }

    /** [secure]: ekran görüntüsü de alınamaz. [hidden]: son uygulamalarda içerik görünmez. */
    fun update(secure: Boolean, hidden: Boolean) {
        this.secure = secure
        this.hidden = hidden
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!hidden && !secure)
        apply()
    }

    override fun onPause(owner: LifecycleOwner) {
        away = true
        apply()
    }

    override fun onResume(owner: LifecycleOwner) {
        away = false
        apply()
    }

    private fun apply() {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (secure || (hidden && away)) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
    }
}
