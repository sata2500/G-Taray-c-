package com.gtarayici.browser.player.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Ses biçimlendirme: ekolayzır, gece modu (sıkıştırma), yükseltme ve taşmayı önleyen sınırlayıcı. */
internal class Shaper(private val channels: Int, private val rate: Int) {
    private var preset = Equalizer.FLAT
    private var filters: List<Biquad> = emptyList()
    private var level = 0f
    private var nightGain = 1f
    private var peak = 0f
    private val rise = step(0.01f)
    private val fall = step(0.4f)
    private val release = step(0.12f)

    private fun step(seconds: Float) = 1 - exp(-1f / (seconds * rate))

    fun reset() {
        filters.forEach { it.reset() }
        level = 0f
        nightGain = 1f
        peak = 0f
    }

    fun process(samples: FloatArray, start: Int, frames: Int, settings: SoundSettings) {
        if (settings.equalizer != preset) {
            preset = settings.equalizer
            filters = bands(preset)
        }
        if (settings.boost == 1f && !settings.night && filters.isEmpty()) return
        for (f in start until start + frames) {
            val at = f * channels
            var loud = 0f
            for (c in 0 until channels) {
                var x = samples[at + c]
                for (filter in filters) x = filter.next(c, x)
                samples[at + c] = x
                loud = maxOf(loud, abs(x))
            }
            var gain = settings.boost
            if (settings.night) {
                level += (loud * loud - level) * if (loud * loud > level) rise else fall
                val db = 10 * log10(level + 1e-9f)
                val wanted = 10f.pow((NIGHT_MAKEUP_DB - maxOf(0f, db - NIGHT_THRESHOLD_DB) * (1 - 1 / NIGHT_RATIO)) / 20)
                nightGain += (wanted - nightGain) * rise
                gain *= nightGain
            }
            val high = loud * gain
            peak = if (high > peak) high else peak + (high - peak) * release
            if (peak > CEILING) gain *= CEILING / peak
            for (c in 0 until channels) samples[at + c] = (samples[at + c] * gain).coerceIn(-1f, 1f)
        }
    }

    private fun bands(preset: Equalizer): List<Biquad> = when (preset) {
        Equalizer.FLAT -> emptyList()
        Equalizer.SPEECH -> listOf(shelf(180f, -7f, low = true), bell(2_800f, 5f, 0.8f), shelf(9_000f, -3f, low = false))
        Equalizer.BASS -> listOf(shelf(120f, 7f, low = true))
        Equalizer.TREBLE -> listOf(shelf(5_000f, 6f, low = false))
    }

    // Katsayılar: R. Bristow-Johnson, "Audio EQ Cookbook".
    private fun bell(hz: Float, db: Float, q: Float): Biquad {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * hz / rate
        val alpha = sin(w) / (2 * q)
        return Biquad(channels, 1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
    }

    private fun shelf(hz: Float, db: Float, low: Boolean): Biquad {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * minOf(hz, rate * 0.45f) / rate
        val s = if (low) 1.0 else -1.0
        val c = cos(w)
        val r = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
        return Biquad(
            channels,
            a * ((a + 1) - s * (a - 1) * c + r),
            s * 2 * a * ((a - 1) - s * (a + 1) * c),
            a * ((a + 1) - s * (a - 1) * c - r),
            (a + 1) + s * (a - 1) * c + r,
            -s * 2 * ((a - 1) + s * (a + 1) * c),
            (a + 1) + s * (a - 1) * c - r,
        )
    }

    private class Biquad(channels: Int, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        private val b0 = (b0 / a0).toFloat()
        private val b1 = (b1 / a0).toFloat()
        private val b2 = (b2 / a0).toFloat()
        private val a1 = (a1 / a0).toFloat()
        private val a2 = (a2 / a0).toFloat()
        private val z1 = FloatArray(channels)
        private val z2 = FloatArray(channels)

        fun next(c: Int, x: Float): Float {
            val y = b0 * x + z1[c]
            z1[c] = b1 * x - a1 * y + z2[c]
            z2[c] = b2 * x - a2 * y
            return y
        }

        fun reset() {
            z1.fill(0f)
            z2.fill(0f)
        }
    }

    private companion object {
        const val NIGHT_THRESHOLD_DB = -32f
        const val NIGHT_RATIO = 3f
        const val NIGHT_MAKEUP_DB = 12f
        const val CEILING = 0.97f
    }
}
