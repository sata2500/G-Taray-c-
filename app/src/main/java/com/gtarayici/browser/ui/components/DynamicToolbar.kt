package com.gtarayici.browser.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt
import mozilla.components.concept.engine.EngineView

/**
 * Sayfa kaydırılınca aşağı inip geri gelen adres çubuğu.
 *
 * Çubuk sayfanın üstünde durur; [offset] 0 iken tamamen görünür, [heightPx] iken tamamen gizlidir.
 * Firefox motoruna çubuğun en büyük yüksekliği ve o anki görünür kısmı bildirilir; böylece sayfanın
 * altta sabit duran öğeleri (ör. YouTube'un alt menüsü) çubukla birlikte hareket eder, altında kalmaz.
 */
class DynamicToolbarState {
    var engineView: EngineView? = null

    /** Adres çubuğunun yüksekliği (piksel). */
    var heightPx by mutableIntStateOf(0)
        private set

    /** Ne kadar aşağı kaydığı: 0 = görünür, [heightPx] = gizli. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var enabled = false
    private var animator: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Son hareketin yönü (yumuşatılmış, piksel): bırakınca çubuk parmağın gittiği yöne tamamlanır. */
    private var trend = 0f

    /**
     * Ekranı kaplayan kısa video akışı (Shorts, Reels, TikTok): sayfanın kökü kaymadığı için çubuk parmağı izleyemez;
     * sonraki videoya geçilince iner ve kullanıcı isteyene ya da akıştan çıkana kadar inik kalır. Adres her videoda
     * değişse de geri gelmez.
     */
    var feed: Boolean
        get() = feedPage
        set(value) {
            if (feedPage == value) return
            feedPage = value
            if (!value) show()
        }
    private var feedPage by mutableStateOf(false)

    /**
     * Çubuğun geçici olarak hep görünür kalması gerekiyorsa (ana sayfa, sayfada arama, çeviri önerisi).
     * Motora bildirilen yükseklik değişmez; böylece sayfa gereksiz yere yeniden yerleşmez.
     */
    var locked = false
        set(value) {
            field = value
            if (value) show()
        }

    /** Akışta çubuk gizliyken motora "çubuk yok" denir: sayfa boydan boya yeniden yerleşir, altta boşluk kalmaz. */
    private var pageFull = false

    /** Gizleme özelliğinin açık olup olmadığını ve çubuk yüksekliğini motora bildirir. */
    fun configure(enabled: Boolean, heightPx: Int) {
        val changed = this.enabled != enabled || this.heightPx != heightPx
        this.enabled = enabled
        this.heightPx = heightPx
        if (!changed) return
        if (!enabled) pageFull = false
        applyMaxHeight()
        if (!enabled) set(0f) else set(offset.coerceAtMost(heightPx.toFloat()))
    }

    private fun applyMaxHeight() {
        engineView?.setDynamicToolbarMaxHeight(if (enabled && !pageFull) heightPx else 0)
    }

    /** Parmak [dy] kadar dikey hareket etti (aşağı pozitif): yukarı kaydırınca çubuk iner. */
    fun drag(dy: Float) {
        if (!enabled || locked || heightPx == 0 || pageFull) return
        animator?.cancel()
        trend = trend * 0.6f + dy * 0.4f
        set((offset - dy).coerceIn(0f, heightPx.toFloat()))
    }

    /** Hareket bitince çubuk yarı yolda kalmaz: hızlı harekette yönüne, yavaşta yakın olan uca gider. */
    fun settle() {
        val moving = trend
        trend = 0f
        if (!enabled || locked || offset == 0f || offset == heightPx.toFloat()) return
        val hide = if (abs(moving) > TREND_PX) moving < 0 else offset > heightPx / 2f
        animateTo(if (hide) heightPx.toFloat() else 0f)
    }

