package com.gtarayici.browser.player.sound

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** Konuşma ayırma ağı: bir karelik tayfı alır, dört kare önceki karenin yalnız konuşma içeren tayfını verir. */
internal interface VoiceModel {
    /** [spectrum]: 0–8 kHz, 161 çift (gerçek, sanal), ölçekli; yerine sonuç yazılır. Hazır değilse ya da yetişemezse false. */
    fun run(spectrum: FloatArray): Boolean
}

/**
 * Oynatıcının ses işleyicisi. Ses 960 örneklik, yarısı örtüşen karelere ayrılır; konuşma ağı kanalların ortalamasını
 * dinler ve bulduğu maske her kanala ayrı uygulanır, böylece stereo korunur. Ağ 8 kHz'e kadar duyar (tayf aralığı aynı
 * olduğu için ses dönüştürülmez); üstü, 5–8 kHz'de konuşmanın payı kadar açılır. İşlemin gecikmesi kadar baştaki boş ses
 * atılır: çıkış girişle örneği örneğine aynı yerdedir, görüntüyle kayma olmaz. İşlem kapalıyken kareler değiştirilmeden
 * toplanır (sonuç girişin aynısıdır); bu yüzden açıp kapatmak oynatmayı kesmez, geçiş yumuşak olur.
 */
internal class SoundEngine(private val channels: Int, private val rate: Int, private val model: VoiceModel?) {
    private val fft = Fft(FRAME)
    private val window = FloatArray(FRAME) {
        val s = sin(PI * (it + 0.5) / FRAME)
        sin(PI / 2 * s * s).toFloat()
    }

    /** Son kareler (pencerelenmiş), en eskiden okunmak üzere halka biçiminde. */
    private val ring = Array(LOOK + 1) { Array(channels) { FloatArray(FRAME) } }
    private val input = Array(channels) { FloatArray(FRAME) }
    private val overlap = Array(channels) { FloatArray(FRAME) }
    private val re = FloatArray(FRAME)
    private val im = FloatArray(FRAME)
    private val specRe = Array(channels) { FloatArray(BINS) }
    private val specIm = Array(channels) { FloatArray(BINS) }
    private val spectrum = FloatArray(MODEL_BINS * 2)
    private val maskRe = FloatArray(BINS)
    private val maskIm = FloatArray(BINS)
    private val shaper = Shaper(channels, rate)

    private var filled = 0
    private var frame = 0L
    private var heard = 0
    private var received = 0L
    private var delivered = 0L
    private var skip = 0L

    /** Verilmeye hazır örnekler (kanallar iç içe). */
    var output = FloatArray(HOP * channels * 4)
        private set
    var available = 0
        private set

    init { reset() }

    fun reset() {
        ring.forEach { frame -> frame.forEach { it.fill(0f) } }
        input.forEach { it.fill(0f) }
        overlap.forEach { it.fill(0f) }
        filled = HOP // İlk kare yarım kare sessizlikle başlar.
        frame = 0
        heard = 0
        received = 0
        delivered = 0
        skip = (HOP * (LOOK + 1)).toLong()
        available = 0
        shaper.reset()
    }

    fun consumed() { available = 0 }

    /** [samples]: iç içe kanallar; sonuç [output]'a eklenir. */
    fun process(samples: FloatArray, frames: Int, settings: SoundSettings) {
        received += frames
        push(samples, frames, settings)
    }

    /** Akış bitti: içeride bekleyen ses de verilir; giren ve çıkan örnek sayısı eşittir. */
    fun finish(settings: SoundSettings) {
        val silence = FloatArray(HOP * channels)
        while (delivered < received) push(silence, HOP, settings)
    }

    private fun push(samples: FloatArray, frames: Int, settings: SoundSettings) {
        var at = 0
        while (at < frames) {
            val count = minOf(FRAME - filled, frames - at)
            for (c in 0 until channels) {
                val target = input[c]
                for (i in 0 until count) target[filled + i] = samples[(at + i) * channels + c]
            }
            filled += count
            at += count
            if (filled == FRAME) {
                hop(settings)
                input.forEach { it.copyInto(it, 0, HOP, FRAME) }
                filled = HOP
            }
        }
    }

    private fun hop(settings: SoundSettings) {
        val newest = ring[(frame % ring.size).toInt()]
        for (c in 0 until channels) for (i in 0 until FRAME) newest[c][i] = input[c][i] * window[i]
        frame++
        val oldest = ring[(frame % ring.size).toInt()]
        val masked = settings.voice != VoiceMode.OFF && listen(newest)
        heard = if (masked) heard + 1 else 0
        // Ağ dört kare geriden konuşur: ilk sonuçları henüz dinlemediği kareler içindir.
        if (masked && heard > LOOK) mask(oldest, settings.voice.rest) else for (c in 0 until channels) add(c, oldest[c])
        emit(settings)
    }

