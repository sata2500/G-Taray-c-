package com.gtarayici.browser.player.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Uzunluğu 2, 3 ve 5'in katlarından oluşan karmaşık Fourier dönüşümü (Stockham; yerinde, ek bellek ayırmaz). */
internal class Fft(val size: Int) {
    private val factors = buildList {
        var rest = this@Fft.size
        for (f in intArrayOf(4, 2, 3, 5)) while (rest % f == 0) {
            add(f)
            rest /= f
        }
        require(rest == 1) { "Desteklenmeyen uzunluk: ${this@Fft.size}" }
    }.toIntArray()
    private val cosine = FloatArray(size) { cos(2 * PI * it / size).toFloat() }
    private val sine = FloatArray(size) { sin(2 * PI * it / size).toFloat() }
    private val tempRe = FloatArray(size)
    private val tempIm = FloatArray(size)

    fun forward(re: FloatArray, im: FloatArray) = transform(re, im, -1f)

    /** Ters dönüşüm; [size]'a bölünmüş olarak. */
    fun inverse(re: FloatArray, im: FloatArray) {
        transform(re, im, 1f)
        val scale = 1f / size
        for (i in 0 until size) {
            re[i] *= scale
            im[i] *= scale
        }
    }

    private fun transform(re: FloatArray, im: FloatArray, sign: Float) {
        var srcRe = re
        var srcIm = im
        var dstRe = tempRe
        var dstIm = tempIm
        var length = size // kalan alt dönüşümün boyu
        var stride = 1
        for (radix in factors) {
            val part = length / radix
            for (p in 0 until part) {
                for (k in 0 until radix) {
                    // Çıkış k: girişlerin radix'lik dönüşümü, ardından w^(p·k).
                    val twiddle = (p * k * stride) % size
                    val tc = cosine[twiddle]
                    val ts = sign * sine[twiddle]
                    for (q in 0 until stride) {
                        var sumRe = 0f
                        var sumIm = 0f
                        for (j in 0 until radix) {
                            val at = q + stride * (p + part * j)
                            val w = (j * k % radix) * (size / radix)
                            val c = cosine[w]
                            val s = sign * sine[w]
                            sumRe += srcRe[at] * c - srcIm[at] * s
                            sumIm += srcRe[at] * s + srcIm[at] * c
                        }
                        val to = q + stride * (radix * p + k)
                        dstRe[to] = sumRe * tc - sumIm * ts
                        dstIm[to] = sumRe * ts + sumIm * tc
                    }
                }
            }
            val r = srcRe
            val i = srcIm
            srcRe = dstRe
            srcIm = dstIm
            dstRe = r
            dstIm = i
            length = part
            stride *= radix
        }
        if (srcRe !== re) {
            srcRe.copyInto(re)
            srcIm.copyInto(im)
        }
    }
}
