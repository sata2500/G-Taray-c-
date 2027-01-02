@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.player.sound.PlayerSound
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.manager.ProxiedClient
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "G Oynatıcı": sayfada oynayan videoyu tam ekran, hareketlerle yönetilen kendi oynatıcımızda gösterir. Uygulamadan
 * çıkılınca (ya da düğmeyle) küçük pencerede, ekran kapanınca sesiyle arka planda sürer ([PlayerService]). İzlenen
 * video hiçbir yere kaydedilmez. Video henüz çözülürken "açılıyor" gösterilir; hazır olunca kendiliğinden başlar.
 */
class PlayerActivity : AppCompatActivity() {
    private val components by lazy { applicationContext.components }
    private var video by mutableStateOf(WebVideo("", "", "", false, emptyList(), 0))
    private lateinit var player: ExoPlayer
    private lateinit var screen: PlayerState
    private val sound by lazy { PlayerSound(applicationContext) }
    private var session: MediaSession? = null

    /** YouTube'da atlanacak sponsor bölümleri. */
    private var sponsors: List<LongRange> = emptyList()
    private var sponsorJob: Job? = null

    /** Seçili altyazı ve satırları. */
    private var subtitle by mutableStateOf<Subtitle?>(null)
    private var cues by mutableStateOf<List<SubtitleCue>>(emptyList())
    private var subtitleJob: Job? = null
    private val state by lazy { getSharedPreferences("gtarayici_state", Context.MODE_PRIVATE) }

    /** Sıradaki video bekleniyor. */
    private var skipping by mutableStateOf(false)
    private var skipTimeout: Job? = null

    /** Oynayan kaynağın sırası. */
    private var index by mutableIntStateOf(0)
    private var inPip by mutableStateOf(false)
    private var size = VideoSize.UNKNOWN
    private var reported = false

