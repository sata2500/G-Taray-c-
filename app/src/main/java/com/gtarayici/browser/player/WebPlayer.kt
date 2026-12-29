package com.gtarayici.browser.player

import android.app.Activity
import android.content.Intent
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.manager.HlsDownloader
import com.gtarayici.browser.downloads.manager.MediaKind
import com.gtarayici.browser.downloads.manager.PageScan
import com.gtarayici.browser.downloads.manager.RequestContext
import com.gtarayici.browser.media.PipController
import com.gtarayici.browser.sites.SiteSettings
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.youtube.YouTubeDownloader
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.mediasession.MediaSession

/**
 * Sayfadaki videoyu uygulamanın oynatıcısında ([PlayerActivity]) açar.
 *
 * Ayar açıkken sayfa, asıl video başlar başlamaz onu durdurup haber verir ([PageTakeover]). Oynatıcı hemen açılır, adres
 * çözülünce kaldığı yerden sürer. Açılamayan video sayfaya geri verilir. Oynatıcı kapanınca sayfadaki video o ana
 * getirilir ve kullanıcı dokunana kadar duraklatılmış bekler. Kapalıyken menüden açılır ([open]).
 */
class WebPlayer(private val components: Components) {
    /** Videonun açılabileceği, önde duran ekran (tarayıcı ya da web uygulaması). */
    class Host(val activity: Activity, val pip: PipController?, val tabId: () -> String?, val blocked: () -> Boolean)

    private var host: Host? = null

    /** Ekran öne gelince/arkaya geçince çağrılır. */
    fun attach(shown: Host) {
        host = shown
    }

    fun detach(hidden: Host) {
        if (host === hidden) host = null
    }

    /** Oynatıcıda açık video; bellekte tutulur (adresler ve çerezler diske ya da niyete yazılmaz). */
    private val _current = MutableStateFlow<WebVideo?>(null)
    val current: StateFlow<WebVideo?> = _current.asStateFlow()

    private val _downloadRequest = MutableStateFlow<WebVideo?>(null)

    /** Oynatıcıdaki "Videoyu indir": tarayıcı ekranı ilgili indirme penceresini açar. */
    val downloadRequest: StateFlow<WebVideo?> = _downloadRequest.asStateFlow()

    /** Tarayıcı ekranı görünüyor mu (oynatıcı küçük pencereye geçince kilit kararı için). */
    @Volatile var browserVisible = false

    /** Oynatıcı ekranı açık: alttaki tarayıcı ekranı durdu diye gizli sekmeler kilitlenmesin. */
    @Volatile var showing = false

    /** Videosu açılamayan siteler (site → sayı): sayfa boşuna durdurulup beklenmesin. */
    private val failures = HashMap<String, Int>()

    private var resolving: Job? = null

    /** Adresi aranan, oynatıcısı henüz açılmamış video; iş bırakılırsa sayfası bekletilmez. */
    private var searching: PageHold? = null

    private fun stopResolving() {
        resolving?.cancel()
        searching?.let { components.pageTakeover.release(it, cool = true) }
        searching = null
    }

    fun listen() {
        components.pageTakeover.onRequest = ::onRequest
    }

    // --- Sayfanın kendiliğinden devredilmesi ---

    private fun onRequest(request: PageTakeover.Request) {
        val page = components.pageTakeover
        val state = components.store.state
        val tab = (state.tabs + state.customTabs).firstOrNull { it.engineState.engineSession === request.hold.session }
        if (tab == null) return page.release(request.hold)
        val open = _current.value
        // Oynatıcıdaki "sonraki/önceki": aynı oynatıcı yeni videoyla sürer.
        if (request.why == "follow" && open != null && open.tabId == tab.id) {
            page.opening(request.hold)
            return resolve(tab, request, follow = true)
        }
        // Uygulama yeniden açılınca geri yüklenen sekmedeki video kendiliğinden başlamaz.
        val restored = request.initial && page.wokenPage(request.hold.session, tab.content.url)
        val front = host?.takeIf { it.tabId() == tab.id && !it.blocked() }
        val settings = components.settings
        when {
            !settings.ownPlayer.value || !settings.ownPlayerAuto.value || !components.siteSettings.playerAllowed(tab.content.url) ->
                page.release(request.hold)
            restored -> page.release(request.hold, cool = true)
            // Arka planda açılan sekme: gösterilince kullanıcının oynatmasını bekler.
            front == null -> page.release(request.hold, cool = request.why == "open" && host != null)
            (failures[SiteSettings.key(tab.content.url)] ?: 0) >= MAX_FAILURES -> page.release(request.hold)
            else -> {
                page.opening(request.hold)
                resolve(tab, request, follow = false)
            }
        }
    }

