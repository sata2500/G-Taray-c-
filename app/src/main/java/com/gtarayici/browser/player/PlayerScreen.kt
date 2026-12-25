@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOn
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.compose.ui.platform.LocalConfiguration
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.Cue
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.gtarayici.browser.R
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.viewer.RESIZE
import com.gtarayici.browser.ui.viewer.SpeedButton
import com.gtarayici.browser.ui.viewer.TracksButton
import com.gtarayici.browser.ui.viewer.time
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val HOLD_SPEED = 2f
private const val HIDE_DELAY_MS = 3_500L

/**
 * G Oynatıcı'nın ekranı. Dokunmak denetimleri gösterir/gizler; sağa/sola çift dokunmak 10 sn sarar; basılı tutmak 2×
 * hızlandırır; yatay kaydırmak konumu, solda dikey kaydırmak parlaklığı, sağda sesi değiştirir. Kilit, yanlış dokunmaları önler.
 */
@Composable
internal fun PlayerScreen(
    player: ExoPlayer,
    video: WebVideo,
    sourceIndex: Int,
    /** Video hazırlanıyor ya da sıradakine geçiliyor. */
    loading: Boolean,
    pictureInPicture: Boolean,
    canPip: Boolean,
    onSource: (Int) -> Unit,
    /** Seçili dış altyazı ve satırları. */
    subtitle: Subtitle?,
    cues: List<SubtitleCue>,
    onSubtitle: (Subtitle?) -> Unit,
    onPip: () -> Unit,
    /** Sıradaki/önceki video (true: sonraki); yoksa düğmeler görünmez. */
    onSkip: ((Boolean) -> Unit)?,
    /** "Bu sitede kullanma"; kendiliğinden açılmadıysa null. */
    onNeverHere: (() -> Unit)?,
    onDownload: () -> Unit,
    onWatchOnPage: () -> Unit,
    onClose: () -> Unit,
) {
    val activity = LocalActivity.current
    val resources = LocalResources.current
    var chrome by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var qualityOpen by remember { mutableStateOf(false) }
    var tracksOpen by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var state by remember { mutableIntStateOf(Player.STATE_BUFFERING) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var live by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var loop by remember { mutableStateOf(false) }
    var resize by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<Pair<ImageVector, String>?>(null) }
    var fast by remember { mutableStateOf(false) }
    var seeking by remember { mutableStateOf<Long?>(null) }
    var view by remember { mutableStateOf<PlayerView?>(null) }
    val currentSpeed by rememberUpdatedState(speed)

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                playing = p.isPlaying
                state = p.playbackState
                tracks = p.currentTracks
                live = p.isCurrentMediaItemLive
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            buffered = player.bufferedPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
            delay(250)
        }
    }
    val listOpen = menuOpen || qualityOpen || tracksOpen
    LaunchedEffect(chrome, playing, seeking, listOpen) {
        if (chrome && playing && seeking == null && !listOpen) {
            delay(HIDE_DELAY_MS)
            chrome = false
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(900)
            hint = null
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    view = this
                }
            },
            update = { it.resizeMode = RESIZE[if (pictureInPicture) 0 else resize].first },
            modifier = Modifier.fillMaxSize(),
        )
        // Altyazı videonun üstüne, telefonun altyazı görünümü ayarlarıyla yazılır.
        val portrait = LocalConfiguration.current.let { it.screenHeightDp > it.screenWidthDp }
        LaunchedEffect(view, portrait, pictureInPicture) {
            view?.subtitleView?.setFractionalTextSize(if (portrait || pictureInPicture) 0.075f else 0.055f)
        }
        LaunchedEffect(view, cues) {
            val target = view?.subtitleView ?: return@LaunchedEffect
            if (cues.isEmpty()) return@LaunchedEffect
            var shown: String? = null
            try {
                while (true) {
                    val text = SubtitleParser.at(cues, player.currentPosition)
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
        if (pictureInPicture) return@Box

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(locked) {
                    detectTapGestures(
                        onTap = { chrome = !chrome },
                        onDoubleTap = if (locked) {
                            null
                        } else {
                            { at ->
                                val forward = at.x > size.width / 2
                                player.skip(if (forward) 10_000 else -10_000)
                                hint = (if (forward) Icons.Rounded.Forward10 else Icons.Rounded.Replay10) to
                                    resources.getString(if (forward) R.string.player_forward else R.string.player_back)
                            }
                        },
                        onLongPress = if (locked) {
                            null
                        } else {
                            {
                                if (player.isPlaying && !player.isCurrentMediaItemLive) {
                                    fast = true
                                    player.setPlaybackSpeed(HOLD_SPEED)
                                }
                            }
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (fast) {
                                fast = false
                                player.setPlaybackSpeed(currentSpeed)
                            }
                        },
                    )
                }
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    var mode = Drag.NONE
                    var start = 0L
                    var acc = 0f
                    var brightness = 0.5f
                    val audio = activity?.getSystemService(AudioManager::class.java)
                    detectDragGestures(
                        onDragStart = {
                            mode = Drag.NONE
                            acc = 0f
                            start = player.currentPosition
                            brightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                        },
                        onDragEnd = {
                            seeking?.let { player.seekTo(it) }
                            seeking = null
                        },
                        onDragCancel = { seeking = null },
                        onDrag = { change, drag ->
                            if (mode == Drag.NONE) {
                                mode = when {
                                    abs(drag.x) > abs(drag.y) -> Drag.SEEK
                                    change.position.x < size.width / 2 -> Drag.BRIGHTNESS
                                    else -> Drag.VOLUME
                                }
                            }
                            change.consume()
                            when (mode) {
                                Drag.BRIGHTNESS -> activity?.window?.let { w ->
                                    brightness = (brightness - drag.y / size.height).coerceIn(0.02f, 1f)
                                    w.attributes = w.attributes.apply { screenBrightness = brightness }
                                    hint = Icons.Rounded.BrightnessMedium to "%${(brightness * 100).toInt()}"
                                }
                                Drag.VOLUME -> if (audio != null) {
                                    acc -= drag.y
                                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val step = size.height / (max * 1.5f)
                                    val delta = (acc / step).toInt()
                                    acc -= delta * step
                                    val volume = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) + delta).coerceIn(0, max)
                                    if (delta != 0) audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
                                    hint = Icons.AutoMirrored.Rounded.VolumeUp to "%${volume * 100 / max}"
                                }
                                Drag.SEEK -> if (duration > 0) {
                                    acc += drag.x
                                    seeking = (start + (acc / size.width) * minOf(duration, 600_000L)).toLong().coerceIn(0, duration)
                                }
                                Drag.NONE -> Unit
                            }
                        },
                    )
                },
        )

        val waiting = loading || state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
        if (waiting) CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(72.dp))

        if (fast) Pill(Icons.Rounded.FastForward, stringResource(R.string.own_player_fast), Modifier.align(Alignment.TopCenter).padding(top = 32.dp))
        val centered = seeking?.let { null to (time(it) + " / " + time(duration)) } ?: hint
        if (centered != null) Pill(centered.first, centered.second, Modifier.align(Alignment.TopCenter).padding(top = 80.dp))

        // Kilitliyken yalnızca kilidi açma düğmesi görünür.
        AnimatedVisibility(chrome && locked, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterStart).padding(24.dp)) {
            Surface(onClick = { locked = false }, shape = CircleShape, color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White) {
                Icon(Icons.Rounded.Lock, stringResource(R.string.own_player_unlock), Modifier.padding(14.dp))
            }
        }

        AnimatedVisibility(chrome && !locked, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Action(Icons.AutoMirrored.Rounded.ArrowBack, R.string.action_back, onClose)
                    Column(Modifier.weight(1f)) {
                        Text(video.title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            UrlInput.displayUrl(video.pageUrl).substringBefore('/'),
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                    Action(Icons.Rounded.LockOpen, R.string.own_player_lock) { locked = true }
                    if (canPip) Action(Icons.Rounded.PictureInPictureAlt, R.string.own_player_pip, onPip)
                    Box {
                        Action(Icons.Rounded.MoreVert, R.string.vault_more) { menuOpen = true }
                        DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (!live) MenuRow(Icons.Rounded.Download, R.string.menu_download_video) { menuOpen = false; onDownload() }
                            MenuRow(Icons.Rounded.Language, R.string.own_player_on_page) { menuOpen = false; onWatchOnPage() }
                            onNeverHere?.let { MenuRow(Icons.Rounded.Block, R.string.own_player_never_here) { menuOpen = false; it() } }
                            if (!live) {
                                MenuRow(if (loop) Icons.Rounded.RepeatOn else Icons.Rounded.Repeat, R.string.player_loop) {
                                    menuOpen = false
                                    loop = !loop
                                    player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                                }
                            }
                        }
                    }
                }

                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(if (onSkip != null) 16.dp else 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    onSkip?.let { RoundAction(Icons.Rounded.SkipPrevious, R.string.pip_previous, 44.dp) { it(false) } }
                    if (!live) RoundAction(Icons.Rounded.Replay10, R.string.player_back, 52.dp) { player.skip(-10_000) }
                    val ended = state == Player.STATE_ENDED
                    if (waiting) {
                        Box(Modifier.size(72.dp))
                    } else {
                        Surface(
                            onClick = {
                                if (ended) player.seekTo(0)
                                if (player.isPlaying) player.pause() else player.play()
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(72.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (ended) Icons.Rounded.Replay else if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    stringResource(if (playing) R.string.pip_pause else R.string.pip_play),
                                    Modifier.size(40.dp),
                                )
                            }
                        }
                    }
                    if (!live) RoundAction(Icons.Rounded.Forward10, R.string.player_forward, 52.dp) { player.skip(10_000) }
                    onSkip?.let { RoundAction(Icons.Rounded.SkipNext, R.string.pip_next, 44.dp) { it(true) } }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (live) {
                            Surface(onClick = { player.seekToDefaultPosition() }, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.error) {
                                Text(
                                    stringResource(R.string.own_player_live),
                                    color = MaterialTheme.colorScheme.onError,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        } else {
                            Text(time(seeking ?: position), color = Color.White, style = MaterialTheme.typography.labelMedium)
                            SeekBar(seeking ?: position, buffered, duration, { seeking = it }, { seeking?.let(player::seekTo); seeking = null }, Modifier.weight(1f))
                            Text(time(duration), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (!live) SpeedButton(speed) { speed = it; player.setPlaybackSpeed(it) }
                        QualityButton(player, tracks, video, sourceIndex, onSource) { qualityOpen = it }
                        Box(Modifier.weight(1f))
                        TracksButton(player, tracks, video.subtitles, subtitle, onSubtitle) { tracksOpen = it }
                        Action(Icons.Rounded.AspectRatio, R.string.player_resize) {
                            resize = (resize + 1) % RESIZE.size
                            hint = Icons.Rounded.AspectRatio to resources.getString(RESIZE[resize].second)
                        }
                        Action(Icons.Rounded.ScreenRotation, R.string.player_rotate) {
                            val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                            activity?.requestedOrientation =
                                if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    }
                }
            }
        }
    }
}

private enum class Drag { NONE, BRIGHTNESS, VOLUME, SEEK }

private fun Player.skip(ms: Long) {
    val end = duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
    seekTo((currentPosition + ms).coerceIn(0, end))
}

/** Yüklenen kısmı da gösteren konum çubuğu. */
@Composable
private fun SeekBar(position: Long, buffered: Long, duration: Long, onChange: (Long) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    fun part(ms: Long) = if (duration > 0) (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { part(buffered) },
            color = Color.White.copy(alpha = 0.35f),
            trackColor = Color.White.copy(alpha = 0.2f),
            gapSize = 0.dp,
            drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth(),
        )
        Slider(
            value = part(position),
            enabled = duration > 0,
            onValueChange = { onChange((it * duration).toLong()) },
            onValueChangeFinished = onDone,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.Transparent,
            ),
        )
    }
}

