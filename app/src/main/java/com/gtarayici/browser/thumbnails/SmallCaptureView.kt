package com.gtarayici.browser.thumbnails

import android.graphics.Bitmap
import com.gtarayici.browser.media.NativeVideoPip
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoDisplay
import org.mozilla.geckoview.GeckoView

/**
 * Sekme önizlemesini doğrudan küçük boyda çeker. Olağan yol ekranın tam boyunu (10 MB) çekip sonra küçültür; o büyük
 * görüntü çöp toplanana dek bellekte kalır, diske de tam boy kodlanırdı.
 */
class SmallCaptureView(private val inner: EngineView) : EngineView by inner {
    override fun captureThumbnail(onFinish: (Bitmap?) -> Unit) {
        val display = display() ?: return inner.captureThumbnail(onFinish)
        runCatching {
            display.screenshot().aspectPreservingSize(TabThumbnails.TARGET_WIDTH).capture()
                .then<Void>({ bitmap -> onFinish(bitmap); null }, { onFinish(null); null })
        }.onFailure { onFinish(null) }
    }

    /** Gecko'nun içi değiştiyse null: olağan yol kullanılır. */
    private fun display(): GeckoDisplay? = runCatching {
        val view = checkNotNull(NativeVideoPip.findGeckoView(inner.asView()))
        val holder = checkNotNull(GeckoView::class.java.getDeclaredField("mDisplay").apply { isAccessible = true }.get(view))
        holder.javaClass.getDeclaredField("mDisplay").apply { isAccessible = true }.get(holder) as? GeckoDisplay
    }.getOrNull()
}
