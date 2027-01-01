package com.gtarayici.browser.sites

import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/**
 * Bir siteye özel ayarlar. [zoom] yüzde olarak yazı boyutu; null ise genel ayar kullanılır. [pip] küçük pencere
 * (resim içinde resim); null ise varsayılan kullanılır (müzik sitelerinde kapalı, diğerlerinde açık).
 * [quiet] sade sayfa (çerez kutularının reddi, uygulama bantlarının kaldırılması).
 * [ads] Reflex'in reklam engellemesi, [dark] karartma (ayar açıkken).
 */
data class SitePrefs(
    val zoom: Int? = null,
    val desktop: Boolean = false,
    val pip: Boolean? = null,
    val player: Boolean? = null,
    val quiet: Boolean = true,
    val ads: Boolean = true,
    val dark: Boolean = true,
) {
    val isDefault: Boolean get() = zoom == null && !desktop && pip == null && player == null && quiet && ads && dark
}

/** Müzik siteleri: uygulamadan çıkınca küçük pencere yerine yalnızca arka planda çalınır. */
object MusicSites {
    val HOSTS = listOf(
        "music.youtube.com", "open.spotify.com", "soundcloud.com", "music.apple.com", "deezer.com",
        "listen.tidal.com", "tidal.com", "music.amazon.com", "music.amazon.com.tr", "music.amazon.de",
        "fizy.com", "play.fizy.com", "muud.com.tr", "radiogarden.com", "radio.garden", "bandcamp.com",
    )

    /** Site adı ([SiteSettings.key] biçiminde, "www." olmadan) listedeki bir siteye veya alt alanına ait mi? */
    fun contains(host: String): Boolean = HOSTS.any { host == it || host.endsWith(".$it") }
}

/**
 * Masaüstü görünümünün siteleri. Görünüm değişince site çoğu zaman başka bir adrese geçer (m.youtube.com → youtube.com);
 * ikisi ayrı tutulsaydı, kapatma öbür adresin kaydını silmez ve sayfa yeniden masaüstüne dönerdi.
 */
object DesktopSites {
    private val MOBILE = setOf("m", "mobile", "mobil", "touch")

    /** Mobil adresin asıl adresi: "m.youtube.com" → "youtube.com", "tr.m.wikipedia.org" → "tr.wikipedia.org". */
    fun base(host: String): String {
        val parts = host.split('.')
        val at = parts.indexOfFirst { it in MOBILE }
        return if (at in 0..1 && parts.size - at >= 3) parts.filterIndexed { i, _ -> i != at }.joinToString(".") else host
    }

    fun isOn(sites: Map<String, SitePrefs>, host: String): Boolean =
        base(host).let { base -> sites.any { (site, prefs) -> prefs.desktop && base(site) == base } }

    /** Açma asıl adrese yazılır; kapatma sitenin bütün adreslerindeki kaydı siler. */
    fun set(sites: Map<String, SitePrefs>, host: String, on: Boolean): Map<String, SitePrefs> {
        val base = base(host)
        val cleared = sites.mapValues { (site, prefs) -> if (base(site) == base) prefs.copy(desktop = false) else prefs }
        val all = if (on) cleared + (base to (cleared[base] ?: SitePrefs()).copy(desktop = true)) else cleared
        return all.filterValues { !it.isDefault }
    }
}

/**
 * YouTube "masaüstü" seçimini kendi çerezinde de saklar: tarayıcı mobile dönse bile masaüstü sayfasını vermeyi sürdürür.
 * Seçimi, kendi sayfasındaki "Mobil" ve "Masaüstü" bağlantılarının kullandığı adres değiştirir. Başka sitede null.
 */
internal object YouTubeMobile {
    private val HOST = Regex("^https://(www\\.|m\\.)?youtube\\.com(?=[/?#]|$)", RegexOption.IGNORE_CASE)
    private val OWN = setOf("app", "persist_app", "noapp", "desktop_uri")

    fun address(url: String, desktop: Boolean): String? {
        val host = HOST.find(url) ?: return null
        val rest = url.substring(host.range.last + 1).substringBefore('#')
        val kept = rest.substringAfter('?', "").split('&').filter { it.isNotEmpty() && it.substringBefore('=') !in OWN }
        // Mobil seçimi yalnızca mobil adres kaydeder; "www" yönlendirir ama eski seçim çerezde kalır.
        return (if (desktop) "https://www.youtube.com" else "https://m.youtube.com") + rest.substringBefore('?').ifEmpty { "/" } + "?" + (kept + listOf(if (desktop) "app=desktop" else "app=m", "persist_app=1")).joinToString("&")
    }
}

