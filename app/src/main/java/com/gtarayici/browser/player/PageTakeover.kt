package com.gtarayici.browser.player

import com.gtarayici.browser.sites.MusicSites
import com.gtarayici.browser.sites.SitePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/** Videoların kendiliğinden oynatıcıda açılıp açılmayacağı; yardımcı eklentiye bildirilir. */
data class TakeoverRules(val on: Boolean = false, val off: Set<String> = emptySet()) {
    companion object {
        /** Kaydırarak izlenen akışlar: her kaydırışta oynatıcı açılmasın. Oynatıcı menüden yine açılabilir. */
        private val FEEDS = setOf(
            "tiktok.com", "instagram.com", "x.com", "twitter.com", "facebook.com", "threads.net", "threads.com",
            "snapchat.com", "pinterest.com", "reddit.com", "9gag.com",
        )

        private fun usual(host: String) = MusicSites.contains(host) || FEEDS.any { host == it || host.endsWith(".$it") }

        fun allowed(host: String, chosen: Boolean?): Boolean = chosen ?: !usual(host)

        fun of(player: Boolean, auto: Boolean, sites: Map<String, SitePrefs>): TakeoverRules {
            val chosenOn = sites.filterValues { it.player == true }.keys
            val chosenOff = sites.filterValues { it.player == false }.keys
            return TakeoverRules(player && auto, MusicSites.HOSTS.toSet() + FEEDS + chosenOff - chosenOn)
        }
    }
}

/** Sayfanın durdurulmuş videosu: hangi sekmenin hangi çerçevesinde. */
data class PageHold(val session: EngineSession, val frame: Int, val id: String)

/**
 * Yardımcı eklentinin takeover.js betiğiyle konuşur: sayfa "video başladı, durdurdum" der; uygulama açar, geri verir
 * ya da oynatıcı kapanınca kalınan yeri bildirir. Her isteğe mutlaka yanıt verilir; yanıtsız kalan sayfa kendisi oynatır.
 */
class PageTakeover(private val store: BrowserStore, private val scope: CoroutineScope) {
    data class Request(
        val hold: PageHold,
        /** play: video oynadı; open: YouTube video sayfasına girildi; follow: oynatıcıdan sıradaki videoya geçildi. */
        val why: String,
        /** Sayfa yeni yüklendi (site içinde gezinme değil). */
        val initial: Boolean,
        val youtubeId: String?,
        val list: Boolean,
        val seconds: Double,
    )

    var onRequest: (Request) -> Unit = {}
    private var extension: WebExtension? = null

    /** Yeniden canlandırılan sekmeler (uygulama açılışı ya da bellekten boşaltılmış sekme): oturum → an ve o anki adres. */
    private val woken = java.util.WeakHashMap<EngineSession, Pair<Long, String>>()

    /** Sayfa, kullanıcı yeni gittiği için değil, sekmesi canlandırıldığı için mi yüklendi? */
    fun wokenPage(session: EngineSession, url: String): Boolean {
        val (at, page) = woken[session] ?: return false
        return page == url && android.os.SystemClock.elapsedRealtime() - at < WAKE_MS
    }

    private val handler = object : MessageHandler {
        override fun onPortMessage(message: Any, port: Port) {
            val json = message as? JSONObject ?: return
            val session = port.engineSession ?: return
            if (json.optString("type") != "takeover") return
            val request = Request(
                hold = PageHold(session, json.optInt("frame"), json.optString("id")),
                why = json.optString("why"),
                initial = json.optBoolean("initial"),
                youtubeId = json.optString("youtube").takeIf(YOUTUBE_ID::matches),
                list = json.optBoolean("list"),
                seconds = json.optDouble("time", 0.0).takeIf { it.isFinite() } ?: 0.0,
            )
            scope.launch { onRequest(request) }
        }
    }

    fun attach(helper: WebExtension) {
        extension = helper
        scope.launch {
            store.flow()
                .map { state -> (state.tabs + state.customTabs).mapNotNull { tab -> tab.engineState.engineSession?.let { it to tab.id } } }
                .distinctUntilChanged()
                .collect { sessions ->
                    sessions.forEach { (session, tabId) ->
                        if (helper.hasContentMessageHandler(session, APP)) return@forEach
                        helper.registerContentMessageHandler(session, APP, handler)
                        val tab = store.state.findTab(tabId) ?: return@forEach
                        if (tab.content.url.startsWith("http") && System.currentTimeMillis() - tab.createdAt > NEW_TAB_MS) {
                            woken[session] = android.os.SystemClock.elapsedRealtime() to tab.content.url
                        }
                    }
                }
        }
    }

    /** Uygulama videoyu devraldı; sayfa beklemeyi sürdürür. */
    fun opening(hold: PageHold) = post(hold, "opening")

    /** Sayfa kendisi oynatır. [cool]: kullanıcı oynatana kadar başlamaz. */
    fun release(hold: PageHold, cool: Boolean = false) = post(hold, "release") { put("cool", cool) }

    fun closed(hold: PageHold, seconds: Double, play: Boolean) = post(hold, "closed") { put("time", seconds).put("play", play) }

    fun skip(hold: PageHold, next: Boolean) = post(hold, if (next) "next" else "previous")

    /** Bu sayfadaki sıradaki oynatma sayfada kalsın (menüden açılan oynatıcıda "Sayfada izle"). */
    fun releaseAll(session: EngineSession) = send(session, JSONObject().put("type", "release-all"))

    private fun post(hold: PageHold, type: String, more: JSONObject.() -> Unit = {}) =
        send(hold.session, JSONObject().put("type", type).put("id", hold.id).put("frame", hold.frame).apply(more))

    private fun send(session: EngineSession, message: JSONObject) {
        runCatching { extension?.getConnectedPort(APP, session)?.postMessage(message) }
    }

    private companion object {
        const val APP = "gtPlayer"
        const val NEW_TAB_MS = 5_000L
        const val WAKE_MS = 30_000L
        val YOUTUBE_ID = Regex("[\\w-]{8,16}")
    }
}
