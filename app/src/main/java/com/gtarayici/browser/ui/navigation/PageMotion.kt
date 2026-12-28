package com.gtarayici.browser.ui.navigation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntSize

/** Tam ekran sayfanın nereden geldiği; kapanış aynı yolu geri izler. */
sealed interface PageMotion {
    /** Yandan kısa kayma (menüden açılan sayfalar). */
    data object Side : PageMotion

    /** Aşağıdan yükselme (alttaki çubuktan açılan arama). */
    data object Rise : PageMotion

    /** Dokunulan düğmeden büyüme; kapanırken [exit] noktasına küçülür ya da [into] ise o noktaya yaklaşarak açılır. */
    data class Grow(val enter: TransformOrigin, val exit: TransformOrigin = enter, val into: Boolean = false) : PageMotion
}

/**
 * Sekmeler sayfasının hareketi: sağ alttaki sekme sayacından büyür, geri gelinince sayaca küçülür; bir sekme seçilince
 * o karta doğru yaklaşılır.
 */
@Stable
class TabsMotion {
    private var counter = TransformOrigin(0.82f, 0.96f)
    private var card: TransformOrigin? = null

    /** Çubuk yerindeyken sayacın ekrandaki yeri. */
    fun counterAt(center: Offset, screen: IntSize) {
        counter = origin(center, screen) ?: return
    }

    fun cardChosen(center: Offset, screen: IntSize) {
        card = origin(center, screen)
    }

    fun opened() {
        card = null
    }

    fun motion(): PageMotion = PageMotion.Grow(counter, card ?: counter, into = card != null)

    private fun origin(center: Offset, screen: IntSize): TransformOrigin? {
        if (screen.width == 0 || screen.height == 0) return null
        return TransformOrigin((center.x / screen.width).coerceIn(0f, 1f), (center.y / screen.height).coerceIn(0f, 1f))
    }
}

val LocalTabsMotion = staticCompositionLocalOf { TabsMotion() }
