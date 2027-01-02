package com.gtarayici.browser.bridge

import android.graphics.SweepGradient
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Çalışırken bir dikdörtgenin çevresinde dönen mor-beyaz ışık. Renk, kenardaki noktanın başa uzaklığından bulunur; böylece ışık
 * uzun ve kısa kenarda aynı hızla ilerler. Araç dururken ışık da durur ve yalnızca sabit bir mor kalır.
 */
class EdgeLight {
    /** Işığın başı, çevrenin 0–1 arası bir yerinde. */
    var head = 0f
        private set

    /** 0: sabit mor, 1: tam dönen ışık. Arası yumuşak geçiş. */
    var strength = 0f
        private set
    private var last = 0L

    private var width = 0f
    private var height = 0f
    private val angles = FloatArray(SAMPLES + 1)

    /** Zamanı ilerletir; çizilecek yeni bir şey kalmadıysa false. */
    fun step(now: Long, working: Boolean): Boolean {
        val passed = if (last == 0L) 0L else (now - last).coerceIn(0, 100)
        val target = if (working) 1f else 0f
        val settled = strength == target && !working
        last = if (settled) 0 else now
        if (settled) return false
        val change = passed / FADE_MS
        strength = if (working) (strength + change).coerceAtMost(1f) else (strength - change).coerceAtLeast(0f)
        head = (head + passed / TURN_MS) % 1f
        return true
    }

    /** Sol üst köşesi (0, 0) olan çerçevenin o anki boyası. */
    fun shader(width: Float, height: Float): SweepGradient {
        if (width != this.width || height != this.height) {
            this.width = width
            this.height = height
            for (i in 0..SAMPLES) angles[i] = angleAt(i / SAMPLES.toFloat(), width, height)
        }
        return SweepGradient(width / 2, height / 2, IntArray(SAMPLES + 1) { colorAt(it / SAMPLES.toFloat() - head, strength) }, angles)
    }

    companion object {
        const val SAMPLES = 96
        private const val TURN_MS = 3_600f
        private const val FADE_MS = 600f

        /** Çevrede karşılıklı iki ışık döner. */
        private const val LIGHTS = 2
        private const val LEAD = 0.07f
        private const val STILL_ALPHA = 0.55f
        private const val DIM_ALPHA = 0.38f
        private const val PURPLE = 0xFF8B3DFF.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()

        /** Çevrenin [at] (0–1) noktasının, merkezden bakılınca açısı (0–1, sağ ortadan saat yönünde). */
        fun angleAt(at: Float, width: Float, height: Float): Float {
            if (at <= 0f) return 0f
            if (at >= 1f) return 1f
            val halfW = width / 2
            val halfH = height / 2
            var left = at * 2 * (width + height)
            val (x, y) = when {
                left < halfH -> halfW to left
                (left - halfH).also { left = it } < width -> halfW - left to halfH
                (left - width).also { left = it } < height -> -halfW to halfH - left
                (left - height).also { left = it } < width -> left - halfW to -halfH
                else -> halfW to (left - width) - halfH
            }
            val angle = atan2(y, x) / (2 * PI.toFloat())
            return if (angle < 0) angle + 1f else angle
        }

        /** [behind]: ışığın başına göre yer; kuyruk başın arkasında kalır. */
        fun colorAt(behind: Float, strength: Float): Int {
            // Baş ileri doğru gider: önündeki noktalar küçük artı, arkasındakiler 1'e yakın değerdedir.
            val place = ((behind * LIGHTS) % 1f + 1f) % 1f
            val bright = (if (place < LEAD) 1f - place / LEAD else ((place - LEAD) / (1f - LEAD)).pow(2.4f)) * strength
            val alpha = STILL_ALPHA + (DIM_ALPHA - STILL_ALPHA) * strength + (1f - DIM_ALPHA) * bright
            val white = bright.pow(1.5f)
            return ((255 * alpha.coerceIn(0f, 1f)).roundToInt() shl 24) or (mix(PURPLE shr 16, WHITE shr 16, white) shl 16) or (mix(PURPLE shr 8, WHITE shr 8, white) shl 8) or mix(PURPLE, WHITE, white)
        }

        private fun mix(from: Int, to: Int, at: Float): Int {
            val a = from and 0xFF
            return (a + ((to and 0xFF) - a) * at).roundToInt()
        }
    }
}
