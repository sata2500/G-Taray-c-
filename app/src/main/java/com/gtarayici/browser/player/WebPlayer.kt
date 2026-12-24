package com.gtarayici.browser.player

import android.app.Activity
import android.content.Intent
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.downloads.manager.HlsDownloader
import com.gtarayici.browser.downloads.manager.MediaKind
import com.gtarayici.browser.downloads.manager.PageScan
import com.gtarayici.browser.downloads.manager.RequestContext
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.mediasession.MediaSession
import mozilla.components.lib.state.ext.flow

/**
 * Sayfada oynayan videoyu uygulamanın oynatıcısında ([PlayerActivity]) açar. Sayfanın videosu duraklatılır, oynatıcı
 * kaldığı yerden sürer; oynatıcı kapanınca sayfadaki video da o ana getirilir.
 */
class WebPlayer(private val components: Components) {
    /** Oynatıcıda açık video; bellekte tutulur (adresler ve çerezler diske ya da niyete yazılmaz). */
    private val _current = MutableStateFlow<WebVideo?>(null)
    val current: StateFlow<WebVideo?> = _current.asStateFlow()

    private val _downloadRequest = MutableStateFlow<WebVideo?>(null)

    /** Oynatıcıdaki "Videoyu indir": tarayıcı ekranı ilgili indirme penceresini açar. */
    val downloadRequest: StateFlow<WebVideo?> = _downloadRequest.asStateFlow()

    private val _opening = MutableStateFlow(false)

    /** Video hazırlanıyor (düğmede dönen gösterge). */
    val opening: StateFlow<Boolean> = _opening.asStateFlow()

    /** Tarayıcı ekranı görünüyor mu (oynatıcı küçük pencereye geçince kilit kararı için). */
    @Volatile var browserVisible = false

    /** Oynatıcı ekranı açık: alttaki tarayıcı ekranı durdu diye gizli sekmeler kilitlenmesin. */
    @Volatile var showing = false

    /** Kullanıcının kapattığı ya da açılamayan videoların sayfaları: kendiliğinden yeniden açılmaz. */
    private val skipped = LinkedHashSet<String>()

    /** Ayar açıksa seçili sekmede asıl video oynayınca oynatıcıyı kendiliğinden açar. Etkinlik önde olduğu sürece çalışır. */
    suspend fun watch(activity: Activity, blocked: () -> Boolean) {
        components.store.flow()
            .map { it.selectedTab }
            .map { tab -> tab?.takeIf(::playingVideo)?.let { it.id to it.content.url } }
            .distinctUntilChanged()
            .collect { playing ->
                val (tabId, url) = playing ?: return@collect
                val settings = components.settings
                if (!settings.ownPlayer.value || !settings.ownPlayerAuto.value || YouTubeDownloader.isVideoPage(url)) return@collect
                // Oynatıcı akışını yüklesin ve sayfa başındaki kısa reklam/önizleme elensin.
                delay(SETTLE_MS)
                if (blocked() || key(tabId, url) in skipped) return@collect
                val tab = components.store.state.selectedTab?.takeIf { it.id == tabId && it.content.url == url && playingVideo(it) } ?: return@collect
                val scan = tab.engineState.engineSession?.let { components.resourceScanner.scan(it) } ?: return@collect
                if (!WebVideoPicker.worthOpening(scan.now)) return@collect
                val video = fromScan(tab, scan)
                if (video == null) skip(tabId, url) else if (!blocked() && components.store.state.selectedTabId == tabId) launch(activity, video)
            }
    }

    private fun playingVideo(tab: TabSessionState): Boolean =
        tab.mediaSessionState?.let { it.playbackState == MediaSession.PlaybackState.PLAYING && (it.elementMetadata?.height ?: 0) > 0 } == true

    /** Düğmeyle açma: video bulunamazsa nedeni söylenir. */
    suspend fun open(activity: Activity, tabId: String) {
        if (_opening.value) return
        _opening.value = true
        try {
            val tab = components.store.state.tabs.firstOrNull { it.id == tabId } ?: return
            val video = if (YouTubeDownloader.isVideoPage(tab.content.url)) {
                fromYouTube(tab)
            } else {
                tab.engineState.engineSession?.let { components.resourceScanner.scan(it) }?.let { scan ->
                    if (scan.now?.protected == true) {
                        components.messenger.info(UiText.res(R.string.own_player_protected))
                        return
                    }
                    fromScan(tab, scan)
                }
            }
            if (video == null) components.messenger.info(UiText.res(R.string.own_player_not_found)) else launch(activity, video)
        } finally {
            _opening.value = false
        }
    }

