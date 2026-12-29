package com.gtarayici.browser.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class Drag { SEEK, BRIGHTNESS, VOLUME }

/** Oynatıcının hareketleri; hepsi tek yerde çözülür ki birbirine karışmasın. */
internal interface PlayerGestures {
    /** Kilitliyken yalnızca dokunma çalışır. */
    val locked: Boolean

    /** Yatay kaydırma sarar mı (ses dosyasında yana kaydırmak sıradaki dosyaya geçer). */
    val seekable: Boolean

    fun tap()

    /** Çift dokunma ortada: oynat/duraklat. */
    fun toggle()

    /** Kenara art arda dokunma: her dokunuş 10 sn ekler; [seconds] toplamdır. */
    fun skip(forward: Boolean, seconds: Int)

    /** Basılı tutma başladı; kullanılamıyorsa (duraklatılmış, canlı) false. */
    fun holdStart(): Boolean
    fun hold(dragDp: Float)
    fun holdEnd()

    fun dragStart(mode: Drag)

    /** [amount]: başlangıçtan beri alınan yolun ekrana oranı (sağa ve yukarı artı). */
    fun drag(mode: Drag, amount: Float)
    fun dragEnd(mode: Drag, cancelled: Boolean)

    fun pinch(zoom: Float, pan: Offset)
    fun pinchEnd()
}

private enum class Kind { TAP, DRAG, PINCH }

internal suspend fun PointerInputScope.playerGestures(scope: CoroutineScope, on: PlayerGestures) {
    var pendingTap: Job? = null
    var lastTap = 0L
    var lastSide = 0
    var streak = 0
    awaitEachGesture {
        val down = awaitFirstDown()
        val slop = viewConfiguration.touchSlop
        var at = down.position
        val kind = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } > 1) return@withTimeoutOrNull Kind.PINCH
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Kind.TAP
                at = change.position
                if (!change.pressed) return@withTimeoutOrNull if (change.isConsumed) Kind.DRAG else Kind.TAP
                if ((at - down.position).getDistance() > slop) return@withTimeoutOrNull Kind.DRAG
            }
            @Suppress("UNREACHABLE_CODE")
            Kind.TAP
        }
        when {
            kind == Kind.TAP -> {
                val side = if (at.x < size.width * 0.35f) -1 else if (at.x > size.width * 0.65f) 1 else 0
                val now = System.currentTimeMillis()
                val again = side == lastSide
                when {
                    on.locked -> on.tap()
                    streak > 0 && again && now - lastTap < STREAK_MS -> on.skip(side > 0, ++streak * 10)
                    again && now - lastTap < viewConfiguration.doubleTapTimeoutMillis -> {
                        pendingTap?.cancel()
                        if (side == 0) on.toggle() else {
                            streak = 1
                            on.skip(side > 0, 10)
                        }
                    }
                    else -> {
                        streak = 0
                        pendingTap?.cancel()
                        pendingTap = scope.launch {
                            delay(viewConfiguration.doubleTapTimeoutMillis)
                            on.tap()
                        }
                    }
                }
                lastTap = now
                lastSide = side
            }
            on.locked -> Unit
            kind == null -> if (on.holdStart()) {
                try {
                    follow(down.id) { on.hold((it.x - down.position.x).toDp().value) }
                } finally {
                    on.holdEnd()
                }
            }
            kind == Kind.PINCH -> try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) on.pinch(event.calculateZoom(), event.calculatePan())
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                on.pinchEnd()
            }
            else -> {
                val first = at - down.position
                val mode = when {
                    abs(first.x) > abs(first.y) -> Drag.SEEK
                    down.position.x < size.width / 2 -> Drag.BRIGHTNESS
                    else -> Drag.VOLUME
                }
                if (mode != Drag.SEEK || on.seekable) {
                    var finished = false
                    on.dragStart(mode)
                    try {
                        finished = follow(down.id) {
                            on.drag(mode, if (mode == Drag.SEEK) (it.x - at.x) / size.width else (at.y - it.y) / size.height)
                        }
                    } finally {
                        on.dragEnd(mode, cancelled = !finished)
                    }
                }
            }
        }
    }
}

/** Parmak kalkana kadar izler; hareketi başkası aldıysa false. */
private suspend fun AwaitPointerEventScope.follow(id: PointerId, onMove: (Offset) -> Unit): Boolean {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return false
        if (change.isConsumed) return false
        if (!change.pressed) return true
        onMove(change.position)
        change.consume()
    }
}

private const val STREAK_MS = 700L