    private val pipActions = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (player.isPlaying) player.pause() else player.play()
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            updatePip()
            if (isPlaying && components.settings.backgroundPlay.value) session?.let { PlayerService.start(this@PlayerActivity, it) }
        }

        override fun onPlaybackStateChanged(state: Int) {
            // Bu dinleyici ekranınkinden önce eklenir: "video bitince dur" seçimi burada hâlâ okunabilir.
            if (state == Player.STATE_ENDED && !screen.stopsAtEnd && video.list && video.skippable && player.repeatMode == Player.REPEAT_MODE_OFF) skip(next = true)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            size = videoSize
            updatePip()
        }

        override fun onPlayerError(error: PlaybackException) {
            when {
                // Canlı yayında geride kalındı: canlı ana dönülür.
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    player.seekToDefaultPosition()
                    player.prepare()
                }
                index + 1 < video.sources.size -> load(index + 1, player.currentPosition)
                else -> {
                    Diagnostics.log("oynatılamadı: ${error.errorCodeName}", "oynatıcı")
                    components.webPlayer.failed(video)
                    components.messenger.info(UiText.res(R.string.own_player_failed))
                    close(resume = true)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val opened = components.webPlayer.current.value
        if (opened == null) {
            // Uygulama kapatılıp yeniden açıldıysa video bilgisi bellekte yoktur.
            finish()
            return
        }
        video = opened
        if (video.private) com.gtarayici.browser.security.RecentsPrivacy(this).update(secure = components.settings.securePrivateTabs.value, hidden = true)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        player = ExoPlayer.Builder(this, sound.renderers)
            // Oynatılan son 30 sn bellekte kalır: "10 sn geri" ve kısa A–B tekrarı videoyu ağdan yeniden indirmez.
            .setLoadControl(DefaultLoadControl.Builder().setBackBuffer(30_000, true).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        screen = PlayerState(player, sound, lifecycleScope)
        session = MediaSession.Builder(this, SkippingPlayer(player, { video.skippable }, ::skip))
            .setId(video.key)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 1,
                    Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        if (!video.loading) begin()
        ContextCompat.registerReceiver(this, pipActions, IntentFilter(ACTION_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            // Denetimler videonun üstünde olduğu için oynatıcı her zaman koyu renktedir.
            GTarayiciTheme(mode = ThemeMode.DARK, private = video.private, look = components.settings.privateLook.collectAsState().value) {
                PlayerScreen(
                    state = screen,
                    title = video.title,
                    subtitle = UrlInput.displayUrl(video.pageUrl).substringBefore('/'),
                    loading = video.loading || skipping,
                    pictureInPicture = inPip,
                    qualities = qualities(player, screen.tracks, video, index, stringResource(R.string.own_player_auto)) { load(it, player.currentPosition) },
                    subtitles = SubtitleChoice(video.subtitles, subtitle, cues, ::chooseSubtitle),
                    chapters = video.chapters,
                    actions = buildList {
                        if (!screen.live) {
                            add(PlayerAction(Icons.Rounded.Download, R.string.menu_download_video) {
                                components.webPlayer.requestDownload(video)
                                close(resume = false)
                            })
                        }
                        add(PlayerAction(Icons.Rounded.Language, R.string.own_player_on_page) { close(resume = true) })
                        if (video.hold != null) {
                            add(PlayerAction(Icons.Rounded.Block, R.string.own_player_never_here) {
                                components.siteSettings.setPlayer(video.pageUrl, false)
                                close(resume = true)
                            })
                        }
                    },
                    onPip = if (canPip) ::enterPip else null,
                    onSkip = if (video.skippable) ::skip else null,
                    onClose = { close(resume = false) },
                )
            }
        }
        lifecycleScope.launch { components.webPlayer.current.collect(::onVideo) }
        lifecycleScope.launch {
            while (true) {
                delay(400)
                if (sponsors.isEmpty() || !player.isPlaying) continue
                SponsorSegments.skipTo(sponsors, player.currentPosition)?.let {
                    player.seekTo(it)
                    if (!inPip) android.widget.Toast.makeText(this@PlayerActivity, R.string.own_player_sponsor, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this) { close(resume = false) }
    }

    /** Açılan video değişti: adresleri çözüldü, sıradaki videoya geçildi, başka bir oynatıcı açıldı ya da vazgeçildi. */
    private fun onVideo(next: WebVideo?) {
        when {
            next === video -> Unit
            next == null || next.key != video.key && !next.follow -> {
                // Sayfaya geri verildi ya da küçük penceredeyken sayfadan başka bir video açıldı.
                reported = true
                player.pause()
                finish()
            }
            else -> {
                if (next.key != video.key) {
                    subtitleJob?.cancel()
                    subtitle = null
                    cues = emptyList()
                    player.stop()
                    player.clearMediaItems()
                }
                video = next
                skipTimeout?.cancel()
                skipping = false
                if (!next.loading) begin()
            }
        }
    }

    private fun begin() {
        load(PlayerSources.start(video.sources, components.dataSaver.active.value), video.startMs)
        showSubtitle(SubtitleChooser.initial(video.subtitles, state.getString(KEY_SUBTITLE, null) ?: SubtitleChooser.AUTO), asked = false)
        sponsors = emptyList()
        sponsorJob?.cancel()
        val id = video.youtubeId?.takeIf { components.settings.sponsorBlock.value } ?: return
        sponsorJob = lifecycleScope.launch {
            sponsors = withContext(Dispatchers.IO) { SponsorSegments.fetch(ProxiedClient { components.vpn.javaProxy(private = video.private) }, id) }
        }
    }

    /** Kullanıcının seçimi sonraki videolarda da geçerlidir (dil ya da "kapalı"). */
    private fun chooseSubtitle(chosen: Subtitle?) {
        val remembered = if (chosen == null) SubtitleChooser.OFF else chosen.language
        if (remembered != null) state.edit { putString(KEY_SUBTITLE, remembered) }
        showSubtitle(chosen, asked = true)
    }

    private fun showSubtitle(chosen: Subtitle?, asked: Boolean) {
        subtitleJob?.cancel()
        subtitle = chosen
        cues = emptyList()
        if (chosen == null) return
        // Yayının kendi altyazısıyla üst üste binmesin.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        val current = video
        subtitleJob = lifecycleScope.launch {
            suspend fun read(item: Subtitle) = withContext(Dispatchers.IO) { SubtitleLoader.load(components, current, item) }
            var found = read(chosen)
            val original = if (found.isEmpty() && chosen.translated) SubtitleChooser.original(current.subtitles, chosen) else null
            if (original != null) {
                delay(TRANSLATION_RETRY_MS)
                found = read(chosen)
                if (found.isEmpty()) {
                    found = read(original)
                    if (found.isNotEmpty()) {
                        subtitle = original
                        toast(R.string.own_player_subtitle_original)
                    }
                }
            }
            cues = found
            if (found.isEmpty()) {
                subtitle = null
                if (asked) toast(R.string.own_player_subtitle_failed)
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** Sayfanın oynatıcısı sıradaki videoya geçer; yeni video [onVideo] ile gelir. Gelmezse olduğu yerde kalınır. */
    private fun skip(next: Boolean) {
        if (skipping || !video.skippable) return
        skipping = true
        player.pause()
        components.webPlayer.skip(video, next)
        skipTimeout = lifecycleScope.launch {
            delay(SKIP_TIMEOUT_MS)
            skipping = false
        }
    }

    private fun load(target: Int, positionMs: Long) {
        index = target
        val source = video.sources[target]
        player.setMediaSource(PlayerSources.create(components, source, video.private, if (video.private) getString(R.string.app_name) else video.title))
        if (positionMs > 0 && !source.live) player.seekTo(positionMs)
        player.prepare()
        player.playWhenReady = true
    }

    private fun close(resume: Boolean) {
        report(resume)
        finish()
    }

    private fun report(resume: Boolean) {
        if (reported) return
        reported = true
        val position = player.currentPosition.takeIf { !player.isCurrentMediaItemLive && player.playbackState != Player.STATE_IDLE }
        player.pause()
        components.webPlayer.closed(video, position, resume)
    }

    // --- Küçük pencere ---

    private val canPip: Boolean by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }

    private fun pipParams(): PictureInPictureParams {
        val ratio = if (size.width > 0 && size.height > 0) {
            // Sistem yalnızca 1:2,39 ile 2,39:1 arasını kabul eder.
            (size.width * size.pixelWidthHeightRatio / size.height).coerceIn(0.42f, 2.38f)
        } else {
            16f / 9f
        }
        val playing = player.isPlaying
        val label = getString(if (playing) R.string.pip_pause else R.string.pip_play)
        val toggle = PendingIntent.getBroadcast(this, 0, Intent(ACTION_TOGGLE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val icon = Icon.createWithResource(this, if (playing) R.drawable.ic_pip_pause else R.drawable.ic_pip_play)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setActions(listOf(RemoteAction(icon, label, label, toggle)))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setAutoEnterEnabled(playing && components.settings.autoPictureInPicture.value)
                    setSeamlessResizeEnabled(true)
                }
            }
            .build()
    }

    private fun updatePip() {
        if (canPip && !isFinishing) runCatching { setPictureInPictureParams(pipParams()) }
    }

    private fun enterPip() {
        if (canPip) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!::player.isInitialized || isFinishing) return
        // Android 12+ geçişi kendisi yapar (setAutoEnterEnabled).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && player.isPlaying && components.settings.autoPictureInPicture.value) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        components.webPlayer.showing = !isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            // Uygulamadan çıkılarak küçük pencereye geçildiyse gizli sekmeler kilitlenir; tarayıcıya dönüldüyse kilitlenmez.
            window.decorView.postDelayed({ if (!components.webPlayer.browserVisible) components.appLock.lockAll() }, 1_500)
        }
        // Pencere çarpıyla kapatıldı.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) close(resume = false)
    }

    override fun onStop() {
        super.onStop()
        if (!::player.isInitialized) return
        // Ses arka planda sürer (sayfadaki videolarda olduğu gibi, ayara bağlı).
        if (!isInPictureInPictureMode && !components.settings.backgroundPlay.value) player.pause()
        // Tarayıcı ekranı arkada durduğunda kilitlemez (bkz. BrowserActivity.onStop); kilidi burası üstlenir.
        if (!isFinishing && !isChangingConfigurations && !isInPictureInPictureMode) components.appLock.lockAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::player.isInitialized) return
        if (isFinishing) report(resume = false)
        runCatching { unregisterReceiver(pipActions) }
        player.removeListener(listener)
        session?.let {
            PlayerService.stop(this, it)
            it.release()
        }
        screen.release()
        player.release()
        sound.release()
    }

    private companion object {
        const val ACTION_TOGGLE = "com.gtarayici.browser.PLAYER_TOGGLE"
        const val KEY_SUBTITLE = "player_subtitle"
        const val TRANSLATION_RETRY_MS = 3_000L
        const val SKIP_TIMEOUT_MS = 10_000L
    }
}

/** Bildirim ve kulaklıktaki "sonraki/önceki" tuşlarını sayfanın listesine bağlar. */
private class SkippingPlayer(player: Player, private val skippable: () -> Boolean, private val onSkip: (Boolean) -> Unit) : ForwardingPlayer(player) {
    private val keys = setOf(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().apply { if (skippable()) addAll(*keys.toIntArray()) }.build()

    override fun isCommandAvailable(command: Int): Boolean = getAvailableCommands().contains(command)

    override fun seekToNext() = if (skippable()) onSkip(true) else super.seekToNext()
    override fun seekToNextMediaItem() = if (skippable()) onSkip(true) else super.seekToNextMediaItem()
    override fun seekToPrevious() = if (skippable()) onSkip(false) else super.seekToPrevious()
    override fun seekToPreviousMediaItem() = if (skippable()) onSkip(false) else super.seekToPreviousMediaItem()
}

/** Yayının sunduğu çözünürlükler ya da (YouTube) ayrı kaynaklar; tek seçenek varsa boş. */
internal fun qualities(player: ExoPlayer, tracks: Tracks, video: WebVideo, sourceIndex: Int, auto: String, onSource: (Int) -> Unit): List<QualityOption> {
    if (video.sources.isNotEmpty() && video.sources.all { it.extracted && !it.stream }) {
        return video.sources.mapIndexed { i, source -> QualityOption("${source.height}p", i == sourceIndex) { if (i != sourceIndex) onSource(i) } }
    }
    val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return emptyList()
    val heights = (0 until group.length).filter { group.isTrackSupported(it) && group.getTrackFormat(it).height > 0 }
        .sortedWith(compareByDescending<Int> { group.getTrackFormat(it).height }.thenByDescending { group.getTrackFormat(it).bitrate })
        .distinctBy { group.getTrackFormat(it).height }
    if (heights.size < 2) return emptyList()
    val chosen = player.trackSelectionParameters.overrides[group.mediaTrackGroup]?.trackIndices?.firstOrNull()?.let { group.getTrackFormat(it).height }
    fun select(change: TrackSelectionParameters.Builder.() -> Unit) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply(change).build()
    }
    return listOf(QualityOption(auto, chosen == null) { select { clearOverridesOfType(C.TRACK_TYPE_VIDEO) } }) + heights.map { i ->
        val height = group.getTrackFormat(i).height
        QualityOption("${height}p", chosen == height) { select { setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)) } }
    }
}

/** Kaynaktan oynatıcı kaynağı üretir. */
internal object PlayerSources {
    /** YouTube'da kaliteler ayrı kaynaklardır: tasarrufta 480p, yoksa en çok 1080p ile başlanır. */
    fun start(sources: List<WebVideo.Source>, saveData: Boolean): Int {
        if (sources.none { it.extracted }) return 0
        val limit = if (saveData) 480 else 1080
        return sources.indexOfFirst { it.height in 1..limit }.takeIf { it >= 0 } ?: sources.lastIndex
    }

    fun create(components: Components, source: WebVideo.Source, private: Boolean, title: String): MediaSource {
        val client = {
            if (source.extracted) ProxiedClient { components.vpn.javaProxy(private = private) } else components.downloadQueue.clientFor(private)
        }
        val userAgent: ((String) -> String)? = if (source.extracted) YouTubeDownloader::userAgentFor else null
        val factory = FetchDataSource.Factory { RangeReader(client(), source.context, userAgent, chunked = !source.stream) }
        fun build(maker: MediaSource.Factory, url: String): MediaSource =
            // Kopya korumalı (DRM) içerik oynatılmaz; sayfanın kendi oynatıcısına dönülür.
            maker.setDrmSessionManagerProvider { DrmSessionManager.DRM_UNSUPPORTED }.createMediaSource(
                MediaItem.Builder().setUri(url).setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build(),
            )
        return when {
            source.stream && source.mime?.contains("dash") == true -> build(DashMediaSource.Factory(factory), source.url)
            source.stream -> build(
                HlsMediaSource.Factory(factory)
                    // Yayında bildirilmeyen altyazı için boş bir seçenek gösterilmez.
                    .setExtractorFactory(DefaultHlsExtractorFactory(0, false))
                    .setAllowChunklessPreparation(true),
                source.url,
            )
            source.audioUrl != null -> MergingMediaSource(
                build(ProgressiveMediaSource.Factory(factory), source.url),
                build(ProgressiveMediaSource.Factory(factory), source.audioUrl),
            )
            else -> build(ProgressiveMediaSource.Factory(factory), source.url)
        }
    }
}
