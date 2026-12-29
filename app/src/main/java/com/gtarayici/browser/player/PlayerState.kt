@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.gtarayici.browser.player.sound.PlayerSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Videonun bölümü (YouTube). */
data class Chapter(val startMs: Long, val title: String)

/**
 * Oynatıcı ekranının durumu. Ekran çizilmese de (küçük pencere, arka plan) süren işler buradadır: uyku zamanlayıcısı ve
 * A–B tekrarı.
 */
internal class PlayerState(val player: ExoPlayer, val sound: PlayerSound, private val scope: CoroutineScope) {
    var playing by mutableStateOf(player.isPlaying)
        private set
    var playback by mutableIntStateOf(player.playbackState)
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var live by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var buffered by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set

    /** Kullanıcının seçtiği hız; basılı tutma bunu değiştirmez. */
    var speed by mutableFloatStateOf(1f)
        private set
    var loop by mutableStateOf(false)
        private set
    var resize by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var loopStart by mutableStateOf<Long?>(null)
        private set
    var loopEnd by mutableStateOf<Long?>(null)
        private set
    var subtitleScale by mutableFloatStateOf(1f)
    var subtitleDelayMs by mutableLongStateOf(0L)
    var timer by mutableStateOf<SleepTimer?>(null)
        private set
    private var timerEnd = 0L

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            playing = p.isPlaying
            playback = p.playbackState
            tracks = p.currentTracks
            live = p.isCurrentMediaItemLive
        }

        override fun onPlaybackParametersChanged(parameters: PlaybackParameters) {
            sound.speed = parameters.speed
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED && timer == SleepTimer.END) timer = null
        }
    }

    init {
        player.addListener(listener)
        scope.launch {
            var ticks = 0
            while (isActive) {
                val a = loopStart
                val b = loopEnd
                if (a != null && b != null && player.currentPosition >= b) player.seekTo(a)
                if (ticks++ % 2 == 0) read()
                delay(125)
            }
        }
    }

    private fun read() {
        position = player.currentPosition
        buffered = player.bufferedPosition
        duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        val limit = timer?.minutes ?: return
        if (limit > 0 && System.currentTimeMillis() >= timerEnd) {
            timer = null
            player.pause()
        }
    }

    /** Uyku zamanlayıcısı "bitince" ise sıradaki videoya geçilmez. */
    val stopsAtEnd get() = timer == SleepTimer.END

    fun release() = player.removeListener(listener)

    fun changeSpeed(value: Float) {
        speed = value
        player.setPlaybackSpeed(value)
    }

    fun holdSpeed(value: Float?) = player.setPlaybackSpeed(value ?: speed)

    fun toggle() {
        if (playback == Player.STATE_ENDED) player.seekTo(0)
        if (player.isPlaying) player.pause() else player.play()
    }

    fun skip(ms: Long) = seek(player.currentPosition + ms)

    fun seek(ms: Long) {
        val end = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        player.seekTo(ms.coerceIn(0, end))
        position = player.currentPosition
    }

    fun toggleLoop() {
        loop = !loop
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /** A–B tekrarı: ilk dokunuş başlangıcı, ikincisi bitişi seçer, üçüncüsü kapatır. */
    fun nextLoopPoint() {
        val a = loopStart
        val now = player.currentPosition
        when {
            a == null -> loopStart = now
            loopEnd == null && now > a + 500 -> {
                loopEnd = now
                player.seekTo(a)
            }
            else -> clearLoopPoints()
        }
    }

    fun clearLoopPoints() {
        loopStart = null
        loopEnd = null
    }

    fun startTimer(value: SleepTimer?) {
        timer = value
        timerEnd = System.currentTimeMillis() + (value?.minutes ?: 0) * 60_000L
    }
}

/** Uyku zamanlayıcısı; [END] video bitince durur (sıradakine geçmez). */
internal enum class SleepTimer(val minutes: Int) { MIN_15(15), MIN_30(30), MIN_45(45), HOUR_1(60), HOUR_2(120), END(0) }

/** Basılı tutarken hız: parmak kaldırılmadan sağa kaydırmak artırır, sola kaydırmak azaltır. */
internal object HoldSpeed {
    const val START = 2f
    val STEPS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
    private const val STEP_DP = 26f

    /** Parmağın basıldığı yerden yatay uzaklığına ([dragDp]) göre hız. */
    fun at(dragDp: Float): Float {
        val index = STEPS.indexOf(START) + Math.round(dragDp / STEP_DP)
        return STEPS[index.coerceIn(0, STEPS.lastIndex)]
    }
}

/**
 * Parmakla ses ayarı tek ölçektedir: 0–1 telefonun sesi, üstü yükseltme (en çok 2). 1'de küçük bir durak vardır;
 * telefonun en yüksek sesi yanlışlıkla aşılmaz.
 */
internal object VolumeScale {
    private const val STOP = 0.15f
    const val MAX = 2f

    fun fromFinger(raw: Float): Float = when {
        raw <= 1f -> raw.coerceAtLeast(0f)
        raw <= 1f + STOP -> 1f
        else -> (raw - STOP).coerceAtMost(MAX)
    }

    fun toFinger(level: Float): Float = if (level > 1f) level + STOP else level
}

internal object Chapters {
    /** [positionMs] anındaki bölüm. */
    fun at(chapters: List<Chapter>, positionMs: Long): Chapter? = chapters.lastOrNull { it.startMs <= positionMs }
}

internal fun speedLabel(speed: Float): String {
    val text = "%.2f".format(java.util.Locale.ROOT, speed).trimEnd('0').trimEnd('.')
    return text.replace('.', ',') + "×"
}

internal fun time(ms: Long): String = android.text.format.DateUtils.formatElapsedTime((ms / 1000).coerceAtLeast(0))