/** Masaüstü görünümünü açar ya da kapatır; seçim siteye kaydedilir (bu siteye sonra başka sekmede de öyle girilir). */
fun com.gtarayici.browser.Components.switchDesktop(tabId: String, url: String, on: Boolean) {
    siteSettings.setDesktop(url, on)
    val address = YouTubeMobile.address(url, on)
    val session = store.state.findTabOrCustomTab(tabId)?.engineState?.engineSession
    if (address == null || session == null) {
        sessionUseCases.requestDesktopSite(on, tabId)
    } else {
        // Motorun kendi yenilemesi bu adresin önüne geçerdi: görünüm yenilemeden değişir, sayfa bir kez açılır.
        session.toggleDesktopMode(on, reload = false)
        session.loadUrl(address)
    }
}

/** Yazı boyutu adımları ve sınırları (saf, test edilebilir). */
object TextZoom {
    const val MIN = 50
    const val MAX = 300
    const val STEP = 10
    val CHOICES = listOf(80, 90, 100, 110, 120, 130, 150, 175, 200)

    fun step(current: Int, up: Boolean): Int = (current + if (up) STEP else -STEP).coerceIn(MIN, MAX)

    /** Motora verilecek çarpan: telefonun yazı ölçeği × seçilen yüzde. */
    fun factor(systemScale: Float, percent: Int): Float = systemScale * percent / 100f
}

/**
 * Siteye özel yazı boyutu ve masaüstü görünümü. Site adı "www." olmadan tutulur (www.example.com ve
 * example.com aynı sayılır). Profiller arasında ortaktır.
 */
class SiteSettings(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_sites", Context.MODE_PRIVATE)
    private val _sites = MutableStateFlow(load())
    val sites: StateFlow<Map<String, SitePrefs>> = _sites.asStateFlow()

    fun get(url: String): SitePrefs = _sites.value[key(url)] ?: SitePrefs()

    fun setZoom(url: String, percent: Int?) = update(url) { it.copy(zoom = percent) }

    /** Masaüstü görünümü sitenin mobil ve asıl adresinde ortaktır (m.youtube.com ile youtube.com). */
    fun desktop(url: String): Boolean = DesktopSites.isOn(_sites.value, key(url))

    fun setDesktop(url: String, on: Boolean) {
        val host = key(url)
        if (host.isEmpty()) return
        _sites.value = DesktopSites.set(_sites.value, host, on)
        save()
    }

    /** Bu sitede uygulamadan çıkınca küçük pencere açılsın mı (site ayarı yoksa müzik sitelerinde hayır). */
    fun pipAllowed(url: String): Boolean = get(url).pip ?: !MusicSites.contains(key(url))

    /** Varsayılanla aynıysa site ayarı silinir. */
    fun setPip(url: String, on: Boolean) = update(url) { it.copy(pip = if (on == !MusicSites.contains(key(url))) null else on) }

    /** Bu sitede videolar kendiliğinden uygulamanın oynatıcısında açılsın mı. */
    fun playerAllowed(url: String): Boolean = com.gtarayici.browser.player.TakeoverRules.allowed(key(url), get(url).player)

    fun setPlayer(url: String, on: Boolean) = update(url) {
        it.copy(player = on.takeIf { com.gtarayici.browser.player.TakeoverRules.allowed(key(url), null) != on })
    }

    fun setQuiet(url: String, on: Boolean) = update(url) { it.copy(quiet = on) }

    /** Sade sayfanın kapatıldığı siteler. */
    fun quietOff(): List<String> = _sites.value.filterValues { !it.quiet }.keys.toList()

    fun setAds(url: String, on: Boolean) = update(url) { it.copy(ads = on) }

    fun setDark(url: String, on: Boolean) = update(url) { it.copy(dark = on) }

    /** Reklam engellemenin / karartmanın kapatıldığı siteler. */
    val adsOff: Flow<List<String>> = _sites.map { sites -> sites.filterValues { !it.ads }.keys.toList() }.distinctUntilChanged()
    val darkOff: Flow<List<String>> = _sites.map { sites -> sites.filterValues { !it.dark }.keys.toList() }.distinctUntilChanged()

    fun reset(host: String) = update(host) { SitePrefs() }

    private fun update(url: String, change: (SitePrefs) -> SitePrefs) {
        val host = key(url)
        if (host.isEmpty()) return
        val updated = change(_sites.value[host] ?: SitePrefs())
        _sites.value = if (updated.isDefault) _sites.value - host else _sites.value + (host to updated)
        save()
    }

    private fun load(): Map<String, SitePrefs> = runCatching {
        val json = JSONObject(prefs.getString(KEY, "{}") ?: "{}")
        json.keys().asSequence().associateWith { host ->
            val o = json.getJSONObject(host)
            SitePrefs(
                zoom = if (o.has("zoom")) o.getInt("zoom") else null,
                desktop = o.optBoolean("desktop"),
                pip = if (o.has("pip")) o.getBoolean("pip") else null,
                player = if (o.has("player")) o.getBoolean("player") else null,
                quiet = o.optBoolean("quiet", true),
                ads = o.optBoolean("ads", true),
                dark = o.optBoolean("dark", true),
            )
        }
    }.getOrDefault(emptyMap())

    private fun save() {
        val json = JSONObject()
        _sites.value.forEach { (host, site) ->
            json.put(
                host,
                JSONObject().apply {
                    site.zoom?.let { put("zoom", it) }
                    put("desktop", site.desktop)
                    site.pip?.let { put("pip", it) }
                    site.player?.let { put("player", it) }
                    if (!site.quiet) put("quiet", false)
                    if (!site.ads) put("ads", false)
                    if (!site.dark) put("dark", false)
                },
            )
        }
        prefs.edit { putString(KEY, json.toString()) }
    }

    companion object {
        private const val KEY = "sites"

        /** "https://www.Example.com/yol" → "example.com"; site adı ya da adres verilebilir. */
        fun key(urlOrHost: String): String {
            val host = if (urlOrHost.contains("://")) {
                runCatching { java.net.URI(urlOrHost.trim()).host }.getOrNull() ?: UrlInput.host(urlOrHost)
            } else {
                urlOrHost
            }
            return host.lowercase().removePrefix("www.")
        }
    }
}