    /** Kanalların ortalamasını ağa verir; sonuç [spectrum]'dadır. */
    private fun listen(frame: Array<FloatArray>): Boolean {
        if (model == null) return false
        for (i in 0 until FRAME) {
            var sum = 0f
            for (c in 0 until channels) sum += frame[c][i]
            re[i] = sum / channels
            im[i] = 0f
        }
        fft.forward(re, im)
        for (k in 0 until MODEL_BINS) {
            spectrum[2 * k] = re[k] / FRAME
            spectrum[2 * k + 1] = im[k] / FRAME
        }
        return model.run(spectrum)
    }

    private fun mask(frame: Array<FloatArray>, rest: Float) {
        // İki kanal tek dönüşümle: biri gerçek, öteki sanal kısım.
        var c = 0
        while (c < channels) {
            val second = if (c + 1 < channels) frame[c + 1] else null
            frame[c].copyInto(re)
            if (second != null) second.copyInto(im) else im.fill(0f)
            fft.forward(re, im)
            for (k in 0 until BINS) {
                val m = (FRAME - k) % FRAME
                specRe[c][k] = (re[k] + re[m]) / 2
                specIm[c][k] = (im[k] - im[m]) / 2
                if (second != null) {
                    specRe[c + 1][k] = (im[k] + im[m]) / 2
                    specIm[c + 1][k] = (re[m] - re[k]) / 2
                }
            }
            c += 2
        }
        var heardPower = 0f
        var speechPower = 0f
        for (k in 0 until MODEL_BINS - 1) {
            var mr = 0f
            var mi = 0f
            for (ch in 0 until channels) {
                mr += specRe[ch][k]
                mi += specIm[ch][k]
            }
            mr /= channels
            mi /= channels
            val er = spectrum[2 * k] * FRAME
            val ei = spectrum[2 * k + 1] * FRAME
            val power = mr * mr + mi * mi + 1e-9f
            var gr = (er * mr + ei * mi) / power
            var gi = (ei * mr - er * mi) / power
            val size = sqrt(gr * gr + gi * gi)
            if (size > 1f) {
                gr /= size
                gi /= size
            }
            if (k >= HIGH_FROM) {
                heardPower += power
                speechPower += power * minOf(size * size, 1f)
            }
            maskRe[k] = gr + (1 - gr) * rest
            maskIm[k] = gi * (1 - rest)
        }
        val high = sqrt(speechPower / heardPower)
        maskRe.fill(high + (1 - high) * rest, MODEL_BINS - 1)
        maskIm.fill(0f, MODEL_BINS - 1)
        c = 0
        while (c < channels) {
            val pair = c + 1 < channels
            for (k in 0 until BINS) {
                val ar = specRe[c][k] * maskRe[k] - specIm[c][k] * maskIm[k]
                val ai = specRe[c][k] * maskIm[k] + specIm[c][k] * maskRe[k]
                val br = if (pair) specRe[c + 1][k] * maskRe[k] - specIm[c + 1][k] * maskIm[k] else 0f
                val bi = if (pair) specRe[c + 1][k] * maskIm[k] + specIm[c + 1][k] * maskRe[k] else 0f
                // İlk ve orta bileşen gerçek sinyalde sanal kısım taşımaz.
                val edge = k == 0 || k == FRAME / 2
                val aIm = if (edge) 0f else ai
                val bIm = if (edge) 0f else bi
                re[k] = ar - bIm
                im[k] = aIm + br
                if (!edge) {
                    re[FRAME - k] = ar + bIm
                    im[FRAME - k] = br - aIm
                }
            }
            fft.inverse(re, im)
            add(c, re)
            if (pair) add(c + 1, im)
            c += 2
        }
    }

    private fun add(channel: Int, frame: FloatArray) {
        val sum = overlap[channel]
        for (i in 0 until FRAME) sum[i] += frame[i] * window[i]
    }

    private fun emit(settings: SoundSettings) {
        if ((available + HOP) * channels > output.size) output = output.copyOf(output.size * 2)
        // Baştaki gecikme ve akışın sonundaki dolgu verilmez.
        val drop = minOf(skip, HOP.toLong()).toInt()
        skip -= drop
        val count = minOf((HOP - drop).toLong(), received - delivered).toInt()
        for (c in 0 until channels) {
            val sum = overlap[c]
            for (i in 0 until count) output[(available + i) * channels + c] = sum[drop + i]
            sum.copyInto(sum, 0, HOP, FRAME)
            sum.fill(0f, HOP, FRAME)
        }
        if (count > 0) shaper.process(output, available, count, settings)
        available += count
        delivered += count
    }

    companion object {
        const val FRAME = 960
        const val HOP = 480
        const val BINS = FRAME / 2 + 1

        /** Ağın duyduğu 0–8 kHz (50 Hz aralıklarla). */
        const val MODEL_BINS = 161
        private const val HIGH_FROM = 100

        /** Ağın kare cinsinden gecikmesi. */
        const val LOOK = 4

        /** Tayf aralığı 48 kHz'de ağın eğitildiği gibidir; 44,1 kHz ses de dönüştürülmeden (ölçülen nitelik aynı) verilebilir. */
        fun voiceSupported(rate: Int) = rate in 40_000..50_000
    }
}
