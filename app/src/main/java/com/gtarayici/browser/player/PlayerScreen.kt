@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.gtarayici.browser.R
import com.gtarayici.browser.player.sound.PlayerSound
import com.gtarayici.browser.player.sound.VoiceMode
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val HIDE_DELAY_MS = 3_500L
private val RESIZE = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to R.string.player_fit,
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to R.string.player_fill,
    AspectRatioFrameLayout.RESIZE_MODE_FILL to R.string.player_stretch,
)

/**
 * G Oynatıcı'nın ekranı; sayfalardaki videolar ve indirilen dosyalar aynı ekranı kullanır.
 *
 * Dokunmak denetimleri gösterir; kenara çift dokunmak 10 sn sarar (sürdürdükçe birikir), ortaya çift dokunmak
 * duraklatır; basılı tutmak hızlandırır ve parmak kaldırılmadan sağa/sola kaydırmak hızı ayarlar; yatay kaydırmak
 * konumu, solda dikey kaydırmak parlaklığı, sağda sesi (telefonun en yükseğinin üstüne de) değiştirir; iki parmak
 * görüntüyü büyütür. Kilit, yanlış dokunmaları önler.
 */
@Composable
internal fun PlayerScreen(
    state: PlayerState,
    title: String,
    subtitle: String?,
    /** Video hazırlanıyor ya da sıradakine geçiliyor. */
    loading: Boolean = false,
    pictureInPicture: Boolean = false,
    /** Görüntünün yerine çizilecek içerik (ses dosyasının kapağı); null: video. */
    artwork: (@Composable BoxScope.() -> Unit)? = null,
    error: String? = null,
    qualities: List<QualityOption> = emptyList(),
    subtitles: SubtitleChoice = SubtitleChoice(),
    chapters: List<Chapter> = emptyList(),
    /** Konum çubuğu sürüklenirken görüntü parmağı izler (cihazdaki dosyalar). */
    livePreview: Boolean = false,
    actions: List<PlayerAction> = emptyList(),
    onPip: (() -> Unit)? = null,
    /** Sıradaki/önceki (true: sonraki); yoksa düğmeler görünmez. */
    onSkip: ((Boolean) -> Unit)? = null,
    onChrome: (Boolean) -> Unit = {},
    onClose: () -> Unit,
) {
    val activity = LocalActivity.current
    val view = LocalView.current
    val resources = LocalResources.current
    val audioOnly = artwork != null
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<PanelPage?>(null) }
    /** Panelin açıldığı sayfa: düğmesinden doğrudan açılan sayfa geri tuşuyla kapanır, ana sayfaya uğramaz. */
    var opened by remember { mutableStateOf(PanelPage.MAIN) }
    fun open(page: PanelPage) {
        opened = page
        panel = page
    }
    var hint by remember { mutableStateOf<Pair<ImageVector, String>?>(null) }
    var held by remember { mutableStateOf<Float?>(null) }
    var seeking by remember { mutableStateOf<Long?>(null) }
    var level by remember { mutableStateOf<Pair<Drag, Float>?>(null) }
    var jump by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var surface by remember { mutableStateOf<PlayerView?>(null) }
    val waiting = error == null && (loading || state.playback == Player.STATE_BUFFERING || state.playback == Player.STATE_IDLE)
    val showChrome by rememberUpdatedState(onChrome)

    LaunchedEffect(chrome) { showChrome(chrome) }
    LaunchedEffect(chrome, state.playing, seeking, panel) {
        if (chrome && state.playing && seeking == null && panel == null && !audioOnly) {
            delay(HIDE_DELAY_MS)
            chrome = false
        }
    }
    LaunchedEffect(hint) { if (hint != null) { delay(900); hint = null } }
    // Yetişilemediği için kapanırsa söylenir; yoksa özellik sessizce çalışmıyor gibi görünür.
    val voice by state.sound.voice.collectAsState()
    LaunchedEffect(voice) {
        if (voice == PlayerSound.Voice.DOWNLOAD_FAILED) Toast.makeText(view.context, R.string.player_voice_download_failed, Toast.LENGTH_LONG).show()
        if (voice == PlayerSound.Voice.TOO_SLOW) Toast.makeText(view.context, R.string.player_voice_slow, Toast.LENGTH_LONG).show()
    }
    LaunchedEffect(jump) { if (jump != null) { delay(700); jump = null } }
    BackHandler(enabled = panel != null) { panel = if (panel == PanelPage.MAIN || panel == opened) null else PanelPage.MAIN }

    fun preview(ms: Long) {
        seeking = ms
        if (livePreview) state.player.seekTo(ms)
    }

    val gestures = remember(state) {
        object : PlayerGestures {
            var startPosition = 0L
            var startLevel = 0f
            override val locked get() = locked
            override val seekable get() = !audioOnly
            override fun tap() { chrome = !chrome }
            override fun toggle() {
                hint = (if (state.player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow) to
                    resources.getString(if (state.player.isPlaying) R.string.pip_pause else R.string.pip_play)
                state.toggle()
            }
            override fun skip(forward: Boolean, seconds: Int) {
                if (state.live) return
                state.skip(if (forward) 10_000 else -10_000)
                jump = forward to seconds
            }
            override fun holdStart(): Boolean {
                if (!state.player.isPlaying || state.live) return false
                held = HoldSpeed.START
                state.holdSpeed(HoldSpeed.START)
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                return true
            }
            override fun hold(dragDp: Float) {
                val speed = HoldSpeed.at(dragDp)
                if (speed == held) return
                held = speed
                state.holdSpeed(speed)
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            override fun holdEnd() {
                held = null
                state.holdSpeed(null)
            }
            override fun dragStart(mode: Drag) {
                startPosition = state.player.currentPosition
                startLevel = when (mode) {
                    Drag.SEEK -> 0f
                    Drag.BRIGHTNESS -> activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                    Drag.VOLUME -> {
                        val boost = state.sound.settings.value.boost
                        VolumeScale.toFinger(if (boost > 1f) boost else volume().let { (now, max) -> now.toFloat() / max })
                    }
                }
                if (mode == Drag.SEEK && livePreview) state.player.isScrubbingModeEnabled = true
            }
            override fun drag(mode: Drag, amount: Float) {
                when (mode) {
                    Drag.SEEK -> if (state.duration > 0 && !state.live) {
                        preview((startPosition + (amount * minOf(state.duration, 600_000L)).toLong()).coerceIn(0, state.duration))
                    }
                    Drag.BRIGHTNESS -> activity?.window?.let { window ->
                        val value = (startLevel + amount).coerceIn(0.02f, 1f)
                        window.attributes = window.attributes.apply { screenBrightness = value }
                        level = mode to value
                    }
                    Drag.VOLUME -> {
                        val value = VolumeScale.fromFinger(startLevel + amount * 1.3f)
                        val max = volume().second
                        audio()?.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(minOf(value, 1f) * max), 0)
                        if (value == 1f && (level?.second ?: 1f) != 1f) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        state.sound.update { it.copy(boost = maxOf(1f, value)) }
                        level = mode to value
                    }
                }
            }
            override fun dragEnd(mode: Drag, cancelled: Boolean) {
                level = null
                if (mode != Drag.SEEK) return
                val target = if (cancelled) startPosition.takeIf { livePreview } else seeking
                if (livePreview) state.player.isScrubbingModeEnabled = false
                if (seeking != null) target?.let(state::seek)
                seeking = null
            }
            override fun pinch(zoom: Float, pan: Offset) {
                val target = surface?.videoSurfaceView ?: return
                state.zoom = (state.zoom * zoom).coerceIn(1f, 5f)
                val x = target.width * (state.zoom - 1) / 2
                val y = target.height * (state.zoom - 1) / 2
                target.scaleX = state.zoom
                target.scaleY = state.zoom
                target.translationX = (target.translationX + pan.x).coerceIn(-x, x)
                target.translationY = (target.translationY + pan.y).coerceIn(-y, y)
                hint = Icons.Rounded.ZoomIn to "%${Math.round(state.zoom * 100)}"
            }
            override fun pinchEnd() {
                if (state.zoom < 1.05f) resetZoom()
            }
            fun resetZoom() {
                state.zoom = 1f
                surface?.videoSurfaceView?.animate()?.scaleX(1f)?.scaleY(1f)?.translationX(0f)?.translationY(0f)?.setDuration(150)?.start()
            }
            private fun audio() = view.context.getSystemService(AudioManager::class.java)
            private fun volume(): Pair<Int, Int> {
                val manager = audio() ?: return 0 to 1
                return manager.getStreamVolume(AudioManager.STREAM_MUSIC) to manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            }
        }
    }

    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (artwork != null) {
                artwork()
            } else {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            player = state.player
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            // Yakınlaştırılan görüntü videonun şeridinde kesilmesin, boş kenarlara da yayılsın.
                            clipChildren = false
                            surface = this
                        }
                    },
                    update = { it.resizeMode = RESIZE[if (pictureInPicture) 0 else state.resize].first },
                    modifier = Modifier.fillMaxSize(),
                )
                LaunchedEffect(pictureInPicture) { if (pictureInPicture) gestures.resetZoom() }
                SubtitleLines(state, surface, subtitles, pictureInPicture)
            }
            if (pictureInPicture) return@Box

            Box(Modifier.fillMaxSize().pointerInput(gestures) { playerGestures(scope, gestures) })

            jump?.let { (forward, seconds) -> JumpWave(forward, seconds) }
            level?.let { (mode, value) -> LevelBar(mode, value) }
            if (waiting) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(64.dp))
            error?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp)) }

            val top = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing)
            AnimatedVisibility(held != null, enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut(), modifier = top.padding(top = 20.dp)) {
                SpeedScale(held ?: HoldSpeed.START)
            }
            seeking?.let { SeekInfo(it, gestures.startPosition, chapters, state.duration, top.padding(top = 76.dp)) }
            AnimatedVisibility(hint != null && seeking == null, enter = fadeIn(), exit = fadeOut(), modifier = top.padding(top = 76.dp)) {
                var shown by remember { mutableStateOf(hint) }
                hint?.let { shown = it }
                shown?.let { (icon, text) -> Pill(icon, text) }
            }

            // Kilitliyken yalnızca kilidi açma düğmesi görünür.
            AnimatedVisibility(chrome && locked, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterStart).padding(24.dp)) {
                GlassButton(Icons.Rounded.Lock, R.string.own_player_unlock, 52.dp) { locked = false }
            }

            AnimatedVisibility((chrome || audioOnly) && !locked && held == null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, R.string.action_back, 44.dp, onClick = onClose)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            subtitle?.let { Text(it, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        }
                        GlassGroup {
                            if (!audioOnly) Action(Icons.Rounded.LockOpen, R.string.own_player_lock) { locked = true }
                            onPip?.let { Action(Icons.Rounded.PictureInPictureAlt, R.string.own_player_pip, onClick = it) }
                            Action(Icons.Rounded.Tune, R.string.player_settings) { open(PanelPage.MAIN) }
                        }
                    }

                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(if (onSkip != null) 14.dp else 32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { if (!audioOnly) Transport(state, waiting, onSkip) }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        if (audioOnly) {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) { Transport(state, waiting, onSkip) }
                        }
                        TimeRow(state, seeking, chapters) { open(PanelPage.CHAPTERS) }
                        if (!state.live) {
                            SeekBar(
                                position = seeking ?: state.position,
                                state = state,
                                chapters = chapters,
                                onStart = { gestures.dragStart(Drag.SEEK) },
                                onChange = ::preview,
                                onDone = { gestures.dragEnd(Drag.SEEK, cancelled = false) },
                            )
                        }
                        BottomRow(state, qualities, subtitles, audioOnly, onPanel = ::open) {
                            if (state.zoom != 1f) gestures.resetZoom() else state.resize = (state.resize + 1) % RESIZE.size
                            hint = Icons.Rounded.AspectRatio to resources.getString(RESIZE[state.resize].second)
                        }
                    }
                }
            }

            PanelLayer(panel, onDismiss = { panel = null }) { page ->
                PlayerPanel(state, page, { panel = it }, { panel = null }, qualities, subtitles, chapters, actions, video = !audioOnly)
            }
        }
    }
}

