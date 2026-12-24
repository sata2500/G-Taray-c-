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
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.downloads.manager.ProxiedClient
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.launch

/**
 * "G Oynatıcı": sayfada oynayan videoyu tam ekran, hareketlerle yönetilen kendi oynatıcımızda gösterir. Uygulamadan
 * çıkılınca (ya da düğmeyle) küçük pencerede sürer. İzlenen video hiçbir yere kaydedilmez.
 */
class PlayerActivity : AppCompatActivity() {
    private val components by lazy { applicationContext.components }
    private lateinit var video: WebVideo
    private lateinit var player: ExoPlayer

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
        if (video.private && components.settings.securePrivateTabs.value) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(listener)
        load(PlayerSources.start(video.sources, components.dataSaver.active.value), video.startMs)
        ContextCompat.registerReceiver(this, pipActions, IntentFilter(ACTION_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            val mode by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = mode, private = video.private) {
                PlayerScreen(
                    player = player,
                    video = video,
                    sourceIndex = index,
                    pictureInPicture = inPip,
                    canPip = canPip,
                    onSource = { load(it, player.currentPosition) },
                    onPip = ::enterPip,
                    onDownload = {
                        components.webPlayer.requestDownload(video)
                        close(resume = false)
                    },
                    onWatchOnPage = { close(resume = true) },
                    onClose = { close(resume = false) },
                )
            }
        }
        // Küçük penceredeyken sayfadan başka bir video açıldı: yeni oynatıcı gelir, bu pencere kapanır.
        lifecycleScope.launch {
            components.webPlayer.current.collect { next ->
                if (next != null && next !== video) {
                    reported = true
                    finish()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this) { close(resume = false) }
    }

    private fun load(target: Int, positionMs: Long) {
        index = target
        val source = video.sources[target]
        player.setMediaSource(PlayerSources.create(components, source, video.private))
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
        if (!isInPictureInPictureMode) player.pause()
        // Tarayıcı ekranı arkada durduğunda kilitlemez (bkz. MainActivity.onStop); kilidi burası üstlenir.
        if (!isFinishing && !isChangingConfigurations && !isInPictureInPictureMode) components.appLock.lockAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::player.isInitialized) return
        if (isFinishing) report(resume = false)
        runCatching { unregisterReceiver(pipActions) }
        player.removeListener(listener)
        player.release()
    }

    private companion object {
        const val ACTION_TOGGLE = "com.gtarayici.browser.PLAYER_TOGGLE"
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

    fun create(components: Components, source: WebVideo.Source, private: Boolean): MediaSource {
        val client = {
            if (source.extracted) ProxiedClient { components.vpn.javaProxy(private = private) } else components.downloadQueue.clientFor(private)
        }
        val userAgent: ((String) -> String)? = if (source.extracted) YouTubeDownloader::userAgentFor else null
        val factory = FetchDataSource.Factory { RangeReader(client(), source.context, userAgent, chunked = !source.stream) }
        fun build(maker: MediaSource.Factory, url: String): MediaSource =
            // Kopya korumalı (DRM) içerik oynatılmaz; sayfanın kendi oynatıcısına dönülür.
            maker.setDrmSessionManagerProvider { DrmSessionManager.DRM_UNSUPPORTED }.createMediaSource(MediaItem.fromUri(url))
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
