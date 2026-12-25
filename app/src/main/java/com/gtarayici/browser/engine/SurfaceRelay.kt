package com.gtarayici.browser.engine

import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.media.NativeVideoPip
import org.mozilla.gecko.SurfaceViewWrapper
import org.mozilla.geckoview.GeckoView

/**
 * Sayfaya dönünce (oynatıcıdan, küçük pencereden) uygulamanın ~10 sn donmasını önler.
 *
 * Android pencere geçişlerinde, SurfaceView'ın kareleri `surfaceChanged` çağrısı dönene kadar bekletilir. Gecko ise aynı
 * çağrının içinde ana iş parçacığını çizim sürecine bağlar; o sırada bir kare gönderiliyorsa üçü birbirini bekler ve
 * kilit ancak Gecko 10 sn sonra çizim sürecini kapatınca çözülür (Mozilla 1855536). Bu yüzden yeni yüzey Gecko'ya
 * çağrının içinde değil, hemen ardından verilir. Yüzeyin yok oluşu ise bekletilmez: çağrı dönünce yüzey kullanılamaz.
 */
internal class SurfaceRelay(private val target: SurfaceViewWrapper.Listener) : SurfaceViewWrapper.Listener {
    private val handler = Handler(Looper.getMainLooper())

    override fun onSurfaceChanged(surface: Surface, control: SurfaceControl?, width: Int, height: Int) {
        handler.removeCallbacksAndMessages(null)
        // TextureView'da bu eşzamanlama yoktur.
        if (control == null) return target.onSurfaceChanged(surface, null, width, height)
        handler.post { if (surface.isValid) target.onSurfaceChanged(surface, control, width, height) }
    }

    override fun onSurfaceDestroyed() {
        handler.removeCallbacksAndMessages(null)
        target.onSurfaceDestroyed()
    }

    companion object {
        /** [view] içindeki GeckoView'a yerleşir; Gecko'nun içi değiştiyse olağan davranış sürer. */
        fun install(view: View) {
            runCatching {
                val gecko = checkNotNull(NativeVideoPip.findGeckoView(view))
                val field = { name: String -> GeckoView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(gecko) }
                (field("mSurfaceWrapper") as SurfaceViewWrapper).setListener(SurfaceRelay(field("mDisplay") as SurfaceViewWrapper.Listener))
            }.onFailure { Diagnostics.log("yüzey aktarıcı kurulamadı: ${it.javaClass.simpleName}", "motor") }
        }
    }
}
