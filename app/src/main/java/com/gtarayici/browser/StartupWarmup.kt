package com.gtarayici.browser

import android.app.Application
import android.content.Context
import android.graphics.text.LineBreakConfig
import android.os.Build
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Açılışta ana iş parçacığının bekleyeceği işler, süreç başlar başlamaz arka planda hazırlanır (telefonda ölçüldü):
 *  - ayar dosyaları diskten okunur; ana iş parçacığı ilk ayarı isterken beklemez,
 *  - sistemin dil verisi ve satır bölücüsü yüklenir; ilk ekrandaki ilk yazı bunun için ~20 ms bekliyordu.
 * Sonuç yalnızca zamanlamayı değiştirir: biri başarısız olursa iş her zamanki yerinde, gerektiğinde yapılır.
 */
internal object StartupWarmup {
    /** Açılışta ana iş parçacığında okunan ayar dosyaları. */
    private val PREFERENCES = listOf(
        "gtarayici_settings", "gtarayici_state", "gtarayici_profiles", "gtarayici_extensions", "gtarayici_sites",
        "gtarayici_vpn", "gtarayici_profile_vpn", "gtarayici_reflex", "gtarayici_filters", "gtarayici_tor", "gtarayici_lock",
        "gtarayici_weather", "gtarayici_feed", "gtarayici_accounts", "home_wallpaper",
    )

    fun start(context: Context) {
        // Yalnızca ana süreç: motorun sayfa süreçleri de aynı Application sınıfını başlatır.
        if (Application.getProcessName() != context.packageName) return
        // getSharedPreferences yalnızca okumayı başlatır, beklemez.
        PREFERENCES.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
        Thread({
            runCatching {
                val text = "Ara veya adres gir"
                val builder = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint().apply { textSize = 40f }, 400)
                // Compose satır bölme biçimini açıkça verir; sistem o zaman ayrıca dil etiketi tablosunu kurar
                // (telefonda 20-28 ms, ilk yazıda ana iş parçacığında). Aynı biçim verilmezse bu tablo hazırlanmaz.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    builder.setLineBreakConfig(
                        LineBreakConfig.Builder()
                            .setLineBreakStyle(LineBreakConfig.LINE_BREAK_STYLE_STRICT)
                            .setLineBreakWordStyle(LineBreakConfig.LINE_BREAK_WORD_STYLE_NONE)
                            .build(),
                    )
                }
                builder.build()
            }
        }, "gt-warmup").start()
    }
}
