package com.gtarayici.browser.tor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse

/**
 * Gizli sekmede sayfa açılmadan önceki son denetim: istenen yol (Tor ya da yalnızca gizli sekmelerde VPN) hazır değilse
 * yükleme durdurulur, hazır olunca kaldığı yerden açılır. Yönlendirmeyi yapan eklenti uygulamadan biraz sonra açılır;
 * bu denetim olmadan o kısa arada açılan gizli sayfa doğrudan bağlanırdı.
 */
class TorGate(
    private val store: () -> BrowserStore,
    private val tor: () -> TorManager,
    private val router: ProxyRouter,
    private val load: (tabId: String, url: String) -> Unit,
) {
    private val _waiting = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Bekletilen sayfalar: sekme → adres. */
    val waiting: StateFlow<Map<String, String>> = _waiting.asStateFlow()

    /** Bekleyen sayfadan vazgeçildi. */
    fun cancel(tabId: String) = _waiting.update { it - tabId }

    fun open(): Boolean = router.isPrivateReady && (!tor().enabled || tor().status.value is TorStatus.Connected)

    fun intercept(session: EngineSession, url: String, subframe: Boolean): InterceptionResponse? {
        if (!url.startsWith("http", ignoreCase = true) && !url.startsWith("ws", ignoreCase = true)) return null
        if (open()) return null
        val tab = store().state.tabs.firstOrNull { it.engineState.engineSession === session } ?: return null
        if (!tab.content.private) return null
        if (!subframe) _waiting.update { it + (tab.id to url) }
        return InterceptionResponse.Deny
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(router.privateReady, tor().status) { _, _ -> open() }.distinctUntilChanged().collect { ready ->
                if (!ready) return@collect
                val held = _waiting.getAndUpdate { emptyMap() }
                val open = store().state.tabs.mapTo(HashSet()) { it.id }
                held.forEach { (tabId, url) -> if (tabId in open) load(tabId, url) }
            }
        }
    }
}
