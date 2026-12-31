package com.gtarayici.browser.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import com.gtarayici.browser.settings.HomeWallpaper
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Hazır duvar kâğıtları: gökyüzü geçişi ve kat kat tepeler. Dosya taşınmaz, her ekran boyunda keskin çizilir. */
object Scenes {
    private class Scene(
        val sky: IntArray,
        /** Arkadan öne tepeler (ya da dalgalar). */
        val layers: IntArray,
        val light: Int,
        val lightX: Float,
        val lightY: Float,
        val stars: Boolean = false,
        val waves: Boolean = false,
        val trees: Boolean = false,
        val dim: Boolean = false,
    )

    private fun c(vararg hex: Long) = IntArray(hex.size) { (0xFF000000 or hex[it]).toInt() }

    private val scenes = mapOf(
        HomeWallpaper.DAWN to Scene(c(0x3B2A63, 0x8E4A84, 0xE07A6E, 0xF6B57E), c(0x9C4F78, 0x6E3A6B, 0x47295A, 0x2A1B42), 0xFFFFE2B0.toInt(), 0.70f, 0.645f, dim = true),
        HomeWallpaper.SEA to Scene(c(0x8CCBEA, 0xBFE4F2, 0xEAF6F5), c(0x8CCFD8, 0x5FB4C6, 0x3B95B0, 0x237796), 0xFFFFFFFF.toInt(), 0.28f, 0.60f, waves = true),
        HomeWallpaper.FOREST to Scene(c(0xC9DDCB, 0xA9CBB4, 0x86B39C), c(0x74A58E, 0x4C8571, 0x2C6354, 0x17423A), 0xFFF7F5DC.toInt(), 0.66f, 0.62f, trees = true),
        HomeWallpaper.NIGHT to Scene(c(0x070B1E, 0x101A3C, 0x22315E, 0x3B4A7A), c(0x22305A, 0x182346, 0x0F1833, 0x080E20), 0xFFC9CCE0.toInt(), 0.74f, 0.635f, stars = true, dim = true),
    )

    fun draw(which: HomeWallpaper, width: Int, height: Int): Bitmap {
        val scene = scenes.getValue(which)
        val image = createBitmap(width, height)
        val canvas = Canvas(image)
        val w = width.toFloat()
        val h = height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.8f, scene.sky, null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)

        val random = Random(which.ordinal + 7)
        if (scene.stars) {
            paint.shader = null
            repeat(140) {
                paint.color = Color.argb(random.nextInt(60, 210), 255, 255, 255)
                canvas.drawCircle(random.nextFloat() * w, random.nextFloat() * h * 0.6f, w * (0.0008f + random.nextFloat() * 0.0016f), paint)
            }
        }
        // Güneş ya da ay; ufka yakın durur ki ana sayfanın üst yarısındaki yazı ve simgelerin arkasına düşmesin. Ve çevresindeki ışıma.
        val x = scene.lightX * w
        val y = scene.lightY * h
        val glow = w * 0.6f
        paint.shader = RadialGradient(x, y, glow, scene.light and 0x00FFFFFF or (0x80 shl 24), scene.light and 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, glow, paint)
        paint.shader = null
        // Açık yazı kullanılan koyu manzaralarda disk soluk çizilir: üstüne denk gelen yazı okunmaz olmasın.
        paint.color = if (scene.dim) scene.light and 0x00FFFFFF or (0x68 shl 24) else scene.light
        canvas.drawCircle(x, y, w * if (scene.stars) 0.045f else 0.075f, paint)

        scene.layers.forEachIndexed { i, color ->
            val base = h * (0.69f + 0.085f * i)
            val swell = h * (if (scene.waves) 0.010f else 0.040f) * (1f - i * 0.12f)
            val phase = random.nextFloat() * 2 * PI
            val turns = if (scene.waves) 3.2 + i else 1.1 + i * 0.35
            fun top(at: Float): Float {
                val a = at / w * turns * 2 * PI + phase
                return base + swell * (sin(a) + 0.45 * sin(a * 2.3 + i) + 0.2 * sin(a * 5.1)).toFloat()
            }
            val path = Path().apply {
                moveTo(0f, h)
                var px = 0f
                while (px <= w) {
                    lineTo(px, top(px))
                    px += w / 240
                }
                lineTo(w, top(w))
                lineTo(w, h)
                close()
            }
            // Her kat aşağı doğru sise karışır; öndeki kat böylece ayrılır.
            paint.shader = LinearGradient(0f, base - swell, 0f, base + h * 0.16f, color, blend(color, scene.sky.last(), if (i == scene.layers.lastIndex) 0f else 0.22f), Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)
            if (scene.trees && i > 0) {
                val size = h * 0.018f * (i + 1)
                var tx = -size * random.nextFloat()
                while (tx < w + size) {
                    tree(canvas, paint, tx, top(tx.coerceIn(0f, w)) + size * 0.25f, size * (0.7f + random.nextFloat() * 0.6f))
                    tx += size * (0.45f + random.nextFloat() * 0.5f)
                }
            }
            paint.shader = null
        }
        return image
    }

    /** Üç katlı çam. */
    private fun tree(canvas: Canvas, paint: Paint, x: Float, ground: Float, height: Float) {
        val path = Path()
        for (k in 0..2) {
            val top = ground - height * (1f - 0.26f * k)
            val bottom = top + height * 0.48f
            val half = height * (0.15f + 0.07f * k)
            path.moveTo(x, top)
            path.lineTo(x + half, bottom)
            path.lineTo(x - half, bottom)
            path.close()
        }
        canvas.drawPath(path, paint)
    }

    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )
}
