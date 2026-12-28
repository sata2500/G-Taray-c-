package com.gtarayici.browser.ui.components

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * Yanlışlıkla tetiklenmeyen "aşağı çekerek yenile" kabı; kurallar [PullGesture] içinde.
 *
 * Motorun iç içe kaydırma bildirimi kullanılmaz: o yolda eşik ve yön denetimi yoktur, sayfanın başındaki en küçük
 * hareket bile göstergeyi indiriyordu. Hareket yalnızca [pageAllows] izin verirse sayfanın elinden alınır.
 */
class PullToRefreshLayout(context: Context) : SwipeRefreshLayout(context) {
    /** Sayfa başta mı ve çekerek yenilemeye izin veriyor mu. */
    var pageAllows: () -> Boolean = { false }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val gesture = PullGesture(slop)
    private var starting = false
    private var pulling = false
    private var armed = false
    private var downY = 0f
    private var distance = 0

    override fun onStartNestedScroll(child: View, target: View, axes: Int, type: Int) = false

    override fun onStartNestedScroll(child: View, target: View, nestedScrollAxes: Int) = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        distance = PullGesture.distance(h, resources.displayMetrics.density)
        setDistanceToTriggerSync(distance)
    }

    // Başlangıç noktası her dokunuşta kaydedilsin diye ilk dokunuşta "kaydırılamaz" denir; hareket alındıktan sonra da
    // sayfanın (iptal edilen dokunuşla sıfırlanan) bildirimine bakılmaz.
    override fun canChildScrollUp() = !starting && !pulling && !pageAllows()

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pulling = false
                armed = false
                downY = ev.y
                gesture.down(ev.x, ev.y, ev.eventTime)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!pulling) gesture.secondFinger()
            MotionEvent.ACTION_MOVE -> if (!pulling) gesture.accepts(ev.x, ev.y)
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            // Hızlı fiske yenileme sayılmaz; ardından gelen fiskeler de kaydırmanın devamıdır.
            gesture.end(ev.eventTime, pulling && gesture.deliberate(ev.eventTime))
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            starting = true
            return super.onInterceptTouchEvent(ev).also { starting = false }
        }
        if (ev.actionMasked == MotionEvent.ACTION_MOVE && !gesture.accepts(ev.x, ev.y)) return false
        return super.onInterceptTouchEvent(ev).also {
            if (it) {
                pulling = true
                trace("çekme başladı")
            }
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // Bırakınca yenileneceği an hafif bir titreşimle belli olur.
                val ready = pulling && (ev.y - downY - 2 * slop) / 2 > distance && gesture.deliberate(ev.eventTime)
                if (ready && !armed) performHapticFeedback(READY_FEEDBACK)
                armed = ready
            }
            MotionEvent.ACTION_UP -> trace("bırakıldı: ${ev.eventTime - ev.downTime} ms, ${(ev.y - downY).toInt()} px, eşik ${2 * distance}")
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_UP -> if (pulling && !gesture.deliberate(ev.eventTime)) return release(ev)
            MotionEvent.ACTION_CANCEL -> if (pulling) return release(ev)
        }
        return super.onTouchEvent(ev)
    }

    /** Yalnız deneme sürümünde: canlı test hangi hareketin yenilediğini buradan görür. */
    private fun trace(text: String) {
        if (com.gtarayici.browser.BuildConfig.DEBUG) android.util.Log.i("GT-yenile", text)
    }

    /** Göstergeyi yenilemeden yerine döndürür. */
    private fun release(ev: MotionEvent): Boolean {
        setDistanceToTriggerSync(Int.MAX_VALUE)
        val up = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_UP }
        val handled = super.onTouchEvent(up)
        up.recycle()
        setDistanceToTriggerSync(distance)
        return handled
    }

    private companion object {
        val READY_FEEDBACK = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
    }
}