/** Dışarıdan yüklenen altyazı videonun üstüne, telefonun altyazı görünümü ayarlarıyla yazılır. */
@Composable
private fun SubtitleLines(state: PlayerState, surface: PlayerView?, subtitles: SubtitleChoice, small: Boolean) {
    val portrait = LocalWindowInfo.current.containerSize.let { it.height > it.width }
    LaunchedEffect(surface, portrait, small, state.subtitleScale) {
        surface?.subtitleView?.setFractionalTextSize((if (portrait || small) 0.075f else 0.055f) * if (small) 1f else state.subtitleScale)
    }
    LaunchedEffect(surface, subtitles.cues, state.subtitleDelayMs) {
        val target = surface?.subtitleView ?: return@LaunchedEffect
        if (subtitles.cues.isEmpty()) return@LaunchedEffect
        var shown: String? = null
        try {
            while (true) {
                // Görüntünün boyutu bilinmeden yazılan altyazı bütün ekrana göre ölçeklenip dev gibi görünür.
                val text = if (state.player.videoSize.height == 0) null else SubtitleParser.at(subtitles.cues, state.player.currentPosition - state.subtitleDelayMs)
                if (text != shown) {
                    shown = text
                    target.setCues(text?.let { listOf(Cue.Builder().setText(it).build()) } ?: emptyList())
                }
                delay(100)
            }
        } finally {
            target.setCues(emptyList())
        }
    }
}

