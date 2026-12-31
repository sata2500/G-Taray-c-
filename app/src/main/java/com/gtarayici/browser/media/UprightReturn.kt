package com.gtarayici.browser.media

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.view.OrientationEventListener

/**
 * Tam ekran videodan çıkınca ekranın yan kalmaması.
 *
 * Ekranı video için uygulama döndürür, çıkışta serbest bırakır. Telefon düz bir yerde yatıyorsa yön algılayıcısı hiçbir
 * yön bildirmez ve Android son yönü, yani yanı korur. Bu yüzden dik başlanmışsa çıkışta kısa süre dik istenir. Telefon
 * gerçekten yan tutuluyorsa dokunulmaz.
 */
class UprightReturn(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private var startedUpright = false
    private var asked = false

    /** İlk gerektiğinde kurulur: etkinlik oluşturulmadan sistem hizmetlerine erişilemez. */
    private var sensor: OrientationEventListener? = null

    private fun sensor() = sensor ?: object : OrientationEventListener(activity, SensorManager.SENSOR_DELAY_UI) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees != ORIENTATION_UNKNOWN) decide(sideways = isSideways(degrees))
        }
    }.also { sensor = it }

    private val lying = Runnable { decide(sideways = false) }
    private val release = Runnable {
        if (asked) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        asked = false
    }

    private val upright get() = activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Tam ekrana geçiliyor: ekran henüz dönmeden çağrılmalı. */
    fun entered() {
        // Çıkıştan hemen sonra yeniden girildiyse ekran hâlâ dönüyor olabilir; ilk girişteki bilgi korunur.
        startedUpright = upright || asked
        cancel()
        asked = false
    }

    /** Tam ekrandan çıkıldı (yön kısıtı kaldırıldıktan sonra). */
    fun left() {
        cancel()
        if (!startedUpright || upright) return
        sensor().run { if (canDetectOrientation()) enable() }
        handler.postDelayed(lying, WAIT_MS)
    }

    fun cancel() {
        sensor?.disable()
        handler.removeCallbacks(lying)
        handler.removeCallbacks(release)
    }

    private fun decide(sideways: Boolean) {
        cancel()
        if (sideways || activity.isFinishing || activity.isInPictureInPictureMode) return
        asked = true
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        handler.postDelayed(release, RELEASE_MS)
    }

    companion object {
        private const val WAIT_MS = 220L
        private const val RELEASE_MS = 1_200L

        /** Telefon yan mı tutuluyor (Android'in kendi eşiklerine yakın). */
        fun isSideways(degrees: Int) = degrees in 60..120 || degrees in 240..300
    }
}
