package com.gtarayici.browser.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics

/**
 * Uygulama simgesi. Android simgeyi değiştirtmez; her renk manifestte ayrı bir başlatıcı girdisidir ve her an yalnızca
 * biri açıktır. Seçim bu yüzden ayarlarda değil sistemde durur.
 */
enum class AppIcon(private val entry: String, val label: Int, val background: Int, val foreground: Int) {
    ORIGINAL("MainActivity", R.string.icon_original, R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground),
    NIGHT("IconNight", R.string.icon_night, R.drawable.ic_icon_night_background, R.drawable.ic_icon_night_foreground),
    LIGHT("IconLight", R.string.icon_light, R.drawable.ic_icon_light_background, R.drawable.ic_icon_light_foreground),
    SUNSET("IconSunset", R.string.icon_sunset, R.drawable.ic_icon_sunset_background, R.drawable.ic_icon_sunset_foreground),
    FOREST("IconForest", R.string.icon_forest, R.drawable.ic_icon_forest_background, R.drawable.ic_icon_forest_foreground),
    ;

    private fun component(context: Context) = ComponentName(context.packageName, "com.gtarayici.browser.$entry")

    companion object {
        fun current(context: Context): AppIcon = entries.firstOrNull {
            it != ORIGINAL && context.packageManager.getComponentEnabledSetting(it.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: ORIGINAL

        /** Seçilmiş, uygulama arka plana geçince uygulanacak simge. */
        var pending by mutableStateOf<AppIcon?>(null)
            private set

        /** Simge değişince Android açık pencereyi kapatır (sekmeler kalır); kapanış "uygulamadan çıkıldı" sayılmasın. */
        var switching = false
            private set

        fun choose(context: Context, icon: AppIcon) {
            pending = icon.takeIf { it != current(context) }
        }

        /** Uygulama arka plana geçince çağrılır; ekranda başka bir uygulamanın penceresi (ör. fotoğraf seçici) varsa beklenir. */
        fun applyPending(activity: Activity) {
            val icon = pending ?: return
            val task = activity.getSystemService(ActivityManager::class.java)?.appTasks?.mapNotNull { it.taskInfo }?.firstOrNull { it.number == activity.taskId }
            if (task != null && task.topActivity?.packageName != activity.packageName) return
            pending = null
            switching = true
            set(activity.applicationContext, icon)
        }

        @Suppress("DEPRECATION")
        private val ActivityManager.RecentTaskInfo.number: Int
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) taskId else id

        fun opened() {
            switching = false
        }

        /** Önce yenisi açılır, sonra ötekiler kapanır: arada simgesiz (açılamayan) bir an kalmaz. */
        private fun set(context: Context, icon: AppIcon): Boolean = runCatching {
            val manager = context.packageManager
            fun state(of: AppIcon, value: Int) = manager.setComponentEnabledSetting(of.component(context), value, PackageManager.DONT_KILL_APP)
            state(icon, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            entries.filter { it != icon }.forEach { state(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED) }
            // Uzun basınca çıkan kısayollar başlatıcı girdisine bağlıdır; yenisine taşınır.
            AppShortcuts.publish(context)
        }.onFailure { Diagnostics.error("uygulama simgesi", it) }.isSuccess
    }
}
