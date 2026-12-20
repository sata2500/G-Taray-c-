package com.gtarayici.browser.media

import androidx.core.view.isVisible
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import mozilla.components.support.base.log.logger.Logger
import com.gtarayici.browser.diagnostics.Diagnostics
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PictureInPictureController

/**
 * GeckoView'ın yerel video resim içinde resim desteği (GeckoView 160+).
 *
 * Küçük pencerede tarayıcı sayfası küçültülmez. Bunun yerine Gecko, o an oynayan videoyu ayrı bir
 * "PiP oturumuna" kopyalar ve bu oturum, [pipView] içinde tek başına gösterilir. Kaynak sayfa bu süre
 * boyunca etkin tutulur, böylece sayfa videoyu duraklatmaz.
 *
 * Ayrı bir etkinlik açmak yerine aynı pencere kullanılır: uygulama arka plana geçerken başka bir
 * etkinlik başlatmak Android'in arka plan kısıtlamalarına takılabilir.
 */
@androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
class NativeVideoPip(
    context: Context,
    private val runtime: GeckoRuntime,
    /** O an ekranda gösterilen sekmenin GeckoView'ı (kaynak oturum buradan alınır). */
    private val sourceView: () -> GeckoView?,
    /** Videonun kaynak görünümdeki konumu (piksel); PiP açılırken son kareyi göstermek için. */
    private val videoRect: (GeckoView) -> Rect? = { null },
    /** Videonun gerçek en/boy oranı (bilinmiyorsa null). */
    private val videoAspect: () -> Float? = { null },
) {
    private val logger = Logger("NativeVideoPip")

    /** PiP oynatıcısı (Gecko'nun kopyaladığı video). */
    private val player: GeckoView = GeckoView(context).apply {
        // Kaynak sayfa PiP sırasında da görünür ve çizilir durumda kalır (YouTube gibi MSE oynatıcılar
        // yeni video parçalarını ancak sayfa çizilirken yükler). Bu görünüm onun üstünde durur; iki
        // SurfaceView'ın üst üste binme sırası belirsiz olduğundan TextureView ile çizilir.
        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        setBackgroundColor(Color.BLACK)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** Oynatıcı ilk karesini çizene kadar videonun son karesi gösterilir (kısa siyah ekran yerine). */
    private val placeholder = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        visibility = View.GONE
    }

    /**
     * Küçük pencerede gösterilecek görünüm (yalnızca video).
     *
     * Gecko kopya videoyu kendi görünümünü dolduracak şekilde (kırparak) çizer. Pencere oranı videoyla tutmazsa
     * (ör. Shorts'ta oran bilgisi geç gelir ya da sistem pencereyi yuvarlar) görüntü kırpılıyordu. Oynatıcı bu yüzden
     * pencerenin içinde videonun kendi oranında ortalanır; uyuşmazlıkta video kırpılmaz, kenarlarda siyah kalır.
     */
    val pipView: View = AspectFrame(context).apply {
        setBackgroundColor(Color.BLACK)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        addView(player)
        addView(placeholder)
        visibility = View.GONE
    }

    private var firstFrameShown = false

    /** Video oranı değişti (ör. sıradaki video); oynatıcı yeni orana göre yerleştirilir. */
    fun refreshAspect() {
        val frame = pipView as AspectFrame
        val aspect = videoAspect()?.takeIf { it > 0f && it.isFinite() }
        if (frame.aspect != aspect) {
            frame.aspect = aspect
            frame.requestLayout()
            Diagnostics.pip("PiP oynatıcı oranı: ${aspect?.let { "%.3f".format(java.util.Locale.ROOT, it) } ?: "bilinmiyor"}")
        }
    }

    /** true iken arayüz tarayıcı görünümünü gizleyip [pipView]'ı gösterir. */
    var active by mutableStateOf(false)
        private set

    private var source: GeckoSession? = null
    private var pipSession: GeckoSession? = null

    /**
     * Oynayan video için PiP oynatıcısı ister. Kaynak oturum bulunamazsa false döner. Video
     * kopyalanamazsa (ör. sayfada oynayan video yok) oynatıcı kapatılır ve sayfa gösterilir.
     */
    fun enter(): Boolean {
        val session = sourceView()?.session ?: return false
        source = session
        val pip = session.sessionPictureInPicture
        // Sayfa gizlendiğinde "etkin değil" duruma düşüp videoyu durdurmasın.
        pip.setKeepActive(true)
        session.setPictureInPictureDelegate(object : PictureInPictureController.SessionPictureInPicture.Delegate {
            override fun onEnterPictureInPicture(session: GeckoSession, placementToken: String) {
                Diagnostics.pip("Gecko PiP oynatıcısı istedi (anahtar ${if (placementToken.isEmpty()) "boş" else "var"})")
                if (placementToken.isEmpty()) fail("boş yerleştirme anahtarı") else attach(placementToken)
            }

            override fun onExitPictureInPicture(session: GeckoSession) {
                Diagnostics.pip("Gecko PiP penceresinin kapanmasını istedi")
                // Gecko pencerenin kapanmasını istedi (ör. reklamdan videoya geçiş, sıradaki Shorts: video öğesi
                // değişti). Pencere açıkken yeni video yeniden istenir; o sırada pencere saydam değil siyah kalır.
                releasePipSession()
                if (active && source === session) scheduleRetries(session)
            }
        })
        active = true
        firstFrameShown = false
        refreshAspect()
        pipView.visibility = View.VISIBLE
        showLastFrame()
        // Gecko videoyu kopyalamayı bazen 10 sn'ye kadar geciktirir (özellikle YouTube'un küçük oynatıcısında) ya da
        // ilk istekte video bulamaz. Video kopyalanana kadar aralıklarla yeniden istenir.
        scheduleRetries(session)
        // Gecko oynayan videoyu odaklı çerçevede arar; uygulamadan çıkarken GeckoView odağı bırakır.
        session.setFocused(true)
        Diagnostics.pip("yerel PiP isteniyor")
        pip.request().exceptionally<Void> { error ->
            player.post { fail(error.message ?: "istek reddedildi") }
            null
        }
        return true
    }

    private var retryRound = 0

    /** Video kopyalanana kadar her [RETRY_INTERVAL_MS]'de bir yeniden ister (en fazla [MAX_RETRIES] kez). */
    private fun scheduleRetries(session: GeckoSession) {
        val round = ++retryRound
        var attempts = 0
        val retry = object : Runnable {
            override fun run() {
                if (!active || source !== session || pipSession != null || round != retryRound) return
                if (++attempts > MAX_RETRIES) {
                    fail("video bulunamadı")
                    return
                }
                if (attempts == 1 || attempts % 3 == 0) Diagnostics.pip("video henüz kopyalanmadı; yeniden isteniyor ($attempts)")
                session.setFocused(true)
                runCatching { session.sessionPictureInPicture.request() }
                player.postDelayed(this, RETRY_INTERVAL_MS)
            }
        }
        player.postDelayed(retry, RETRY_INTERVAL_MS)
    }

    private fun attach(token: String) {
        releasePipSession()
        // Yalnızca gizli mod ve profil (contextId) aktarılır (Android Components'in yaptığı gibi). Kaynak sekmenin
        // tüm ayarları kopyalanınca masaüstü görünümü gibi ayarlar da geçiyor ve kopya video yanlış ölçekte çiziliyordu.
        val sourceSettings = source?.settings
        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(sourceSettings?.usePrivateMode ?: false)
            .contextId(sourceSettings?.contextId)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .pictureInPictureToken(token)
            .build()
        val session = GeckoSession(settings)
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstComposite(session: GeckoSession) {
                // Kopya video ilk karesini çizdi; kısa bir süre sonra son kare görüntüsü kaldırılır.
                player.postDelayed({ hidePlaceholder() }, PLACEHOLDER_GRACE_MS)
            }
        }
        // Gecko oynatıcıyı oturumun ilk (boş) belgesine kurar; ayrıca bir sayfa yüklemek belgeyi değiştirip kopya
        // videoyu koparıyordu (boş pencere). Oynatıcı oturumunda "PiP kipi" de bildirilmez: bu kip düzeni eski boyutta
        // tutar ve küçük pencerede video büyük boyutta çizilip sağdan ve alttan kırpılıyordu.
        session.open(runtime)
        player.setSession(session)
        pipSession = session
        Diagnostics.pip("PiP oynatıcı oturumu açıldı")
    }

    private fun fail(reason: String) {
        logger.warn("Video PiP kurulamadı: $reason")
        Diagnostics.pip("PiP oynatıcısı kurulamadı: $reason")
        // Videonun son karesi gösteriliyorsa küçük pencerede sayfa yerine o kalır (ses sürer); Gecko geç de olsa
        // videoyu kopyalarsa oynatıcı yine açılır. Son kare yoksa sayfa gösterilir.
        // Pencere hiçbir zaman saydam kalmaz: oynatıcı alanı siyah (ya da son kare) kalır, ses sürer.
        releasePipSession()
        if (placeholder.isVisible) Diagnostics.pip("küçük pencerede videonun son karesi gösteriliyor")
    }

    /**
     * Küçük pencere kapandığında çağrılır. [dismissed] true ise (kullanıcı pencereyi kapattı)
     * kaynak sayfa da etkin olmayan duruma alınır; tarayıcıya dönüldüyse görünüm onu yeniden etkinleştirir.
     */
    fun exit(dismissed: Boolean) {
        if (!active) return
        val session = source
        source = null
        if (session != null && session.isOpen) {
            val pip = session.sessionPictureInPicture
            runCatching { pip.exit() }
            pip.setKeepActive(false)
            session.setPictureInPictureDelegate(null)
            if (dismissed) session.setActive(false)
        }
        releasePipSession()
        hidePlaceholder()
        pipView.visibility = View.GONE
        active = false
    }

    private fun releasePipSession() {
        val session = pipSession ?: return
        pipSession = null
        player.releaseSession()
        session.close()
    }

    /** Kaynak sayfanın görüntüsünü alır ve video alanını kırpıp yer tutucu olarak gösterir. */
    private fun showLastFrame() {
        val view = sourceView() ?: return
        val rect = videoRect(view) ?: return
        view.capturePixels().accept { bitmap ->
            if (bitmap == null || !active || firstFrameShown) return@accept
            val crop = Rect(rect)
            if (!crop.intersect(0, 0, bitmap.width, bitmap.height)) return@accept
            placeholder.setImageBitmap(Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height()))
            placeholder.visibility = View.VISIBLE
            Diagnostics.pip("son kare gösteriliyor (${crop.width()}x${crop.height()})")
        }
    }

    private fun hidePlaceholder() {
        firstFrameShown = true
        if (placeholder.isVisible) Diagnostics.pip("PiP oynatıcısı ilk karesini çizdi")
        placeholder.visibility = View.GONE
        placeholder.setImageDrawable(null)
    }

    /** Çocuklarını (oynatıcı ve son kare) verilen orana göre ortalanmış, kırpılmadan yerleştiren kap. */
    private class AspectFrame(context: Context) : FrameLayout(context) {
        var aspect: Float? = null

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(width, height)
            val (cw, ch) = fit(width, height)
            val childWidth = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY)
            val childHeight = MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY)
            for (i in 0 until childCount) getChildAt(i).measure(childWidth, childHeight)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val width = right - left
            val height = bottom - top
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val x = (width - child.measuredWidth) / 2
                val y = (height - child.measuredHeight) / 2
                child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            }
        }

        private fun fit(width: Int, height: Int): Pair<Int, Int> {
            val ratio = aspect ?: return width to height
            if (width <= 0 || height <= 0) return width to height
            return if (width.toFloat() / height > ratio) {
                (height * ratio).toInt().coerceAtLeast(1) to height
            } else {
                width to (width / ratio).toInt().coerceAtLeast(1)
            }
        }
    }

    companion object {
        private const val RETRY_INTERVAL_MS = 3_000L
        private const val MAX_RETRIES = 12
        private const val PLACEHOLDER_GRACE_MS = 120L

        /** a-c'nin motor görünümünün içindeki GeckoView'ı bulur. */
        fun findGeckoView(view: View?): GeckoView? = when (view) {
            is GeckoView -> view
            is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findGeckoView(view.getChildAt(it)) }
            else -> null
        }
    }
}
