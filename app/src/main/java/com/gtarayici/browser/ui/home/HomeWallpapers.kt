package com.gtarayici.browser.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import androidx.core.graphics.scale
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.settings.HomeWallpaper
import java.io.File
import kotlin.math.max
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Resmin üstündeki yazıların okunması için gerekenler: yazılar açık mı koyu mu olsun ([dark] koyu tema demektir) ve
 * resmin üstüne ne kadar zemin rengi serilsin ([veil], 0–1).
 */
data class WallpaperTone(val dark: Boolean, val veil: Float, val average: Int) {
    companion object {
        /** WCAG'ın küçük yazılar için istediği en az karşıtlık. */
        const val CONTRAST = 4.5
        private const val MIN_VEIL = 0.1f
        private const val MAX_VEIL = 0.85f

        // İkincil yazı ve zemin tonları (0–1 sRGB gri): koyu temada açık yazı koyu zemin, açık temada tersi.
        private const val DARK_TEXT = 0.77
        private const val DARK_SURFACE = 0.08
        private const val LIGHT_TEXT = 0.31
        private const val LIGHT_SURFACE = 0.98

        private fun linear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

        private fun contrast(a: Double, b: Double): Double {
            val (x, y) = linear(a) to linear(b)
            return (max(x, y) + 0.05) / (minOf(x, y) + 0.05)
        }

        /** Yazının, resmin en zor yerinde ([worst]) okunması için gereken en ince örtü. */
        internal fun veil(worst: Double, text: Double, surface: Double): Float {
            var veil = MIN_VEIL
            while (veil < MAX_VEIL && contrast(text, worst * (1 - veil) + surface * veil) < CONTRAST) veil += 0.05f
            return minOf(veil, MAX_VEIL)
        }

        /** [pixels]: küçültülmüş resmin ARGB noktaları. En az örtü isteyen yazı rengi seçilir; en uç %5'lik kesim sayılmaz. */
        fun of(pixels: IntArray): WallpaperTone {
            val grays = pixels.map { (0.2126 * (it shr 16 and 255) + 0.7152 * (it shr 8 and 255) + 0.0722 * (it and 255)) / 255 }.sorted()
            val onDark = veil(grays[(grays.size - 1) * 95 / 100], DARK_TEXT, DARK_SURFACE)
            val onLight = veil(grays[(grays.size - 1) * 5 / 100], LIGHT_TEXT, LIGHT_SURFACE)
            fun mean(shift: Int) = pixels.sumOf { (it shr shift and 255).toLong() } / pixels.size
            val average = (255 shl 24) or (mean(16).toInt() shl 16) or (mean(8).toInt() shl 8) or mean(0).toInt()
            return if (onDark <= onLight) WallpaperTone(true, onDark, average) else WallpaperTone(false, onLight, average)
        }
    }
}

/** Ana sayfa duvar kâğıdı: hazır manzaralar telefonda çizilir, kullanıcının fotoğrafı küçültülüp uygulamanın içine kopyalanır. */
class HomeWallpapers(private val context: Context, private val settings: AppSettings, private val scope: CoroutineScope) {
    /** [image] çizilene dek null; o ana kadar [tone] bilinir (son seferden saklanır), ana sayfanın rengi zıplamaz. */
    class Shown(val tone: WallpaperTone, val image: Bitmap?)

    private val prefs = context.getSharedPreferences("home_wallpaper", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "home_wallpaper.webp")
    private val photoVersion = MutableStateFlow(0)
    private val _shown = MutableStateFlow(savedTone()?.takeIf { settings.homeWallpaper.value != HomeWallpaper.NONE }?.let { Shown(it, null) })
    val shown: StateFlow<Shown?> = _shown.asStateFlow()

    val hasPhoto get() = file.exists()

    init {
        scope.launch {
            combine(settings.homeWallpaper, photoVersion) { which, _ -> which }.collectLatest { which ->
                _shown.value = if (which == HomeWallpaper.NONE) null else withContext(Dispatchers.Default) { load(which) }
            }
        }
    }

    private fun load(which: HomeWallpaper): Shown? = runCatching {
        val metrics = context.resources.displayMetrics
        val image = if (which == HomeWallpaper.PHOTO) {
            decode(ImageDecoder.createSource(file), max(metrics.widthPixels, metrics.heightPixels))
        } else {
            Scenes.draw(which, minOf(metrics.widthPixels, metrics.heightPixels), max(metrics.widthPixels, metrics.heightPixels))
        }
        val tone = tone(image)
        prefs.edit { putBoolean("dark", tone.dark).putFloat("veil", tone.veil).putInt("average", tone.average) }
        Shown(tone, image)
    }.onFailure { Diagnostics.error("duvar kâğıdı", it) }.getOrNull()

    private fun savedTone() =
        if (prefs.contains("veil")) WallpaperTone(prefs.getBoolean("dark", true), prefs.getFloat("veil", 0.5f), prefs.getInt("average", 0)) else null

    /** Seçilen fotoğrafı kullanır; okunamazsa eskisi kalır. */
    suspend fun usePhoto(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val image = decode(ImageDecoder.createSource(context.contentResolver, uri), MAX_PHOTO)
            val temp = File(context.cacheDir, "home_wallpaper.tmp")
            temp.outputStream().use {
                @Suppress("DEPRECATION")
                image.compress(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 88, it)
            }
            temp.copyTo(file, overwrite = true)
            temp.delete()
            photoVersion.value++
            settings.setHomeWallpaper(HomeWallpaper.PHOTO)
        }.onFailure { Diagnostics.error("duvar kâğıdı", it) }.isSuccess
    }

    private fun decode(source: ImageDecoder.Source, longest: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // noktaları okunacak
        val long = max(info.size.width, info.size.height)
        if (long > longest) decoder.setTargetSize((info.size.width.toLong() * longest / long).toInt().coerceAtLeast(1), (info.size.height.toLong() * longest / long).toInt().coerceAtLeast(1))
    }

    companion object {
        private const val MAX_PHOTO = 2560

        fun tone(image: Bitmap): WallpaperTone {
            val small = image.scale(24, 48)
            val pixels = IntArray(24 * 48)
            small.getPixels(pixels, 0, 24, 0, 0, 24, 48)
            return WallpaperTone.of(pixels)
        }
    }
}