// --- Denetimler ---

@Composable
private fun RowScope.Transport(state: PlayerState, waiting: Boolean, onSkip: ((Boolean) -> Unit)?) {
    onSkip?.let { GlassButton(Icons.Rounded.SkipPrevious, R.string.pip_previous, 48.dp) { it(false) } }
    if (!state.live) GlassButton(Icons.Rounded.Replay10, R.string.player_back, 52.dp) { state.skip(-10_000) }
    if (waiting) {
        Box(Modifier.size(76.dp))
    } else {
        val icon = if (state.playback == Player.STATE_ENDED) Icons.Rounded.Replay else if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
        Surface(
            onClick = state::toggle,
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.92f),
            contentColor = Color.Black,
            modifier = Modifier.size(76.dp),
        ) {
            AnimatedContent(icon, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.6f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.6f)) }, label = "oynat") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(it, stringResource(if (state.playing) R.string.pip_pause else R.string.pip_play), Modifier.size(42.dp))
                }
            }
        }
    }
    if (!state.live) GlassButton(Icons.Rounded.Forward10, R.string.player_forward, 52.dp) { state.skip(10_000) }
    onSkip?.let { GlassButton(Icons.Rounded.SkipNext, R.string.pip_next, 48.dp) { it(true) } }
}

@Composable
private fun TimeRow(state: PlayerState, seeking: Long?, chapters: List<Chapter>, onChapters: () -> Unit) {
    var remaining by remember { mutableStateOf(false) }
    val position = seeking ?: state.position
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.live) {
            Surface(onClick = { state.player.seekToDefaultPosition() }, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.error) {
                Text(
                    stringResource(R.string.own_player_live),
                    color = MaterialTheme.colorScheme.onError,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            return@Row
        }
        Text(time(position), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        val end = if (remaining) "−" + time(state.duration - position) else time(state.duration)
        Text(
            " / $end",
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { remaining = !remaining }.padding(vertical = 6.dp),
        )
        Chapters.at(chapters, position)?.let {
            Text(
                "·  ${it.title}  ›",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onChapters).padding(6.dp),
            )
        }
    }
}