/**
 * Açık sekmenin sitesine göre ayarları uygular:
 *  - Yazı boyutu motorda geneldir; sekme veya site değiştikçe o sitenin (yoksa genel) boyutuna ayarlanır.
 *  - Masaüstü görünümü istenen sitelerde sekme kendiliğinden masaüstü görünümüne geçer.
 */
class SiteSettingsApplier(
    private val context: Context,
    private val store: BrowserStore,
    private val engine: Engine,
    private val sites: SiteSettings,
    private val settings: AppSettings,
    private val sessionUseCases: SessionUseCases,
    private val scope: CoroutineScope,
) {
    fun start() {
        // Yazı boyutunu telefonun yazı ölçeğiyle birlikte biz yönetiriz (aksi halde motor çarpanı yok sayar).
        engine.settings.automaticFontSizeAdjustment = false
        scope.launch {
            val selected = store.flow().let { flow ->
                combine(flow, sites.sites, settings.textZoom) { state, _, global ->
                    val tab = state.selectedTab
                    Triple(tab?.id, tab?.content?.url.orEmpty(), global) to (tab?.content?.desktopMode == true)
                }
            }
            selected.distinctUntilChanged().collect { (info, desktopNow) ->
                val (tabId, url, global) = info
                val site = sites.get(url)
                applyZoom(site.zoom ?: global)
                if (tabId != null && !desktopNow && sites.desktop(url) && url.startsWith("http")) {
                    sessionUseCases.requestDesktopSite(true, tabId)
                }
            }
        }
    }

    private var lastFactor = -1f

    private fun applyZoom(percent: Int) {
        val factor = TextZoom.factor(context.resources.configuration.fontScale, percent)
        if (factor == lastFactor) return
        lastFactor = factor
        engine.settings.fontSizeFactor = factor
    }

    /** Telefonun yazı ölçeği değişince (Ayarlar → Ekran) yeniden uygulanır. */
    fun onConfigurationChanged() {
        lastFactor = -1f
        val tab = store.state.selectedTab
        applyZoom(sites.get(tab?.content?.url.orEmpty()).zoom ?: settings.textZoom.value)
    }
}