    /** Videonun adreslerini bulur. Süreceği belli olan işte oynatıcı hemen "açılıyor" durumunda gösterilir. */
    private fun resolve(tab: SessionState, request: PageTakeover.Request, follow: Boolean) {
        stopResolving()
        // Yarım kalan önceki açılış: onun sayfası bekletilmez.
        _current.value?.takeIf { it.loading && !follow }?.hold?.let { components.pageTakeover.release(it, cool = true) }
        val opening = WebVideo(
            title = tab.content.title,
            tabId = tab.id,
            pageUrl = tab.content.url,
            private = tab.content.private,
            sources = emptyList(),
            startMs = (request.seconds * 1000).toLong(),
            key = UUID.randomUUID().toString(),
            hold = request.hold,
            loading = true,
            follow = follow,
            youtubeId = request.youtubeId,
            list = request.list,
        )
        searching = request.hold.takeIf { request.youtubeId == null }
        resolving = components.applicationScope.launch(Dispatchers.Main) {
            val ready = if (request.youtubeId != null) {
                if (!show(opening)) return@launch
                fromYouTube(opening)
            } else {
                val scan = findVideo(tab)
                searching = null
                if (scan == null) return@launch giveBack(opening)
                // Adresi belli dosya beklemeden, akış ise listesi okunurken "açılıyor" ekranıyla açılır.
                if (!show(opening)) return@launch
                fromScan(opening, tab, scan)
            }
            when {
                _current.value?.key != opening.key -> Unit
                ready == null -> giveBack(opening)
                else -> _current.value = ready
            }
        }
    }

    /** Taramada oynatılabilecek bir şey yoksa ekran hiç açılmaz; sayfa geç yüklenen akış için kısa süre yeniden taranır. */
    private suspend fun findVideo(tab: SessionState): PageScan? {
        repeat(SCANS) { attempt ->
            if (attempt > 0) delay(RESCAN_MS)
            val scan = tab.engineState.engineSession?.let { components.resourceScanner.scan(it) } ?: return@repeat
            if (scan.now?.protected == true) return null
            if (scan.now?.src != null || scan.resources.any { it.kind == MediaKind.STREAM || it.kind == MediaKind.VIDEO && it.headers.isNotEmpty() }) return scan
        }
        return null
    }

    /** Oynatıcı açılamadı: video sayfada kaldığı yerden sürer. */
    private fun giveBack(video: WebVideo) {
        val site = SiteSettings.key(video.pageUrl)
        if (video.youtubeId == null) failures[site] = (failures[site] ?: 0) + 1
        Diagnostics.log("video oynatıcıda açılamadı, sayfada sürüyor", "oynatıcı")
        if (_current.value?.key == video.key) {
            components.messenger.info(UiText.res(R.string.own_player_failed))
            clear()
        }
        video.hold?.let { components.pageTakeover.release(it) }
    }

    private fun clear() {
        _current.value = null
        showing = false
    }

    private fun show(video: WebVideo): Boolean {
        val front = host
        if (!video.follow && front == null) {
            video.hold?.let { components.pageTakeover.release(it, cool = true) }
            return false
        }
        _current.value = video
        if (video.follow) return true
        launch(front!!.activity, front.pip, video)
        return true
    }

    private fun launch(activity: Activity, pip: PipController?, video: WebVideo) {
        _current.value = video
        showing = true
        // Sayfanın küçük penceresi, oynatıcı ekranı açılırken araya girmesin.
        pip?.refresh()
        components.store.state.findTabOrCustomTab(video.tabId)?.let { tab ->
            if (tab.content.fullScreen) tab.engineState.engineSession?.exitFullScreenMode()
        }
        activity.startActivity(Intent(activity, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION))
    }

    // --- Menüden açma ---

    /** Video bulunamazsa nedeni söylenir; sayfadaki oynatma bozulmaz. */
    fun open(activity: Activity, tabId: String, pip: PipController? = host?.pip) {
        val tab = components.store.state.findTabOrCustomTab(tabId) ?: return
        stopResolving()
        resolving = components.applicationScope.launch(Dispatchers.Main) {
            val session = tab.engineState.engineSession ?: return@launch
            val scan = components.resourceScanner.scan(session)
            if (scan?.now?.protected == true) {
                components.messenger.info(UiText.res(R.string.own_player_protected))
                return@launch
            }
            val opening = WebVideo(
                title = tab.content.title,
                tabId = tab.id,
                pageUrl = tab.content.url,
                private = tab.content.private,
                sources = emptyList(),
                startMs = ((scan?.now?.seconds ?: 0.0) * 1000).toLong(),
                key = UUID.randomUUID().toString(),
                loading = true,
                youtubeId = YouTubeDownloader.videoId(tab.content.url),
            )
            val found = opening.youtubeId != null || scan != null && WebVideoPicker.order(scan.resources, scan.now, emptyMap()).isNotEmpty() ||
                scan?.resources?.any { it.kind == MediaKind.STREAM } == true
            if (!found || host?.activity !== activity) {
                if (!found) components.messenger.info(UiText.res(R.string.own_player_not_found))
                return@launch
            }
            mediaController(tabId)?.pause()
            launch(activity, pip, opening)
            val ready = if (opening.youtubeId != null) fromYouTube(opening) else fromScan(opening, tab, scan!!)
            if (_current.value?.key != opening.key) return@launch
            if (ready != null) {
                _current.value = ready
            } else {
                components.messenger.info(UiText.res(R.string.own_player_not_found))
                clear()
                components.pageTakeover.releaseAll(session)
                mediaController(tabId)?.play()
            }
        }
    }