@Composable
private fun BottomRow(
    state: PlayerState,
    qualities: List<QualityOption>,
    subtitles: SubtitleChoice,
    audioOnly: Boolean,
    onPanel: (PanelPage) -> Unit,
    onResize: () -> Unit,
) {
    val activity = LocalActivity.current
    val sound by state.sound.settings.collectAsState()
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassGroup {
            if (!state.live) TextAction(speedLabel(state.speed), stringResource(R.string.player_speed), state.speed != 1f) { onPanel(PanelPage.SPEED) }
            if (qualities.size > 1) TextAction(qualities.firstOrNull { it.selected }?.label.orEmpty(), stringResource(R.string.player_quality), false) { onPanel(PanelPage.QUALITY) }
            Action(Icons.Rounded.RecordVoiceOver, R.string.player_voice, on = sound.voice != VoiceMode.OFF) { onPanel(PanelPage.SOUND) }
            state.timer?.let { Action(Icons.Rounded.Bedtime, R.string.player_timer, on = true) { onPanel(PanelPage.TIMER) } }
        }
        Box(Modifier.weight(1f))
        if (audioOnly && !hasTracks(state, subtitles)) return@Row
        GlassGroup {
            if (hasTracks(state, subtitles)) Action(Icons.Rounded.ClosedCaption, R.string.player_tracks, on = subtitles.chosen != null) { onPanel(PanelPage.TRACKS) }
            if (!audioOnly) {
                Action(Icons.Rounded.AspectRatio, R.string.player_resize, onClick = onResize)
                Action(Icons.Rounded.ScreenRotation, R.string.player_rotate) {
                    val landscape = activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE
                    activity?.requestedOrientation =
                        if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
            }
        }
    }
}