    private fun launch(activity: Activity, video: WebVideo) {
        _current.value = video
        showing = true
        skip(video.tabId, video.pageUrl)
        mediaController(video.tabId)?.pause()
        activity.startActivity(Intent(activity, PlayerActivity::class.java))
    }

    private suspend fun fromScan(tab: TabSessionState, scan: PageScan): WebVideo? {
        val private = tab.content.private
        val base = RequestContext(referer = tab.content.url, private = private, contextId = tab.contextId)
        val hls = HlsDownloader(components.downloadQueue.clientFor(private))
        val infos = coroutineScope {
            scan.resources.filter { it.kind == MediaKind.STREAM }.take(MAX_STREAMS).map { stream ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(STREAM_TIMEOUT_MS) { hls.qualities(stream.url, scan.contextFor(stream, base)) }?.let {
                        stream.url to WebVideoPicker.StreamInfo(it.seconds, it.variants.size, it.live, it.protected, it.children)
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        val sources = WebVideoPicker.order(scan.resources, scan.now, infos).take(MAX_SOURCES).map { resource ->
            WebVideo.Source(
                url = resource.url,
                mime = resource.mime.takeIf { resource.kind == MediaKind.STREAM },
                context = scan.contextFor(resource, base),
                stream = resource.kind == MediaKind.STREAM,
                live = infos[resource.url]?.live == true,
                kind = resource.kind,
            )
        }
        if (sources.isEmpty()) return null
        return WebVideo(
            title = scan.title.ifBlank { tab.content.title },
            tabId = tab.id,
            pageUrl = tab.content.url,
            private = private,
            sources = sources,
            startMs = ((scan.now?.seconds ?: 0.0) * 1000).toLong().takeUnless { scan.now?.live == true } ?: 0,
        )
    }

    private suspend fun fromYouTube(tab: TabSessionState): WebVideo? {
        val private = tab.content.private
        val video = components.youtube.fetch(tab.content.url, private).getOrNull() ?: return null
        val sources = video.options.filterNot { it.audioOnly }
            .map { option ->
                WebVideo.Source(
                    url = option.videoUrl!!,
                    mime = null,
                    context = RequestContext(private = private),
                    audioUrl = option.audioUrl,
                    height = option.height,
                    extracted = true,
                )
            }
            .sortedByDescending { it.height }
        if (sources.isEmpty()) return null
        val seconds = withContext(Dispatchers.Main) { tab.engineState.engineSession?.let { components.resourceScanner.scan(it) } }?.now?.seconds ?: 0.0
        return WebVideo(video.title, tab.id, tab.content.url, private, sources, (seconds * 1000).toLong())
    }

    /** Oynatıcı kapandı. [positionMs] sayfadaki videoya aktarılır; [resume]: izlemeye sayfada devam edilecek. */
    fun closed(video: WebVideo, positionMs: Long?, resume: Boolean) {
        if (_current.value === video) {
            _current.value = null
            showing = false
        }
        val controller = mediaController(video.tabId) ?: return
        if (positionMs != null && positionMs > 0) controller.seekTo(positionMs / 1000.0, false)
        if (resume) controller.play()
    }

    fun requestDownload(video: WebVideo) {
        _downloadRequest.value = video
    }

    fun downloadHandled() {
        _downloadRequest.value = null
    }

    private fun mediaController(tabId: String): MediaSession.Controller? =
        components.store.state.tabs.firstOrNull { it.id == tabId }?.mediaSessionState?.controller

    private fun skip(tabId: String, url: String) {
        skipped += key(tabId, url)
        while (skipped.size > MAX_SKIPPED) skipped.remove(skipped.first())
    }

    private fun key(tabId: String, url: String) = "$tabId|${url.substringBefore('#')}"

    private companion object {
        const val SETTLE_MS = 1_200L
        const val STREAM_TIMEOUT_MS = 6_000L
        const val MAX_STREAMS = 8
        const val MAX_SOURCES = 4
        const val MAX_SKIPPED = 100
    }
}
