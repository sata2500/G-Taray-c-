package com.gtarayici.browser.player.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundEngineTest {
    private val rate = 48_000
    private fun stereo(frames: Int) = FloatArray(frames * 2) {
        val t = it / 2
        if (it % 2 == 0) (0.4 * sin(2 * PI * 440 * t / rate)).toFloat() else (0.3 * sin(2 * PI * 1000 * t / rate)).toFloat()
    }

    private fun run(input: FloatArray, channels: Int, settings: SoundSettings, model: VoiceModel? = null, block: Int = 1000): FloatArray {
        val engine = SoundEngine(channels, rate, model)
        val out = ArrayList<Float>()
        fun take() {
            for (i in 0 until engine.available * channels) out += engine.output[i]
            engine.consumed()
        }
        val frames = input.size / channels
        var at = 0
        while (at < frames) {
            val n = minOf(block, frames - at)
            engine.process(input.copyOfRange(at * channels, (at + n) * channels), n, settings)
            take()
            at += n
        }
        engine.finish(settings)
        take()
        return out.toFloatArray()
    }

    private fun assertSame(expected: FloatArray, actual: FloatArray, from: Int = 0, tolerance: Float = 1e-4f) {
        assertEquals(expected.size, actual.size)
        for (i in from until expected.size) if (abs(expected[i] - actual[i]) > tolerance) throw AssertionError("$i: ${expected[i]} / ${actual[i]}")
    }

    /** Gecikmesini taklit eden ağ: her kareyi dört kare sonra [gain] ile verir. */
    private class Echo(val gain: Float, val ready: () -> Boolean = { true }) : VoiceModel {
        val past = ArrayDeque<FloatArray>()
        override fun run(spectrum: FloatArray): Boolean {
            if (!ready()) return false
            past.addLast(spectrum.copyOf())
            val old = if (past.size > SoundEngine.LOOK) past.removeFirst() else FloatArray(spectrum.size)
            for (i in spectrum.indices) spectrum[i] = old[i] * gain
            return true
        }
    }

    @Test
    fun `fourier donusumu tanimla ayni sonucu verir ve geri doner`() {
        val n = 960
        val source = FloatArray(n) { sin(it * 0.37).toFloat() + if (it % 7 == 0) 0.5f else 0f }
        val re = source.copyOf()
        val im = FloatArray(n)
        val fft = Fft(n)
        fft.forward(re, im)
        for (k in intArrayOf(0, 1, 7, 56, 480, 959)) {
            var r = 0.0
            var i = 0.0
            for (t in 0 until n) {
                r += source[t] * cos(2 * PI * k * t / n)
                i -= source[t] * sin(2 * PI * k * t / n)
            }
            assertEquals(r, re[k].toDouble(), 0.01)
            assertEquals(i, im[k].toDouble(), 0.01)
        }
        fft.inverse(re, im)
        assertSame(source, re)
    }

    @Test
    fun `kapaliyken ses degismez, kaymaz ve uzamaz`() {
        for (block in intArrayOf(1, 333, 4096)) {
            val input = stereo(if (block == 1) 5_000 else 20_011)
            assertSame(input, run(input, 2, SoundSettings(), block = block))
        }
        val tiny = stereo(10)
        assertSame(tiny, run(tiny, 2, SoundSettings()))
    }

    @Test
    fun `her seyi birakan ag stereoyu ve zamani korur`() {
        val input = stereo(30_000)
        assertSame(input, run(input, 2, SoundSettings(voice = VoiceMode.ONLY), Echo(1f)), tolerance = 2e-3f)
        val mono = FloatArray(30_000) { sin(it * 0.05).toFloat() * 0.5f }
        assertSame(mono, run(mono, 1, SoundSettings(voice = VoiceMode.ONLY), Echo(1f)), tolerance = 2e-3f)
    }

    @Test
    fun `konusma bulunmazsa muzik kisilir ya da susar`() {
        val input = stereo(30_000)
        fun level(x: FloatArray) = sqrt(x.drop(x.size / 2).map { it * it }.average())
        val before = level(input)
        assertTrue(level(run(input, 2, SoundSettings(voice = VoiceMode.ONLY), Echo(0f))) < before * 0.001)
        assertEquals(before * 0.2, level(run(input, 2, SoundSettings(voice = VoiceMode.SOFTEN), Echo(0f))), before * 0.01)
    }

    @Test
    fun `agin duymadigi tizler konusmanin payi kadar acilir`() {
        val input = FloatArray(30_000) { (0.2 * sin(2 * PI * 6_000 * it / rate) + 0.2 * sin(2 * PI * 12_000 * it / rate)).toFloat() }
        assertSame(input, run(input, 1, SoundSettings(voice = VoiceMode.ONLY), Echo(1f)), tolerance = 2e-3f)
        val half = run(input, 1, SoundSettings(voice = VoiceMode.ONLY), Echo(0.5f))
        for (i in 10_000 until 20_000) assertEquals(input[i] / 2, half[i], 2e-3f)
    }

    @Test
    fun `ag hazir degilken ses oldugu gibi gecer`() {
        val input = stereo(10_000)
        assertSame(input, run(input, 2, SoundSettings(voice = VoiceMode.ONLY), Echo(0f) { false }))
    }

    @Test
    fun `yukseltme tasmaz, gece modu kisik sesi acar gurultuyu kisar`() {
        val loud = run(stereo(20_000), 2, SoundSettings(boost = 3f))
        assertTrue(loud.all { abs(it) <= 1f })
        assertTrue(loud.maxOf { abs(it) } > 0.9f)
        fun level(gain: Float) = run(stereo(48_000).map { it * gain }.toFloatArray(), 2, SoundSettings(night = true)).drop(48_000).maxOf { abs(it) }
        assertTrue(level(0.02f) > 0.02f * 0.4f * 2)
        assertTrue(level(1f) / level(0.02f) < 25)
    }

    @Test
    fun `bas ayari basi yukseltir, tizi degistirmez`() {
        fun gain(hz: Double, preset: Equalizer): Double {
            val tone = FloatArray(48_000) { (0.1 * sin(2 * PI * hz * it / rate)).toFloat() }
            return run(tone, 1, SoundSettings(equalizer = preset)).drop(24_000).maxOf { abs(it) } / 0.1
        }
        assertEquals(2.2, gain(40.0, Equalizer.BASS), 0.2)
        assertEquals(1.0, gain(5_000.0, Equalizer.BASS), 0.05)
        assertTrue(gain(2_800.0, Equalizer.SPEECH) > 1.5)
        assertTrue(gain(60.0, Equalizer.SPEECH) < 0.55)
        assertEquals(2.0, gain(15_000.0, Equalizer.TREBLE), 0.15)
    }
}