/** Kalite: yayının sunduğu çözünürlükler ya da (YouTube) ayrı kaynaklar. Tek seçenek varsa görünmez. */
@Composable
private fun QualityButton(player: ExoPlayer, tracks: Tracks, video: WebVideo, sourceIndex: Int, onSource: (Int) -> Unit, onOpen: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    DisposableEffect(open) {
        onOpen(open)
        onDispose { onOpen(false) }
    }
    val extracted = video.sources.all { it.extracted }
    val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
    val heights = if (group == null || extracted) {
        emptyList()
    } else {
        (0 until group.length).filter { group.isTrackSupported(it) && group.getTrackFormat(it).height > 0 }
            .sortedWith(compareByDescending<Int> { group.getTrackFormat(it).height }.thenByDescending { group.getTrackFormat(it).bitrate })
            .distinctBy { group.getTrackFormat(it).height }
    }
    if (if (extracted) video.sources.size < 2 else heights.size < 2) return
    val override = group?.let { player.trackSelectionParameters.overrides[it.mediaTrackGroup] }
    val auto = stringResource(R.string.own_player_auto)
    val label = when {
        extracted -> "${video.sources[sourceIndex].height}p"
        override != null -> "${group.getTrackFormat(override.trackIndices.first()).height}p"
        else -> auto
    }
    Box(Modifier.padding(start = 8.dp)) {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = 0.15f)) {
            Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (extracted) {
                video.sources.forEachIndexed { i, source ->
                    DropdownMenuItem(text = { Text("${source.height}p") }, onClick = { open = false; if (i != sourceIndex) onSource(i) })
                }
            } else {
                DropdownMenuItem(text = { Text(auto) }, onClick = {
                    open = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
                })
                heights.forEach { i ->
                    DropdownMenuItem(text = { Text("${group!!.getTrackFormat(i).height}p") }, onClick = {
                        open = false
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group!!.mediaTrackGroup, i)).build()
                    })
                }
            }
        }
    }
}

@Composable
private fun Pill(icon: ImageVector?, text: String, modifier: Modifier) {
    Surface(color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White, shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, Modifier.padding(end = 8.dp)) }
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, stringResource(label), tint = Color.White) }
}

@Composable
private fun RoundAction(icon: ImageVector, label: Int, size: Dp, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Color.Black.copy(alpha = 0.45f), contentColor = Color.White, modifier = Modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, stringResource(label), Modifier.size(28.dp)) }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: Int, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}
