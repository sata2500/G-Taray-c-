package com.gtarayici.browser.ui.components

import android.content.Context
import android.os.Build
import android.view.WindowManager

/** Ekranın (en büyük pencerenin) piksel cinsinden alanı; PiP öncesi "tam boyut" ölçümlerini ayırt etmek için. */
internal fun screenArea(context: Context): Long {
    val wm = context.getSystemService(WindowManager::class.java)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = wm.maximumWindowMetrics.bounds
        bounds.width().toLong() * bounds.height()
    } else {
        val metrics = context.resources.displayMetrics
        metrics.widthPixels.toLong() * metrics.heightPixels
    }
}
