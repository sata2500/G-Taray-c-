package com.gtarayici.browser.ui.components

import kotlin.math.abs
import kotlin.math.min

/**
 * Bir parmak hareketinin "aşağı çekerek yenile" sayılıp sayılmayacağı.
 *
 * Yanlışlıkla yenilemenin üç yaygın hâli elenir: sayfayı hızla başa kaydırırken gelen son fiske (süre ve ara),
 * çapraz ya da yana hareket (yön) ve iki parmakla ya da çift dokunup sürükleyerek yakınlaştırma.
 */
internal class PullGesture(private val slop: Float) {
    private var startX = 0f
    private var startY = 0f
    private var startAt = 0L
    private var rejected = false
    private var moved = false
    private var lastEndAt = Long.MIN_VALUE / 2
    private var lastWasScroll = false

    fun down(x: Float, y: Float, at: Long) {
        val since = at - lastEndAt
        startX = x
        startY = y
        startAt = at
        moved = false
        rejected = since < if (lastWasScroll) SCROLL_REST_MS else DOUBLE_TAP_MS
    }

    fun secondFinger() {
        rejected = true
    }

    /** Hareket yenileme için uygun mu: belirgin biçimde aşağı doğru. */
    fun accepts(x: Float, y: Float): Boolean {
        val dx = abs(x - startX)
        val dy = y - startY
        if (dx > slop || abs(dy) > slop) moved = true
        if (dx > slop && dx * STEEPNESS > dy) rejected = true
        if (dy < -slop) rejected = true
        return !rejected && dy > slop && dy > dx * STEEPNESS
    }

    /** Bırakınca yenilensin mi: kısa süren hareket kaydırma fiskesidir. */
    fun deliberate(at: Long) = !rejected && at - startAt >= MIN_PULL_MS

    /** [pulled] true ise hareket yenileme olarak kullanıldı; ardından hemen yeniden çekilebilir. */
    fun end(at: Long, pulled: Boolean) {
        lastEndAt = at
        lastWasScroll = moved && !pulled
        if (pulled) lastEndAt = Long.MIN_VALUE / 2
    }

    companion object {
        private const val STEEPNESS = 1.7f
        private const val MIN_PULL_MS = 260L
        private const val DOUBLE_TAP_MS = 300L
        private const val SCROLL_REST_MS = 500L

        /** Parmağın inmesi gereken yolun yarısı (bileşen hareketi yarı hızla izler); kısa ekranda azalır. */
        fun distance(heightPx: Int, density: Float): Int = min(112 * density, heightPx * 0.2f).toInt().coerceAtLeast((64 * density).toInt())
    }
}