/** Konum çubuğu: yüklenen kısım, bölüm araları ve A–B aralığı görünür; tutunca kalınlaşır. */
@Composable
private fun SeekBar(position: Long, state: PlayerState, chapters: List<Chapter>, onStart: () -> Unit, onChange: (Long) -> Unit, onDone: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val thickness by animateDpAsState(if (held) 10.dp else 5.dp, label = "çubuk")
    val accent = MaterialTheme.colorScheme.primary
    val duration = state.duration
    fun part(ms: Long) = if (duration > 0) (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val label = stringResource(R.string.player_position)
    val total by rememberUpdatedState(duration)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(part(position), 0f..1f)
                setProgress { state.seek((it * duration).toLong()); true }
            }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (total <= 0) return@awaitEachGesture
                    fun at(x: Float) = ((x / size.width).coerceIn(0f, 1f) * total).toLong()
                    down.consume()
                    held = true
                    onStart()
                    try {
                        onChange(at(down.position.x))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            onChange(at(change.position.x))
                        }
                    } finally {
                        held = false
                        onDone()
                    }
                }
            },
    ) {
        val height = thickness.toPx()
        track(0f, 1f, height, Color.White.copy(alpha = 0.24f))
        track(0f, part(state.buffered), height, Color.White.copy(alpha = 0.32f))
        val a = state.loopStart
        if (a != null) track(part(a), part(state.loopEnd ?: position), height, accent.copy(alpha = 0.45f))
        track(0f, part(position), height, accent)
        chapters.forEach { chapter ->
            if (chapter.startMs > 0) {
                val x = part(chapter.startMs) * size.width
                drawRect(Color.Black.copy(alpha = 0.75f), Offset(x - 1.dp.toPx(), center.y - height / 2), Size(2.dp.toPx(), height))
            }
        }
        drawCircle(Color.White, if (held) 9.dp.toPx() else 6.5.dp.toPx(), Offset(part(position) * size.width, center.y))
    }
}

private fun DrawScope.track(from: Float, to: Float, height: Float, color: Color) {
    if (to <= from) return
    drawRoundRect(color, Offset(from * size.width, center.y - height / 2), Size((to - from) * size.width, height), CornerRadius(height / 2))
}

// --- Bilgiler ---

