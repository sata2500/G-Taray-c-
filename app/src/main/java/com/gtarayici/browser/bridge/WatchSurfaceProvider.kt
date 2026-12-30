package com.gtarayici.browser.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.view.Surface

/**
 * Yüzen izleme penceresinin çizim yüzeyini, ayrı ekranı yürüten kabuk işlemine ([VirtualScreen]) verir. Yalnızca hata
 * ayıklama kabuğu çağırabilir; pencere kapalıyken yanıt boştur.
 */
class WatchSurfaceProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != CALL || Binder.getCallingUid() != Process.SHELL_UID) return null
        val (surface, width, height) = current ?: return null
        return Bundle().apply {
            putParcelable(SURFACE, surface)
            putInt(WIDTH, width)
            putInt(HEIGHT, height)
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val SUFFIX = ".kopru.yuzey"
        const val CALL = "yuzey"
        const val SURFACE = "yuzey"
        const val WIDTH = "en"
        const val HEIGHT = "boy"

        @Volatile internal var current: Triple<Surface, Int, Int>? = null
    }
}
