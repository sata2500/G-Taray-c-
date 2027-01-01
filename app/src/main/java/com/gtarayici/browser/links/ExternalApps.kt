package com.gtarayici.browser.links

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.search.ExternalUrls
import com.gtarayici.browser.engine.PageLimits
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.CustomTabSessionState
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineSession.LoadUrlFlags
import mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse
import mozilla.components.feature.app.links.AppLinksUseCases

/**
 * Bağlantıları telefondaki uygulamalarda açar: Play Store, YouTube, WhatsApp, harita, telefon…
 *
 * Uygulamayı bulmayı Mozilla'nın bileşeni yapar (niyeti temizler: belirli bir ekran, seçici ya da izin bayrağı taşıyamaz).
 * Ne zaman sorulacağına [AppLinkRules] karar verir; soru [prompt] ile arayüzde gösterilir.
 */
class ExternalApps(
    private val context: Context,
    private val settings: AppSettings,
    private val messenger: Messenger,
    private val store: () -> BrowserStore,
    /** Sekmenin açacağı sayfa hiç yüklenmedi (boş kalan sekme kapatılır). */
    private val onNotLoaded: (tabId: String, url: String) -> Unit,
) {
    /** Kullanıcıya sorulan bağlantı. */
    data class Prompt(
        val tabId: String,
        val url: String,
        val intent: Intent,
        val appName: String,
        /** Tek bir uygulama belliyse paket adı; birden çok uygulama açabiliyorsa null (Android seçtirir). */
        val packageName: String?,
        /** "Tarayıcıda kal" denince açılacak web adresi. */
        val webUrl: String?,
        val private: Boolean,
        /** Uygulama yüklü değil; mağazadaki sayfası açılacak. */
        val install: Boolean,
    )

    /** Menüdeki "uygulamada aç" için. */
    class Target(val appName: String, val intent: Intent)

    private val useCases by lazy { AppLinksUseCases(context, launchInApp = { true }) }

    private val _prompt = MutableStateFlow<Prompt?>(null)
    val prompt: StateFlow<Prompt?> = _prompt.asStateFlow()

    /** Sekme ve uygulama → kullanıcının "tarayıcıda kal" dediği an. */
    private val declined = HashMap<String, Long>()
    private var lastOpened: Pair<String?, Long> = null to -REOPEN_GUARD_MS

    /** Bağlantıyı bir uygulama açacaksa (ya da sorulacaksa) yüklemeyi durduran yanıt, yoksa null. */
    fun intercept(session: EngineSession, request: LinkRequest): InterceptionResponse? {
        val mode = settings.appLinks.value
        if (!AppLinkRules.shouldLookUp(request, mode)) return null
        // Aşırı uzun adres başka uygulamaya sorulamaz (Android uygulamayı kapatır).
        if (request.url.length > PageLimits.SHARE) return if (AppLinkRules.isWeb(request.url)) null else InterceptionResponse.Deny
        val tab = store().state.findTabOrCustomTab(session)
        val full = request.copy(from = tab?.content?.url, private = tab?.content?.private ?: request.private)
        // Hem açık sayfayla hem de yönlendiren adresle aynı siteyse gezinme tarayıcıda sürer.
        if (!AppLinkRules.shouldLookUp(full, mode)) return null
        val web = AppLinkRules.isWeb(full.url)
        val redirect = runCatching { useCases.appLinkRedirectIncludeInstall(full.url) }.getOrNull()
        val fallback = redirect?.fallbackUrl?.takeIf { ExternalUrls.isAllowed(it) }
        val app = redirect?.appIntent

        if (app == null) {
            if (web) return null
            // Uygulama yok: önce sitenin gösterdiği web sayfası, sonra mağaza, en son açıklama.
            val page = fallback ?: AppLinkRules.marketWebUrl(full.url)
            if (page != null) return InterceptionResponse.Url(page)
            val market = redirect?.marketplaceIntent?.takeIf { it.resolveActivity(context.packageManager) != null }
            if (market == null) {
                if (full.gesture) messenger.info(UiText.res(R.string.applink_no_app))
                return InterceptionResponse.Deny
            }
            return ask(tab, full, Prompt(tab?.id ?: return InterceptionResponse.Deny, full.url, market, "", null, null, full.private, install = true))
        }

        val packageName = app.component?.packageName
        val key = "${tab?.id}|${packageName ?: AppLinkRules.schemeOf(full.url)}"
        val now = SystemClock.elapsedRealtime()
        // Kullanıcı bu sekmede aynı uygulamayı istemediyse yeniden sorulmaz; düğmeye kendisi basarsa sorulur.
        if (now - (declined[key] ?: -DECLINE_MS) < DECLINE_MS && (web || !full.gesture)) {
            return if (web) null else fallback?.let { InterceptionResponse.Url(it) } ?: InterceptionResponse.Deny
        }
        // Uygulama bağlantıyı hemen geri gönderirse döngüye girilmez.
        if (packageName != null && lastOpened.first == packageName && now - lastOpened.second < REOPEN_GUARD_MS) {
            return if (web) null else InterceptionResponse.Deny
        }

        val allowed = packageName != null && packageName in settings.appLinksAllowed.value
        val prompt = Prompt(
            tabId = tab?.id ?: return if (web) null else InterceptionResponse.Deny,
            url = full.url,
            intent = app,
            appName = if (packageName != null) redirect.appName else "",
            packageName = packageName,
            webUrl = if (web) full.url else fallback ?: AppLinkRules.marketWebUrl(full.url),
            private = full.private,
            install = false,
        )
        return when (AppLinkRules.decide(full, mode, allowed)) {
            AppLinkRules.Decision.IGNORE -> null
            AppLinkRules.Decision.ASK -> ask(tab, full, prompt)
            AppLinkRules.Decision.OPEN -> {
                // Arka plandaki sekme uygulama açamaz.
                if (!visible(tab)) return if (web) null else InterceptionResponse.Deny
                launch(prompt)
                InterceptionResponse.Deny
            }
        }
    }

    private fun ask(tab: SessionState?, request: LinkRequest, prompt: Prompt): InterceptionResponse? {
        if (!visible(tab)) return if (AppLinkRules.isWeb(request.url)) null else InterceptionResponse.Deny
        _prompt.value = prompt
        return InterceptionResponse.Deny
    }

    private fun visible(tab: SessionState?): Boolean =
        tab != null && (tab is CustomTabSessionState || store().state.selectedTabId == tab.id)

    /** Kullanıcı "uygulamada aç" dedi; [always] ise bu uygulama için bir daha sorulmaz. */
    fun accept(prompt: Prompt, always: Boolean) {
        _prompt.value = null
        if (always && prompt.packageName != null) settings.setAppLinksAllowed(settings.appLinksAllowed.value + prompt.packageName)
        launch(prompt)
    }

    /** Kullanıcı tarayıcıda kalmak istedi: varsa web sayfası açılır. */
    fun decline(prompt: Prompt) {
        _prompt.value = null
        declined["${prompt.tabId}|${prompt.packageName ?: AppLinkRules.schemeOf(prompt.url)}"] = SystemClock.elapsedRealtime()
        val session = store().state.findTabOrCustomTab(prompt.tabId)?.engineState?.engineSession
        if (prompt.webUrl != null && session != null) {
            val flags = if (prompt.webUrl == prompt.url) LoadUrlFlags.select(LoadUrlFlags.LOAD_FLAGS_BYPASS_LOAD_URI_DELEGATE) else LoadUrlFlags.none()
            session.loadUrl(prompt.webUrl, flags = flags)
        } else {
            onNotLoaded(prompt.tabId, prompt.url)
        }
    }

    /** Pencere seçim yapılmadan kapatıldı: hiçbir şey açılmaz. */
    fun dismiss(prompt: Prompt) {
        _prompt.value = null
        onNotLoaded(prompt.tabId, prompt.url)
    }

    private fun launch(prompt: Prompt) {
        lastOpened = prompt.packageName to SystemClock.elapsedRealtime()
        if (start(prompt.intent)) {
            onNotLoaded(prompt.tabId, prompt.url)
        } else {
            val web = prompt.webUrl
            if (web != null) decline(prompt) else messenger.info(UiText.res(R.string.applink_no_app))
        }
    }

    fun start(intent: Intent): Boolean = try {
        context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: android.content.ActivityNotFoundException) {
        Diagnostics.log("dış uygulama açılamadı (${e.javaClass.simpleName})", "bağlantı")
        false
    } catch (e: SecurityException) {
        Diagnostics.log("dış uygulama açılamadı (${e.javaClass.simpleName})", "bağlantı")
        false
    }

    /** Açık sayfayı açabilen uygulama (menüde gösterilir). */
    fun targetFor(url: String): Target? {
        if (!AppLinkRules.isWeb(url)) return null
        val redirect = runCatching { useCases.appLinkRedirect(url) }.getOrNull() ?: return null
        val intent = redirect.appIntent?.takeIf { it.component != null } ?: return null
        return Target(redirect.appName, intent)
    }

    private companion object {
        const val DECLINE_MS = 60 * 60 * 1000L
        const val REOPEN_GUARD_MS = 2_000L
    }
}