/** Basılı tutarken hız ölçeği: seçili hız büyük, komşuları noktalarla. */
@Composable
private fun SpeedScale(speed: Float) {
    Column(Modifier.glass(RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (speed < 1f) Icons.Rounded.FastRewind else Icons.Rounded.FastForward, null, Modifier.size(20.dp))
            Text(speedLabel(speed), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
        val accent = MaterialTheme.colorScheme.primary
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            HoldSpeed.STEPS.forEach { step ->
                val on = step == speed
                Box(Modifier.size(width = if (on) 18.dp else 6.dp, height = 6.dp).background(if (on) accent else Color.White.copy(alpha = if (step == 1f) 0.8f else 0.35f), CircleShape))
            }
        }
        Text(stringResource(R.string.player_hold_hint), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun SeekInfo(target: Long, from: Long, chapters: List<Chapter>, duration: Long, modifier: Modifier) {
    Column(modifier.glass(RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(time(target), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(" / ${time(duration)}", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
        }
        val change = target - from
        val chapter = Chapters.at(chapters, target)?.title
        Text(
            listOfNotNull((if (change < 0) "−" else "+") + time(abs(change)), chapter).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 280.dp),
        )
    }
}

/** Dikey gösterge. Parlaklık solda, ses sağda kaydırılır; gösterge parmağın altında kalmasın diye karşı kenardadır. Sesin telefon sınırını aşan kısmı ayrı renktedir. */
@Composable
private fun BoxScope.LevelBar(mode: Drag, value: Float) {
    val volume = mode == Drag.VOLUME
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .align(if (volume) Alignment.CenterStart else Alignment.CenterEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp)
            .glass(RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("%${Math.round(value * 100)}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.widthIn(min = 40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Canvas(Modifier.padding(vertical = 10.dp).size(width = 6.dp, height = 120.dp)) {
            val radius = CornerRadius(size.width / 2)
            fun bar(part: Float, color: Color) = drawRoundRect(color, Offset(0f, size.height * (1 - part)), Size(size.width, size.height * part), radius)
            bar(1f, Color.White.copy(alpha = 0.25f))
            bar(minOf(value, 1f), Color.White)
            if (value > 1f) bar(value - 1f, accent)
        }
        Icon(if (volume) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.BrightnessMedium, null, Modifier.size(22.dp))
    }
}

/** Çift dokunarak sarma: ekranın kenarında yarım daire ve biriken süre. */
@Composable
private fun BoxScope.JumpWave(forward: Boolean, seconds: Int) {
    Box(Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.34f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.height * 0.9f
            drawCircle(Color.White.copy(alpha = 0.14f), radius, Offset(if (forward) radius else size.width - radius, center.y))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (forward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind, null, Modifier.size(32.dp))
            Text(stringResource(R.string.player_seconds, seconds), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Pill(icon: ImageVector, text: String) {
    Row(Modifier.glass(CircleShape).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

// --- Cam yüzeyler ---

/** Videonun üstündeki cam: yarı saydam koyu dolgu ve ince açık kenar (video ayrı yüzeyde olduğu için bulanıklaştırılamaz). */
private fun Modifier.glass(shape: Shape, alpha: Float = 0.5f) = clip(shape)
    .background(Color(0xFF14161A).copy(alpha = alpha))
    .border(1.dp, Color.White.copy(alpha = 0.14f), shape)

@Composable
private fun GlassGroup(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.glass(CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
private fun GlassButton(icon: ImageVector, label: Int, size: Dp, onClick: () -> Unit) {
    Box(Modifier.size(size).glass(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, stringResource(label), Modifier.size(size * 0.52f))
    }
}

@Composable
private fun Action(icon: ImageVector, label: Int, on: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Icon(icon, stringResource(label), Modifier.size(22.dp), tint = if (on) MaterialTheme.colorScheme.primary else Color.White)
    }
}

@Composable
private fun TextAction(text: String, label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = label, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.primary else Color.White)
    }
}

/** Panel: yatay ekranda sağdan, dikeyde alttan gelir; dışına dokununca kapanır. */
@Composable
private fun PanelLayer(page: PanelPage?, onDismiss: () -> Unit, content: @Composable (PanelPage) -> Unit) {
    var last by remember { mutableStateOf(PanelPage.MAIN) }
    page?.let { last = it }
    if (page != null) Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume(); onDismiss() } })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth > maxHeight
        AnimatedVisibility(
            visible = page != null,
            enter = fadeIn() + if (side) slideInHorizontally { it / 3 } else slideInVertically { it / 3 },
            exit = fadeOut() + if (side) slideOutHorizontally { it / 3 } else slideOutVertically { it / 3 },
            modifier = Modifier.align(if (side) Alignment.CenterEnd else Alignment.BottomCenter),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Box(
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(12.dp)
                        .then(if (side) Modifier.width(380.dp).heightIn(max = this@BoxWithConstraints.maxHeight) else Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.62f))
                        .clip(RoundedCornerShape(28.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
                        .pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } },
                ) { content(last) }
            }
        }
    }
}
