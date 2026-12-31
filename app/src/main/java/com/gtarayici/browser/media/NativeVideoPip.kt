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
) {
    private val logger = Logger("NativeVideoPip")

    /** PiP oynatıcısı (Gecko'nun kopyaladığı video). */
    private val player: GeckoView = GeckoView(context).apply {
        // Kaynak sayfa PiP sırasında da görünür ve çizilir durumda kalır (YouTube gibi MSE oynatıcılar
        // yeni video parçalarını ancak sayfa çizilirken yükler). Bu görünüm onun üstünde durur; iki
        // SurfaceView'ın üst üste binme sırası belirsiz olduğundan TextureView ile çizilir.
        setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
        setBackgroundColor(Color.BLACK)
    }

    /** Oynatıcı ilk karesini çizene kadar videonun son karesi gösterilir (kısa siyah ekran yerine). */
    private val placeholder = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        visibility = View.GONE
    }

    /**
     * Küçük pencerede gösterilecek görünüm (yalnızca video). Gecko kopya videoyu pencereyi dolduran bir öğede,
     * oranını koruyarak (kırpmadan) çizer; pencere oranı uyuşmazsa kenarlarda siyah kalır.
     */
    private val host = ScaledPlayerHost(context, player)

    /** Oynatıcı ilk karesini çizene kadar ortada dönen küçük yükleniyor göstergesi. */
    // İlk gerektiğinde kurulur: hareketli çizimi açılışta birkaç milisaniye alıyordu ve çoğu oturumda hiç görünmez.
    private val spinnerLazy = lazy(LazyThreadSafetyMode.NONE) { createSpinner(context).also { (pipView as ViewGroup).addView(it) } }
    private val spinner by spinnerLazy

    private fun createSpinner(context: Context) = android.widget.ProgressBar(context).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        val size = (28 * context.resources.displayMetrics.density).toInt()
        layoutParams = FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER)
        visibility = View.GONE
    }

    val pipView: View = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        addView(host)
        addView(placeholder)
        visibility = View.GONE
    }

    private var firstFrameShown = false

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
                if (active && source === session) {
                    // Sıradaki video kopyalanana kadar siyah yerine yükleniyor göstergesi görünür.
                    host.animate().cancel()
                    host.alpha = 0f
                    if (!placeholder.isVisible) showSpinner()
                    scheduleRetries(session)
                }
            }
        })
        active = true
        firstFrameShown = false
        pipView.visibility = View.VISIBLE
        // Oynatıcı ilk karesini çizene kadar gizli kalır: yarım çizilmiş ya da yanlış ölçekli kareler görünmez,
        // ilk kare gelince yumuşakça belirir.
        host.animate().cancel()
        host.alpha = 0f
        showSpinner()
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
        // Kaynak oturumun ayarları (gizli mod, profil/contextId) korunur; yerleştirme anahtarı eklenir. Görünüm kipi
        // her zaman mobildir: masaüstü görünümündeki sekmelerde kopya video yanlış ölçekte çizilmesin.
        val settings = (source?.settings?.let { GeckoSessionSettings.Builder(it) } ?: GeckoSessionSettings.Builder())
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .pictureInPictureToken(token)
            .build()
        val session = GeckoSession(settings)
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstComposite(session: GeckoSession) {
                // Kopya video ilk karesini çizdi; ölçek oturunca oynatıcı yumuşakça belirir, son kare solar.
                player.postDelayed({ if (pipSession === session) reveal() }, PLACEHOLDER_GRACE_MS)
            }
        }
        // Gecko oynatıcıyı (kopya video) gömen uygulamanın yüklediği boş belgeye kurar: bu yükleme gereklidir, yoksa
        // pencere beyaz kalır. Oynatıcı oturumunda "PiP kipi" bildirilmez: bu kip, sayfanın kendisi küçük pencerede
        // gösterilirken düzeni eski boyutta tutmak içindir; oynatıcıda video büyük çizilip sağdan ve alttan kırpılıyordu.
        session.open(runtime)
        player.setSession(session)
        session.loadUri("about:blank")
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
        hideSpinner()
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
        host.animate().cancel()
        host.alpha = 1f
        hideSpinner()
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
            placeholder.animate().cancel()
            placeholder.alpha = 0f
            placeholder.visibility = View.VISIBLE
            placeholder.animate().alpha(1f).setDuration(FADE_IN_MS).start()
            Diagnostics.pip("son kare gösteriliyor (${crop.width()}x${crop.height()})")
        }
    }

    /** Oynatıcı ilk karesini çizdi: oynatıcı belirir, son kare ve yükleniyor göstergesi solar. */
    private fun reveal() {
        if (!active) return
        firstFrameShown = true
        Diagnostics.pip("PiP oynatıcısı ilk karesini çizdi")
        host.animate().cancel()
        host.animate().alpha(1f).setDuration(CROSSFADE_MS).start()
        hideSpinner()
        if (placeholder.isVisible) {
            placeholder.animate().cancel()
            placeholder.animate().alpha(0f).setDuration(CROSSFADE_MS).withEndAction {
                if (firstFrameShown) {
                    placeholder.visibility = View.GONE
                    placeholder.setImageDrawable(null)
                }
                placeholder.alpha = 1f
            }.start()
        }
    }

    private fun hidePlaceholder() {
        firstFrameShown = true
        placeholder.animate().cancel()
        placeholder.alpha = 1f
        placeholder.visibility = View.GONE
        placeholder.setImageDrawable(null)
    }

    private fun showSpinner() {
        spinner.animate().cancel()
        spinner.alpha = 0f
        spinner.visibility = View.VISIBLE
        // Hızlı açılışlarda gösterge hiç görünmesin diye kısa bir gecikmeyle belirir.
        spinner.animate().alpha(1f).setStartDelay(SPINNER_DELAY_MS).setDuration(FADE_IN_MS).start()
    }

    private fun hideSpinner() {
        if (!spinnerLazy.isInitialized()) return
        spinner.animate().cancel()
        spinner.animate().alpha(0f).setStartDelay(0).setDuration(FADE_IN_MS).withEndAction { spinner.visibility = View.GONE }.start()
    }

    /**
     * Oynatıcıyı küçük pencereden daha büyük çizip pencereye küçülterek gösterir.
     *
     * Gecko, oynatıcı belgesini (viewport etiketi olmayan about:blank) 980 CSS piksel genişliğinde düzenler ve
     * pencereye sığdırmak için uzaklaştırır, ama en fazla 0,25 oranına kadar. Küçük pencere yaklaşık 120 CSS
     * piksel genişliğinde olduğundan gereken oran (~0,12) bu sınırın altında kalıyordu: video büyütülmüş
     * görünüyor, yalnızca sol üst çeyreği seçiliyordu (özellikle dikey Shorts'ta). Oynatıcı en az
     * [MIN_RENDER_ZOOM] oranına yetecek genişlikte çizilince belge pencereye tam sığar.
     */
    private class ScaledPlayerHost(context: Context, private val player: View) : FrameLayout(context) {
        init {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(player, LayoutParams(0, 0))
            clipChildren = true
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(width, height)
            if (width <= 0 || height <= 0) return
            val minWidth = kotlin.math.ceil(DESKTOP_VIEWPORT_CSS_PX * MIN_RENDER_ZOOM * resources.displayMetrics.density).toInt()
            val renderWidth = maxOf(width, minWidth)
            val scale = width.toFloat() / renderWidth
            val renderHeight = kotlin.math.ceil(height / scale).toInt()
            player.measure(
                MeasureSpec.makeMeasureSpec(renderWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(renderHeight, MeasureSpec.EXACTLY),
            )
            player.pivotX = 0f
            player.pivotY = 0f
            player.scaleX = scale
            player.scaleY = scale
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            player.layout(0, 0, player.measuredWidth, player.measuredHeight)
        }
    }

    companion object {
        /** Gecko'nun viewport etiketi olmayan belgelere verdiği genişlik (browser.viewport.desktopWidth). */
        private const val DESKTOP_VIEWPORT_CSS_PX = 980f
        /** Gecko'nun en fazla uzaklaştırma sınırı 0,25'tir; biraz pay bırakılır. */
        private const val MIN_RENDER_ZOOM = 0.32f
        private const val RETRY_INTERVAL_MS = 3_000L
        private const val MAX_RETRIES = 12
        private const val PLACEHOLDER_GRACE_MS = 180L
        private const val CROSSFADE_MS = 260L
        private const val FADE_IN_MS = 150L
        private const val SPINNER_DELAY_MS = 350L

        /** a-c'nin motor görünümünün içindeki GeckoView'ı bulur. */
        fun findGeckoView(view: View?): GeckoView? = when (view) {
            is GeckoView -> view
            is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findGeckoView(view.getChildAt(it)) }
            else -> null
        }
    }
}
