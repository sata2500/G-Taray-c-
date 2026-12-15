package com.gtarayici.browser.tabs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.state.CustomTabSessionState
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.window.WindowRequest
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.lib.state.ext.flow

/**
 * Sayfaların yeni pencere isteklerini karşılar: `target="_blank"` bağlantıları, `window.open` ve
 * "Google ile giriş" gibi giriş pencereleri yeni bir sekmede açılır; `window.close()` sekmeyi kapatır.
 *
 * Motorda çoklu pencere açık (Components: supportMultipleWindows) ama bu istekler karşılanmazsa
 * GeckoView yeni pencereyi hiç açmaz ve bağlantıya dokunmak hiçbir şey yapmaz.
 *
 * Yeni sekme açan sekmenin profilinde (contextId), gizliliğinde ve sekme grubunda açılır; böylece giriş
 * penceresi aynı çerezleri görür ve profil ayrımı bozulmaz. Uygulama genelinde tek örnek çalışır
 * (her pencere kendi gözlemcisini kursaydı aynı istek iki kez işlenirdi).
 */
class WindowRequests(
    private val store: BrowserStore,
    private val tabsUseCases: TabsUseCases,
    private val scope: CoroutineScope,
    /** Yüklü web uygulamasından (özel sekme) açılan pencere tarayıcıda gösterilsin diye çağrılır. */
    private val showInBrowser: () -> Unit,
) {
    fun start() {
        scope.launch {
            store.flow()
                .map { state ->
                    (state.tabs + state.customTabs).filter { it.content.windowRequest != null }
                }
                .distinctUntilChanged { old, new -> old.map { it.id to it.content.windowRequest } == new.map { it.id to it.content.windowRequest } }
                .collect { tabs -> tabs.forEach { handle(it) } }
        }
    }

    private fun handle(tab: SessionState) {
        val request = tab.content.windowRequest ?: return
        // Önce tüketilir: aynı istek bir sonraki durum güncellemesinde yeniden işlenmesin.
        store.dispatch(ContentAction.ConsumeWindowRequestAction(tab.id))
        when (request.type) {
            WindowRequest.Type.OPEN -> open(tab, request)
            WindowRequest.Type.CLOSE -> close(tab)
        }
    }

    private fun open(tab: SessionState, request: WindowRequest) {
        val fromWebApp = tab is CustomTabSessionState
        tabsUseCases.addTab(
            url = request.url,
            selectTab = true,
            // Ebeveyn sekme yalnızca normal sekmeler için anlamlıdır; sekme grubuna katılma bununla olur.
            parentId = if (fromWebApp) null else tab.id,
            contextId = tab.contextId,
            engineSession = request.prepare(),
            private = tab.content.private,
        )
        request.start()
        if (fromWebApp) showInBrowser()
    }

    private fun close(tab: SessionState) {
        // Yalnızca sayfanın kendi açtığı pencereler kapatılabilir (window.close kuralı); GeckoView bunu
        // denetler. Yüklü web uygulamasının kendi penceresi buradan kapatılmaz.
        if (tab is CustomTabSessionState) return
        tabsUseCases.removeTab(tab.id)
    }
}
