package com.gtarayici.browser.reflex

import com.gtarayici.browser.search.LocalHosts
import com.gtarayici.browser.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineSession.LoadUrlFlags
import mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse

/**
 * Şüpheli bağlantıyı açmadan önce durur ve kullanıcıya sorar. Karar kullanıcınındır: "Yine de aç" denen site,
 * uygulama kapanana kadar yeniden sorulmaz.
 */
class ReflexGuard(
    private val settings: AppSettings,
    private val stats: ReflexStats,
    private val store: () -> BrowserStore,
    /** Site zararlı siteler listesinde mi. */
    private val listed: (host: String) -> Boolean,
    /** Sekmenin açacağı sayfa hiç yüklenmedi (boş kalan sekme kapatılır). */
    private val onNotLoaded: (tabId: String, url: String) -> Unit,
) {
    data class Warning(val tabId: String, val url: String, val host: String, val risk: LinkRisk)

    /** Sekme → bekleyen uyarı (arka planda açılan sekmenin uyarısı, sekmeye geçilince gösterilir). */
    private val _warnings = MutableStateFlow<Map<String, Warning>>(emptyMap())
    val warnings: StateFlow<Map<String, Warning>> = _warnings.asStateFlow()

    private val accepted = HashSet<String>()

    /** Motorun "tehlikeli site" sayfasındaki "Yine de aç" düğmesinin tek kullanımlık anahtarları. */
    private val passes = LinkedHashMap<String, String>()

    fun intercept(session: EngineSession, url: String, subframe: Boolean): InterceptionResponse? {
        if (!settings.linkGuard.value || !url.startsWith("http", ignoreCase = true)) return null
        val host = LocalHosts.hostOf(url).lowercase()
        if (host in accepted) return null
        // Güvenli bir sayfaya gömülmüş zararlı çerçeve sorulmadan boş bırakılır.
        if (subframe) return if (listed(host)) InterceptionResponse.Deny.also { stats.warned() } else null
        val risk = LinkRisk.of(url) ?: if (listed(host)) LinkRisk(LinkRisk.Reason.LISTED) else return null
        val tab = store().state.findTabOrCustomTab(session) ?: return null
        _warnings.update { it + (tab.id to Warning(tab.id, url, host, risk)) }
        stats.warned()
        return InterceptionResponse.Deny
    }

    fun proceed(warning: Warning) {
        accepted += warning.host
        _warnings.update { it - warning.tabId }
        session(warning.tabId)?.loadUrl(warning.url, flags = LoadUrlFlags.select(LoadUrlFlags.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE))
    }

    fun goBack(warning: Warning) {
        _warnings.update { it - warning.tabId }
        onNotLoaded(warning.tabId, warning.url)
    }

    /** Tehlikeli site sayfası gösterilirken üretilir; web siteleri bu anahtarı göremez, yani uyarıyı kendileri geçemez. */
    fun issuePass(url: String): String {
        val token = java.util.UUID.randomUUID().toString()
        passes[token] = url
        while (passes.size > MAX_PASSES) passes.remove(passes.keys.first())
        stats.warned()
        return token
    }

    /** "Yine de aç": anahtar geçerliyse site, motorun tehlikeli site denetimi bir kez atlanarak yüklenir. */
    fun interceptPass(session: EngineSession, url: String): InterceptionResponse? {
        if (!url.startsWith("$PASS_SCHEME:")) return null
        passes.remove(url.substringAfter(':').trim('/'))?.let { target ->
            session.loadUrl(
                target,
                flags = LoadUrlFlags.select(LoadUrlFlags.BYPASS_CLASSIFIER, LoadUrlFlags.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE),
            )
        }
        return InterceptionResponse.Deny
    }

    private fun session(tabId: String) = store().state.findTabOrCustomTab(tabId)?.engineState?.engineSession

    companion object {
        const val PASS_SCHEME = "gtarayici-devam"
        private const val MAX_PASSES = 20
    }
}
