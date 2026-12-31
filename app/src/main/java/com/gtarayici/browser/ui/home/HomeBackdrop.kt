package com.gtarayici.browser.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.material3.MaterialTheme
import com.gtarayici.browser.components
import com.gtarayici.browser.settings.PrivateLook
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.designsystem.GlassBackdrop
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import kotlin.math.max
import kotlin.math.roundToInt

/** Ana sayfanın o anki duvar kâğıdı; gizli sekmede ve kapalıyken null. */
@Composable
fun homeWallpaper(private: Boolean): HomeWallpapers.Shown? {
    val shown by LocalContext.current.components.homeWallpapers.shown.collectAsState()
    return shown.takeIf { !private }
}

/**
 * Ana sayfanın teması ve zemini. Duvar kâğıdı seçiliyse yazılar resme göre açık ya da koyu olur; yoksa her şey
 * uygulamanın temasındadır.
 */
@Composable
fun HomeSurface(private: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val shown = homeWallpaper(private)
    if (shown == null) return GlassBackdrop(modifier, content)
    GTarayiciTheme(if (shown.tone.dark) ThemeMode.DARK else ThemeMode.LIGHT, look = PrivateLook.NONE) {
        Box(modifier) {
            Wallpaper(shown, Modifier.matchParentSize())
            content()
        }
    }
}

/** Resim bütün pencereye göre yerleşir: durum çubuğunun arkasındaki parça ile sayfadaki parça birbirini tamamlar. */
@Composable
private fun Wallpaper(shown: HomeWallpapers.Shown, modifier: Modifier) {
    val root = LocalView.current.rootView
    var origin by remember { mutableStateOf(Offset.Zero) }
    val image = remember(shown) { shown.image?.asImageBitmap() }
    val alpha by animateFloatAsState(if (image == null) 0f else 1f, tween(220), label = "duvar kâğıdı")
    val veil = MaterialTheme.colorScheme.surface.copy(alpha = shown.tone.veil)
    Canvas(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        drawRect(Color(shown.tone.average))
        if (image != null) {
            val w = max(root.width.toFloat(), size.width)
            val h = max(root.height.toFloat(), size.height)
            val scale = max(w / image.width, h / image.height)
            val width = (image.width * scale).roundToInt()
            val height = (image.height * scale).roundToInt()
            clipRect {
                drawImage(
                    image,
                    dstOffset = IntOffset(((w - width) / 2 - origin.x).roundToInt(), ((h - height) / 2 - origin.y).roundToInt()),
                    dstSize = IntSize(width, height),
                    alpha = alpha,
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
        drawRect(veil)
    }
}
