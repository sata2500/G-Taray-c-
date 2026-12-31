package com.gtarayici.browser.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.engine.GeckoPrefs
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.settings.BatterySaverMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Telefonun pil durumu. */
data class PowerState(
    /** Yüzde; bilinmiyorsa -1. */
    val level: Int = -1,
    val charging: Boolean = false,
    /** Android'in kendi pil tasarrufu açık. */
    val systemSaver: Boolean = false,
)

/** Pil tasarrufunun ne zaman açılacağı (test edilebilir saf kural). */
object BatterySaverPolicy {
    const val LOW = 20

    fun active(mode: BatterySaverMode, power: PowerState): Boolean = when (mode) {
        BatterySaverMode.OFF -> false
        BatterySaverMode.ON -> true
        BatterySaverMode.AUTO -> !power.charging && (power.systemSaver || power.level in 0..LOW)
    }
}

/**
 * Pil azalınca sayfaların boşa harcadığı işi kısar. Açıkken:
 *  - Hareketli resimler (GIF) bir kez oynayıp durur; siteler "hareketi azalt" isteğini alır.
 *  - Arka plandaki sekmelerin zamanlayıcıları seyrekleşir (medya çalanlar hariç), 5 dakika bakılmayan sekme uyutulur.
 *  - Sessiz videolar kendiliğinden oynamaz.
 *  - 90/120 Hz ekranlarda tarayıcı 60 Hz'de çizer (BrowserActivity).
 */
class BatterySaver(
    private val context: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    private val _power = MutableStateFlow(PowerState())
    val power: StateFlow<PowerState> = _power.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    fun start() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = read(intent.takeIf { it.action == Intent.ACTION_BATTERY_CHANGED })
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }
        // Yalnızca sistemin gönderdiği bildirimler; ilk pil bildirimi kayıt anında hemen gelir.
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
            .getOrNull().let(::read)
        scope.launch {
            combine(settings.batterySaver, _power) { mode, power -> BatterySaverPolicy.active(mode, power) }
                .distinctUntilChanged()
                .collect(::apply)
        }
    }

    private fun read(battery: Intent?) {
        val before = _power.value
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        _power.value = PowerState(
            level = if (level >= 0 && scale > 0) level * 100 / scale else before.level,
            charging = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 } ?: before.charging,
            systemSaver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
        )
    }

    private fun apply(on: Boolean) {
        if (_active.value != on) Diagnostics.log("pil tasarrufu ${if (on) "açık" else "kapalı"} (%${_power.value.level})", "pil")
        _active.value = on
        PREFS.forEach { (name, value) -> if (on) GeckoPrefs.set(name, value) else GeckoPrefs.clear(name) }
    }

    private companion object {
        val PREFS = mapOf(
            "image.animation_mode" to "once",
            "ui.prefersReducedMotion" to 1,
            // Arka plan sekmelerinde: en sık 5 saniyede bir, saniyede en çok 10 ms (olağanı 1 saniye, 50 ms).
            "dom.min_background_timeout_value" to 5_000,
            "dom.min_background_timeout_value_without_budget_throttling" to 5_000,
            "dom.timeout.background_throttling_max_budget" to 10,
        )
    }
}