    /** Akışta sonraki videoya geçildi. Sayfa kendi geçişini bitirsin diye kısa süre sonra gizlenir. */
    fun feedAdvanced() {
        if (!feed || !enabled || locked || heightPx == 0 || pageFull) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (!feed || !enabled || locked || pageFull) return@postDelayed
            pageFull = true
            applyMaxHeight()
            animateTo(heightPx.toFloat())
        }, FEED_REST_MS)
    }

    /**
     * Çubuk gizliyken sayfa kaymıyorsa (ör. sitenin kendi penceresi açıldı) parmağı belirgin biçimde aşağı çekmek de
     * çubuğu geri getirir; gizli çubuğun yerinde dokunulacak bir şey kalmadığı için başka yolu yoktur.
     */
    fun pulledDown() {
        if (!feed && enabled && offset == heightPx.toFloat() && offset > 0f) show()
    }

    /** Yeni dokunuş: akışta bekleyen gizleme, hareketin ortasında sayfayı yeniden yerleştirmesin. */
    fun touched() {
        trend = 0f
        handler.removeCallbacksAndMessages(null)
    }

    /** Çubuğu göster (sayfa değişince, arama açılınca vb.). */
    fun show() {
        handler.removeCallbacksAndMessages(null)
        if (offset != 0f) animateTo(0f) else restorePage()
    }

    private fun restorePage() {
        if (!pageFull) return
        pageFull = false
        applyMaxHeight()
        engineView?.setVerticalClipping(-offset.roundToInt())
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        // Kalan yol kısaysa süre de kısalır; hareket yavaşlayarak biter.
        val part = if (heightPx == 0) 1f else abs(target - offset) / heightPx
        animator = ValueAnimator.ofFloat(offset, target).apply {
            duration = (MIN_ANIMATION_MS + (MAX_ANIMATION_MS - MIN_ANIMATION_MS) * part.coerceIn(0f, 1f)).toLong()
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { set(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) { if (!cancelled && target == 0f) restorePage() }
            })
            start()
        }
    }

    private fun set(value: Float) {
        offset = value
        engineView?.setVerticalClipping(if (pageFull) 0 else -value.roundToInt())
    }

    private companion object {
        const val MIN_ANIMATION_MS = 120L
        const val MAX_ANIMATION_MS = 260L
        const val TREND_PX = 3f
        const val FEED_REST_MS = 380L
    }
}
/**
 * Motor görünümünü saran ve dokunmaları yalnızca izleyen (tüketmeyen) kap. Sayfa gerçekten
 * kaydırılıyorsa (dokunmayı tarayıcı işliyorsa; harita gibi siteler kendi işler) çubuğu hareket ettirir.
 */
@SuppressLint("ViewConstructor")
class ScrollTrackingLayout(
    context: Context,
    private val engineView: EngineView,
    private val toolbar: DynamicToolbarState,
    content: View,
    private val refresh: ViewGroup? = null,
    /** Sayfa aşağı çekerek yenilemeye izin veriyor mu; vermiyorsa hareket hiç elinden alınmaz. */
    private val pullAllowed: () -> Boolean = { true },
) : FrameLayout(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var tracking = false
    private var multiTouch = false
    private var handedToRefresh = false

    init {
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                lastY = ev.y
                tracking = false
                multiTouch = false
                handedToRefresh = false
                toolbar.touched()
            }
            // Yakınlaştırma hareketi: çubuk hareket etmez.
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                toolbar.settle()
            }
            MotionEvent.ACTION_MOVE -> if (!multiTouch) {
                val dy = ev.y - lastY
                lastY = ev.y
                if (!tracking) {
                    val totalY = abs(ev.y - startY)
                    tracking = totalY > touchSlop && totalY > abs(ev.x - startX)
                }
                if (tracking) {
                    val detail = engineView.getInputResultDetail()
                    if (ev.y - startY > RECALL_DP * resources.displayMetrics.density) toolbar.pulledDown()
                    if (detail.isTouchHandledByBrowser() && (detail.canScrollToBottom() || detail.canScrollToTop())) {
                        toolbar.drag(dy)
                    }
                    if (!handedToRefresh && ev.y > startY && detail.isTouchUnhandled() && pullAllowed()) handToRefresh()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tracking) toolbar.settle()
                val up = startY - ev.y
                if (tracking && !multiTouch && ev.actionMasked == MotionEvent.ACTION_UP && up > FEED_SWIPE_DP * resources.displayMetrics.density) {
                    toolbar.feedAdvanced()
                }
                tracking = false
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * Ekrana sığan sayfada motor kaydırılacak bir şey bulamaz ve hareketi bırakmaz; "aşağı çekerek yenile" hiç
     * başlamıyordu. Hareket yenileme kabına açılır; alıp almayacağına o karar verir.
     */
    private fun handToRefresh() {
        val target = refresh ?: return
        handedToRefresh = true
        target.requestDisallowInterceptTouchEvent(false)
    }

    private companion object {
        /** Akışta videoyu değiştiren hareketin en az boyu; dokunma ve titreme sayılmaz. */
        const val FEED_SWIPE_DP = 40

        /** Kaymayan sayfada gizli çubuğu geri çağıran hareketin boyu. */
        const val RECALL_DP = 96
    }
}