    private suspend fun fromScan(opening: WebVideo, tab: SessionState, scan: PageScan): WebVideo? {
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
        return opening.copy(
            title = scan.title.ifBlank { opening.title },
            sources = sources,
            subtitles = scan.subtitles,
            startMs = when {
                scan.now?.live == true -> 0
                opening.startMs > 0 -> opening.startMs
                else -> ((scan.now?.seconds ?: 0.0) * 1000).toLong()
            },
            loading = false,
        )
    }

    private suspend fun fromYouTube(opening: WebVideo): WebVideo? {
        val video = components.youtube.fetch("https://www.youtube.com/watch?v=${opening.youtubeId}", opening.private, live = true).getOrElse {
            Diagnostics.log("YouTube videosu çözülemedi: ${it.javaClass.simpleName}", "oynatıcı")
            return null
        }
        val sources = video.options.filterNot { it.audioOnly }
            .map { option ->
                WebVideo.Source(
                    url = option.videoUrl!!,
                    mime = null,
                    context = RequestContext(private = opening.private),
                    audioUrl = option.audioUrl,
                    height = option.height,
                    extracted = true,
                )
            }
            .sortedByDescending { it.height }
            .ifEmpty {
                listOfNotNull(
                    video.liveUrl?.let {
                        WebVideo.Source(it, "application/x-mpegURL", RequestContext(private = opening.private), stream = true, live = true, extracted = true)
                    },
                )
            }
        if (sources.isEmpty()) return null
        return opening.copy(
            title = video.title,
            sources = sources,
            subtitles = SubtitleChooser.withTranslation(video.subtitles),
            chapters = video.chapters,
            startMs = if (sources.first().live) 0 else opening.startMs,
            loading = false,
        )
    }

    /** Listede ya da önerilerde sıradaki/önceki video: sayfa geçer, yeni video aynı oynatıcıda açılır. */
    fun skip(video: WebVideo, next: Boolean) {
        video.hold?.let { components.pageTakeover.skip(it, next) }
    }

    /** Oynatıcı kapandı. [positionMs] sayfadaki videoya aktarılır; [resume]: izlemeye sayfada devam edilecek. */
    fun closed(video: WebVideo, positionMs: Long?, resume: Boolean) {
        if (_current.value?.key == video.key) {
            resolving?.cancel()
            clear()
        }
        val hold = video.hold
        if (hold != null) {
            components.pageTakeover.closed(hold, (positionMs ?: 0) / 1000.0, resume)
            return
        }
        val controller = mediaController(video.tabId) ?: return
        if (positionMs != null && positionMs > 0) controller.seekTo(positionMs / 1000.0, false)
        if (resume) {
            components.store.state.findTabOrCustomTab(video.tabId)?.engineState?.engineSession?.let(components.pageTakeover::releaseAll)
            controller.play()
        }
    }

    /** Oynatıcı hiçbir kaynağı oynatamadı; bu sitede birkaç kez olursa videolar artık sayfada bırakılır. */
    fun failed(video: WebVideo) {
        if (video.youtubeId != null) return
        val site = SiteSettings.key(video.pageUrl)
        failures[site] = (failures[site] ?: 0) + 1
    }

    fun requestDownload(video: WebVideo) {
        _downloadRequest.value = video
    }

    fun downloadHandled() {
        _downloadRequest.value = null
    }

    private fun mediaController(tabId: String): MediaSession.Controller? =
        components.store.state.findTabOrCustomTab(tabId)?.mediaSessionState?.controller

    private companion object {
        const val SCANS = 3
        const val RESCAN_MS = 700L
        const val STREAM_TIMEOUT_MS = 6_000L
        const val MAX_STREAMS = 8
        const val MAX_SOURCES = 4
        const val MAX_FAILURES = 2
    }
}
