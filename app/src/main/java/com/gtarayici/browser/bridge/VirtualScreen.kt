package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * "Ayrı ekranda çalıştır": telefonun ekranı kullanıcıda kalırken denenen uygulama görünmeyen ikinci bir ekranda açılır.
 * Uygulamanın içinde değil, hata ayıklama kabuğunun yetkisiyle ayrı bir işlem olarak (`app_process`) çalışır; ekran bu
 * işlem yaşadıkça durur. Çıktısı önce ekranın numarasıdır, sonra girdiden gelen her bayt için bir yanıt yollar: [SHOT]
 * ekranın PNG görüntüsü, [TREE] ekrandaki öğeler.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
@RequiresApi(Build.VERSION_CODES.S)
object VirtualScreen {
    const val SHOT = 1
    const val TREE = 2

    /** WindowManager.DISPLAY_IME_POLICY_HIDE */
    private const val IME_HIDE = 2

    private const val SHELL = "com.android.shell"
    private const val SHELL_UID = 2000

    // DisplayManager'ın gizli bayrakları (scrcpy'nin kullandıklarıyla aynı).
    private const val SUPPORTS_TOUCH = 1 shl 6
    private const val ROTATES_WITH_CONTENT = 1 shl 7
    private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    private const val TRUSTED = 1 shl 10
    private const val OWN_DISPLAY_GROUP = 1 shl 11
    private const val ALWAYS_UNLOCKED = 1 shl 12
    private const val TOUCH_FEEDBACK_DISABLED = 1 shl 13
    private const val OWN_FOCUS = 1 shl 14
    private const val DEVICE_DISPLAY_GROUP = 1 shl 15

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            run(args[0].toInt(), args[1].toInt(), args[2].toInt())
        } catch (e: Throwable) {
            System.err.println("ayrı ekran açılamadı: $e")
            exitProcess(1)
        }
    }

    private fun run(width: Int, height: Int, dpi: Int) {
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        val lock = Any()
        var last: Image? = null
        // Kareler hep alınır (yoksa sıra dolar ve görüntü donar); ekran değişmediyse son kare geçerlidir.
        reader.setOnImageAvailableListener({
            synchronized(lock) {
                it.acquireLatestImage()?.let { image ->
                    last?.close()
                    last = image
                }
            }
        }, Handler(Looper.getMainLooper()))
        val manager = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(ShellContext(systemContext()))
        val display = checkNotNull(manager.createVirtualDisplay("G-Tarayici", width, height, dpi, reader.surface, flags())) { "ekran oluşmadı" }
        val id = display.display.displayId
        // Yoksa ayrı ekranda bir yazı alanına dokunulunca klavye kullanıcının ekranında açılır; `input text` klavye istemez.
        runCatching { hideKeyboard(id) }.onFailure { System.err.println("klavye kapatılamadı: $it") }
        val out = DataOutputStream(System.out)
        out.writeInt(id)
        out.flush()
        thread {
            while (true) {
                val what = System.`in`.read()
                if (what < 0) break
                val answer = runCatching { if (what == TREE) ScreenTree.dump(id) else synchronized(lock) { last?.let { encode(it, display.display.rotation) } } }
                    .onFailure { System.err.println("yanıt verilemedi: $it") }.getOrNull() ?: ByteArray(0)
                out.writeInt(answer.size)
                out.write(answer)
                out.flush()
            }
            display.release()
            exitProcess(0)
        }
        Looper.loop()
    }

    private fun hideKeyboard(display: Int) {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "window")
        val windows = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        Class.forName("android.view.IWindowManager").getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(windows, display, IME_HIDE)
    }

    private fun flags(): Int {
        var flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or SUPPORTS_TOUCH or ROTATES_WITH_CONTENT or DESTROY_CONTENT_ON_REMOVAL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) flags = flags or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) flags = flags or OWN_FOCUS or DEVICE_DISPLAY_GROUP
        return flags
    }

    /** Ekran yan dönünce kare yan gelir; `screencap` gibi doğrultulur ki dokunma koordinatları görüntüyle uyuşsun. */
    private fun encode(image: Image, rotation: Int): ByteArray {
        val plane = image.planes[0]
        val stride = plane.rowStride / plane.pixelStride
        val padded = createBitmap(stride, image.height)
        padded.copyPixelsFromBuffer(plane.buffer.rewind())
        val upright = Matrix().apply { postRotate(-90f * rotation) }
        val exact = if (stride == image.width && rotation == 0) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height, upright, false)
        return ByteArrayOutputStream().also { exact.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Kabuk işleminde hazır bir uygulama ortamı yoktur; sistem bağlamı elle kurulur. */
    private fun systemContext(): Context {
        val type = Class.forName("android.app.ActivityThread")
        val instance = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        type.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, instance)
        type.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(instance, true)
        return type.getDeclaredMethod("getSystemContext").invoke(instance) as Context
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL
        override fun getOpPackageName() = SHELL
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(SHELL_UID).setPackageName(SHELL).build()

        override fun getDeviceId() = 0
    }
}
