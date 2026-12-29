@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.ui.viewer

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.gtarayici.browser.R
import com.gtarayici.browser.player.PlayerAction
import com.gtarayici.browser.player.PlayerScreen
import com.gtarayici.browser.player.PlayerState
import com.gtarayici.browser.player.sound.PlayerSound
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import com.gtarayici.browser.viewer.FileKind
import com.gtarayici.browser.viewer.FileSource
import com.gtarayici.browser.viewer.ReadingPositions
import kotlinx.coroutines.delay

/** İndirilen ya da kasadaki video ve ses dosyası; G Oynatıcı'nın ekranını kullanır, kaldığı yerden devam eder. */
@Composable
internal fun MediaPlayer(
    source: FileSource,
    /** "2 / 5" gibi listedeki yeri. */
    place: String?,
    /** Listedeki sonraki/önceki dosya; yoksa null. */
    onSkip: ((Boolean) -> Unit)?,
    onMore: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val positions = remember { ReadingPositions(context) }
    val audioOnly = source.kind == FileKind.AUDIO
    val state = remember(source.key) {
        val sound = PlayerSound(context.applicationContext)
        val player = ExoPlayer.Builder(context, sound.renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source.dataSourceFactory(context)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(if (audioOnly) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(MediaItem.fromUri(source.mediaUri))
                val saved = positions.get(source.key)
                if (saved > 5_000) seekTo(saved)
                prepare()
                playWhenReady = true
            }
        PlayerState(player, sound, scope)
    }
    var error by remember { mutableStateOf<String?>(null) }
    var artwork by remember { mutableStateOf<Bitmap?>(null) }
    var title by remember { mutableStateOf<String?>(null) }
    val window = activity?.window
    val bars = remember(window) { window?.let { WindowCompat.getInsetsController(it, it.decorView) } }

    DisposableEffect(state) {
        val player = state.player
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            override fun onPlayerError(e: PlaybackException) {
                error = resources.getString(R.string.player_error)
            }

            override fun onMediaMetadataChanged(metadata: androidx.media3.common.MediaMetadata) {
                metadata.artworkData?.let { data -> artwork = BitmapFactory.decodeByteArray(data, 0, data.size) }
                title = metadata.title?.toString() ?: title
            }

            override fun onPlaybackStateChanged(playback: Int) {
                if (playback == Player.STATE_ENDED) positions.set(source.key, 0)
            }
        }
        player.addListener(listener)
        onDispose {
            if (player.playbackState != Player.STATE_ENDED) positions.set(source.key, player.currentPosition)
            player.removeListener(listener)
            state.release()
            player.release()
            state.sound.release()
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.let { it.attributes = it.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
            bars?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(state) {
        while (true) {
            delay(5_000)
            if (state.playing) positions.set(source.key, state.player.currentPosition)
        }
    }
    val thumb by produceState<Bitmap?>(null, source.key) { if (audioOnly) value = source.thumbnail() }

    GTarayiciTheme(mode = ThemeMode.DARK) {
        PlayerScreen(
            state = state,
            title = source.name,
            subtitle = place,
            artwork = if (audioOnly) ({ AudioArt(artwork ?: thumb, title ?: source.name) }) else null,
            error = error,
            livePreview = true,
            actions = listOfNotNull(onMore?.let { PlayerAction(Icons.Rounded.MoreHoriz, R.string.vault_more, it) }),
            onSkip = onSkip,
            onChrome = { shown ->
                if (!audioOnly) bars?.run {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    if (shown) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
                }
            },
            onClose = onClose,
        )
    }
}

@Composable
private fun AudioArt(artwork: Bitmap?, title: String) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 40.dp).padding(bottom = 230.dp, top = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = Color(0xFF2A2A2A), shadowElevation = 12.dp, modifier = Modifier.fillMaxWidth(0.8f).aspectRatio(1f)) {
            if (artwork != null) {
                Image(artwork.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Audiotrack, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(96.dp)) }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
