package com.gtarayici.browser.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * "Cam" yüzey renkleri: yarı saydam dolgu, ince açık kenar ve yumuşak gölge.
 *
 * Web sayfası (GeckoView) ayrı bir yüzeyde çizildiği için arkasındaki sayfa gerçekten bulanıklaştırılamaz.
 * Bu yüzden sayfanın üstündeki cam ([GlassLevel.OverPage]) daha dolu, kendi duvar kâğıdımızın üstündeki cam
 * ([GlassLevel.OverBackdrop]) daha saydamdır; duvar kâğıdı zaten yumuşak ve bulanık göründüğünden buzlu cam etkisi verir.
 */
@Immutable
data class GlassColors(val fill: Color, val edge: Color, val shadow: Color, val tint: Color)

enum class GlassLevel { OverPage, OverBackdrop, Dense }

@Composable
fun glassColors(level: GlassLevel = GlassLevel.OverPage): GlassColors {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val alpha = when (level) {
        GlassLevel.OverPage -> if (dark) 0.84f else 0.80f
        GlassLevel.OverBackdrop -> if (dark) 0.42f else 0.55f
        GlassLevel.Dense -> if (dark) 0.92f else 0.90f
    }
    val base = if (level == GlassLevel.OverBackdrop) scheme.surfaceContainerLowest else scheme.surfaceContainerHigh
    return GlassColors(
        fill = base.copy(alpha = alpha),
        edge = if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.65f),
        shadow = Color.Black.copy(alpha = if (dark) 0.5f else 0.22f),
        // Cam içindeki ikincil alanlar (adres kutusu, satır vurgusu) için hafif koyu/açık ton.
        tint = scheme.onSurface.copy(alpha = if (dark) 0.08f else 0.06f),
    )
}

/** Cam yüzey: gölge, şekil, yarı saydam dolgu ve ince kenar. */
fun Modifier.glass(shape: Shape, colors: GlassColors, elevation: Dp = 0.dp): Modifier =
    this
        .then(
            if (elevation > 0.dp) {
                Modifier.shadow(elevation, shape, clip = false, ambientColor = colors.shadow, spotColor = colors.shadow)
            } else {
                Modifier
            },
        )
        .clip(shape)
        .background(colors.fill)
        .border(1.dp, colors.edge, shape)

/**
 * Ana sayfa ve sekmeler ekranının yumuşak renk geçişli duvar kâğıdı. Renkler temadan gelir; Android 12 ve
 * üstünde dinamik renklerle cihazın duvar kâğıdına uyar.
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val strength = if (dark) 0.55f else 0.9f
    val first = scheme.primaryContainer.copy(alpha = strength)
    val second = scheme.tertiaryContainer.copy(alpha = strength)
    val third = scheme.secondaryContainer.copy(alpha = strength * 0.9f)
    Box(modifier.background(scheme.surface)) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.maxDimension
            drawRect(
                Brush.radialGradient(
                    listOf(first, Color.Transparent),
                    center = Offset(size.width * 0.1f, size.height * 0.08f),
                    radius = r * 0.62f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    listOf(second, Color.Transparent),
                    center = Offset(size.width * 1.0f, size.height * 0.38f),
                    radius = r * 0.55f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    listOf(third, Color.Transparent),
                    center = Offset(size.width * 0.25f, size.height * 0.95f),
                    radius = r * 0.6f,
                ),
            )
        }
        content()
    }
}
