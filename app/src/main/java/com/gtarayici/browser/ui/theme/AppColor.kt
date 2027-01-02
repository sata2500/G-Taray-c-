package com.gtarayici.browser.ui.theme

import android.annotation.SuppressLint
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeTonalSpot

/**
 * Kullanıcının seçtiği arayüz rengi. Tek renkten bütün palet türetilir; yazı ve zemin tonları Material'in okunabilirlik
 * kurallarıyla hesaplandığı için hangi renk seçilirse seçilsin yazılar okunur kalır.
 */
object AppColor {
    /** Telefonun renkleri (Android 12+ duvar kâğıdından, eskilerde uygulamanın kendi paleti). */
    const val PHONE = 0

    /** Hazır renkler. Sonuncusu (gri) renksiz palet verir. */
    val PRESETS = listOf(
        0xFF00696D, 0xFF1B6EF3, 0xFF4F56C8, 0xFF7B4DC4, 0xFFB0368F, 0xFFC2185B, 0xFFC62828, 0xFFD3541C, 0xFFB27800, 0xFF5E7D1B, 0xFF1E8045, 0xFF777777,
    ).map { it.toInt() }

    /** Seçili renk; değişince açık olan bütün ekranlar yeniden boyanır. */
    var seed by mutableIntStateOf(PHONE)

    private var cached: Triple<Int, Boolean, ColorScheme>? = null

    /** Renk çemberindeki yer (0–360) için canlı bir tohum renk. */
    @SuppressLint("RestrictedApi")
    fun fromHue(hue: Float): Int = Hct.from(hue.toDouble(), 60.0, 50.0).toInt()

    @SuppressLint("RestrictedApi")
    fun hueOf(color: Int): Float = Hct.fromInt(color).hue.toFloat()

    @SuppressLint("RestrictedApi")
    fun scheme(seed: Int, dark: Boolean): ColorScheme {
        cached?.let { (color, mode, scheme) -> if (color == seed && mode == dark) return scheme }
        val source = Hct.fromInt(seed)
        val tones: DynamicScheme = if (source.chroma < 5) SchemeMonochrome(source, dark, 0.0) else SchemeTonalSpot(source, dark, 0.0)
        return tones.toCompose(dark).also { cached = Triple(seed, dark, it) }
    }

    @SuppressLint("RestrictedApi")
    private fun DynamicScheme.toCompose(dark: Boolean): ColorScheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Color(primary), onPrimary = Color(onPrimary), primaryContainer = Color(primaryContainer), onPrimaryContainer = Color(onPrimaryContainer),
        inversePrimary = Color(inversePrimary),
        secondary = Color(secondary), onSecondary = Color(onSecondary), secondaryContainer = Color(secondaryContainer), onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary), onTertiary = Color(onTertiary), tertiaryContainer = Color(tertiaryContainer), onTertiaryContainer = Color(onTertiaryContainer),
        background = Color(background), onBackground = Color(onBackground), surface = Color(surface), onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant), onSurfaceVariant = Color(onSurfaceVariant), surfaceTint = Color(surfaceTint),
        inverseSurface = Color(inverseSurface), inverseOnSurface = Color(inverseOnSurface),
        error = Color(error), onError = Color(onError), errorContainer = Color(errorContainer), onErrorContainer = Color(onErrorContainer),
        outline = Color(outline), outlineVariant = Color(outlineVariant), scrim = Color(scrim),
        surfaceBright = Color(surfaceBright), surfaceDim = Color(surfaceDim),
        surfaceContainerLowest = Color(surfaceContainerLowest), surfaceContainerLow = Color(surfaceContainerLow), surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh), surfaceContainerHighest = Color(surfaceContainerHighest),
    )
}
