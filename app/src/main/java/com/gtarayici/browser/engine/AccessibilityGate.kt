package com.gtarayici.browser.engine

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.MainThread
import com.gtarayici.browser.diagnostics.Diagnostics
import org.mozilla.geckoview.GeckoRuntime

/**
 * Gecko'nun erişilebilirlik katmanını yalnızca sayfayı okuyan bir hizmet varken açık tutar.
 *
 * Gecko, telefonda herhangi bir erişilebilirlik hizmeti açıksa her sayfa için ekran okuyucu ağacı kurar. Oysa arama
 * kaydı gibi uygulamalar hizmeti ekranla ilgilenmeden açar; her sayfa boşuna bellek ve işlemci harcar (ölçüm: üç sayfada
 * ~28 MB, uygulama benzeri sayfada %12 yavaş açılış). Ekran okuyucu, içerik okuyan ya da olay dinleyen bir hizmet varsa
 * katman açıktır; listede görünmeyen bir araç (ör. test aracı) sayfanın ağacını istediği anda da açılır.
 */
class AccessibilityGate(context: Context, private val runtime: () -> GeckoRuntime) {
    private val manager = context.getSystemService(AccessibilityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var asked = false
    private var open: Boolean? = null

    @MainThread
    fun start() {
        manager.addAccessibilityStateChangeListener { update() }
        manager.addTouchExplorationStateChangeListener { update() }
        if (Build.VERSION.SDK_INT >= 33) manager.addAccessibilityServicesStateChangeListener { handler.post(::update) }
        update()
    }

    /** [view] sayfanın görünümüdür: bir araç ekran ağacını gezerken buraya uğrarsa sayfa içeriği de açılır. */
    fun watch(view: View) {
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (!asked) handler.post {
                    asked = true
                    update()
                }
            }
        }
    }

    private fun update() {
        val needed = asked || manager.isTouchExplorationEnabled ||
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { readsPages(it.eventTypes, it.capabilities) }
        if (needed == open) return
        open = needed
        if (!needed) return GeckoPrefs.set(PREF, FORCE_DISABLED)
        GeckoPrefs.clear(PREF) {
            // Motor durumu yalnızca telefonun ayarı değişince yeniden okur; bu resmî ayar okumayı hemen yaptırır.
            handler.post {
                runtime().settings.setForceEnableAccessibility(true)
                runtime().settings.setForceEnableAccessibility(false)
            }
        }
        Diagnostics.log("sayfa erişilebilirliği açıldı", "motor")
    }

    companion object {
        private const val PREF = "accessibility.force_disabled"
        private const val FORCE_DISABLED = 1

        /** Hizmet ekrandaki olayları dinliyor ya da pencere içeriğini okuyabiliyor mu? */
        internal fun readsPages(eventTypes: Int, capabilities: Int) =
            eventTypes != 0 || capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0
    }
}
