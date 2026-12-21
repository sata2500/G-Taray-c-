package com.gtarayici.browser.media

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Web sayfası görünümünü resim içinde resim sırasında PiP öncesindeki (büyük) boyutunda tutar.
 *
 * Küçük pencereye geçerken pencere küçülür. Sayfanın görünümü de küçülürse Gecko çizim yüzeyini yeniden boyutlar;
 * bu sırada arayüz iş parçacığı Gecko'yu bekleyerek ~10 sn kilitlenebiliyor (tanılama: "syncResumeResizeCompositor"),
 * küçük pencere siyah ya da saydam kalıyor ve uygulamaya dönünce sayfa sol üstte küçük çiziliyordu (özellikle yüklü
 * web uygulamalarında).
 *
 * Kilit, PiP istenmeden hemen önce (senkron olarak) kurulur; böylece pencere küçülürken yapılan ilk ölçümde bile
 * sayfa eski boyutunu korur. Sayfa küçük pencereden taşar ama PiP oynatıcısı onu zaten örter.
 */
class PipSizeLock(
    context: Context,
    content: View,
    /** Etkinlik PiP'deyse kilit kendiliğinden devrede sayılır (geçişin ilk ölçümünü de yakalar). */
    private val inPip: () -> Boolean = { false },
) : FrameLayout(context) {
    private var locked = false
    private var lastWidth = 0
    private var lastHeight = 0

    init {
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun lock() {
        locked = true
    }

    fun unlock() {
        locked = false
        requestLayout()
    }

    private val active: Boolean get() = (locked || inPip()) && lastWidth > 0 && lastHeight > 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        if (active) {
            setMeasuredDimension(width, height)
            val w = MeasureSpec.makeMeasureSpec(lastWidth, MeasureSpec.EXACTLY)
            val h = MeasureSpec.makeMeasureSpec(lastHeight, MeasureSpec.EXACTLY)
            for (i in 0 until childCount) getChildAt(i).measure(w, h)
            return
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Yalnızca tam ekrana yakın boyutlar hatırlanır (geçişin ilk karesinde küçülmüş boyut gelebilir).
        if (!locked && !inPip() && isLarge(measuredWidth, measuredHeight)) {
            lastWidth = measuredWidth
            lastHeight = measuredHeight
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (active) {
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                child.layout(0, 0, child.measuredWidth, child.measuredHeight)
            }
            return
        }
        super.onLayout(changed, left, top, right, bottom)
    }

    private fun isLarge(width: Int, height: Int): Boolean {
        val screen = com.gtarayici.browser.ui.components.screenArea(context)
        return width > 0 && height > 0 && width.toLong() * height >= screen * 0.3
    }
}
