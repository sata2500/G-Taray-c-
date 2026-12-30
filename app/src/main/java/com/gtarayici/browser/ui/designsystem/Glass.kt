package com.gtarayici.browser.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * "Cam" yüzey renkleri: yarı saydam dolgu, ince açık kenar ve yumuşak gölge.
 *
 * Web sayfası (GeckoView) ayrı bir yüzeyde çizildiği için arkasındaki sayfa gerçekten bulanıklaştırılamaz.
 * Bu yüzden sayfanın üstündeki cam ([GlassLevel.OverPage]) doludur (arkadaki yazılar okunmasın), üstünde metin
 * bulunan menü ve küçük hap ([GlassLevel.Dense]) tamamen doludur, kendi duvar kâğıdımızın üstündeki cam
 * ([GlassLevel.OverBackdrop]) saydamdır; duvar kâğıdı zaten yumuşak ve bulanık göründüğünden buzlu cam etkisi verir.
 */
@Immutable
data class GlassColors(val fill: Color, val edge: Color, val shadow: Color, val tint: Color)

enum class GlassLevel { OverPage, OverBackdrop, Dense }

@Composable
fun glassColors(level: GlassLevel = GlassLevel.OverPage): GlassColors {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val alpha = when (level) {
        GlassLevel.OverPage -> 1f
        GlassLevel.OverBackdrop -> if (dark) 0.07f else 0.72f
        GlassLevel.Dense -> 1f
    }
    // Kart zeminden daha açık durur ve çerçevesizdir: onu ayıran çizgi değil tondur.
    val base = when {
        level != GlassLevel.OverBackdrop -> scheme.surfaceContainerHigh
        dark -> scheme.onSurface
        else -> scheme.surfaceContainerLowest
    }
    return GlassColors(
        fill = base.copy(alpha = alpha),
        edge = when {
            level == GlassLevel.OverBackdrop -> Color.Transparent
            dark -> Color.White.copy(alpha = 0.08f)
            else -> Color.White.copy(alpha = 0.65f)
        },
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
 * Araç çubuğunun üstünde beliren yardımcı çubuk (sayfada bul, çeviri, sesli okuma, hesap seçme): araç çubuğuyla aynı
 * cam yüzey, köşe ve kenar boşluğu.
 */
@Composable
fun FloatingBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Column(
            modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 6.dp)
                .glass(AppShape.xl, glassColors(GlassLevel.Dense), elevation = 6.dp)
                // Çubuğun boş yerine dokunmak alttaki sayfaya geçmesin.
                .pointerInput(Unit) { detectTapGestures { } },
            content = content,
        )
    }
}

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
    Box(modifier) {
        // Dört tam ekran boyama her karede yinelenmesin: ekran kartı bir kez çizip saklar, yalnızca renkler değişince yeniler.
        Canvas(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(scheme.surface)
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

/**
 * Kart dolgusu: duvar kâğıdının üstündeyse yarı saydam cam, düz zeminde (alt sayfa, kasa) ton yüzey.
 * Elle `surfaceContainer` yazan kartlar bunu kullanır ki tüm sayfalar aynı cam dilinde görünsün.
 */
@Composable
fun cardFill(): Color =
    if (LocalBackdropBehind.current) glassColors(GlassLevel.OverBackdrop).fill else MaterialTheme.colorScheme.surfaceContainer

/** [cardFill] ile kullanılan kenar; renk [glassColors] kenarıdır, duvar kâğıdı üstünde görünmez. */
@Composable
fun cardBorder(): androidx.compose.foundation.BorderStroke? =
    if (LocalBackdropBehind.current) androidx.compose.foundation.BorderStroke(1.dp, glassColors(GlassLevel.OverBackdrop).edge) else null
