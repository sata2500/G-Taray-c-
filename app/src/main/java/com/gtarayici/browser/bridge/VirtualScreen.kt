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
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * "Ayrı ekranda çalıştır": telefonun ekranı kullanıcıda kalırken denenen uygulama görünmeyen ikinci bir ekranda açılır.
 * Uygulamanın içinde değil, hata ayıklama kabuğunun yetkisiyle ayrı bir işlem olarak (`app_process`) çalışır; ekran bu
 * işlem yaşadıkça durur. Çıktısı önce ekranın numarasıdır; sonrası tür (bir bayt), boy ve veriden oluşan paketlerdir:
 * [SHOT] (PNG), [TREE] ve [TEXT] isteklerine birer [ANSWER], [WATCH] açıkken ekran değiştikçe birer [FRAME] (JPEG).
 * Genişlik sıfır verilirse ekran açmaz; ana ekranın öğelerini okuyup yazı yazmak için kullanılır.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
@RequiresApi(Build.VERSION_CODES.S)
object VirtualScreen {
    const val SHOT = 1
    const val TREE = 2
    const val TEXT = 3 // ardından boy ve UTF-8 yazı; yanıt boşsa başardı
    const val WATCH = 4 // ardından bir bayt: 1 aç, 0 kapat
    const val ANSWER = 1
    const val FRAME = 2

    private const val FRAME_MS = 80L
    private const val FRAME_WIDTH = 480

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
        if (width == 0) return serve(0, shot = { null }, watch = {}, close = {})
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        val lock = Any()
        var last: Image? = null
        val changed = Semaphore(0)
        // Kareler hep alınır (yoksa sıra dolar ve görüntü donar); ekran değişmediyse son kare geçerlidir.
        reader.setOnImageAvailableListener({
            synchronized(lock) {
                it.acquireLatestImage()?.let { image ->
                    last?.close()
                    last = image
                    changed.release()
                }
            }
        }, Handler(Looper.getMainLooper()))
        val manager = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(ShellContext(systemContext()))
        val display = checkNotNull(manager.createVirtualDisplay("G-Tarayici", width, height, dpi, reader.surface, flags())) { "ekran oluşmadı" }
        val id = display.display.displayId
        // Yoksa ayrı ekranda bir yazı alanına dokunulunca klavye kullanıcının ekranında açılır; `input text` klavye istemez.
        runCatching { hideKeyboard(id) }.onFailure { System.err.println("klavye kapatılamadı: $it") }
        val watching = AtomicBoolean(false)
        thread(isDaemon = true) {
            // Sık değişen ekranda aradaki kareler atlanır; en son hâl hep gider.
            while (true) {
                changed.acquire()
                changed.drainPermits()
                if (!watching.get()) continue
                val jpeg = runCatching { synchronized(lock) { last?.let { small(it, display.display.rotation) } } }.getOrNull()
                if (jpeg != null) send(FRAME, jpeg)
                Thread.sleep(FRAME_MS)
            }
        }
        serve(
            id,
            shot = { synchronized(lock) { last?.let { encode(it, display.display.rotation) } } },
            watch = { on ->
                watching.set(on)
                if (on) changed.release()
            },
            close = display::release,
        )
    }

    private val out = DataOutputStream(System.out)

    @Synchronized
    private fun send(kind: Int, data: ByteArray) {
        out.writeByte(kind)
        out.writeInt(data.size)
        out.write(data)
        out.flush()
    }

    private fun serve(id: Int, shot: () -> ByteArray?, watch: (Boolean) -> Unit, close: () -> Unit) {
        synchronized(this) {
            out.writeInt(id)
            out.flush()
        }
        thread {
            val input = DataInputStream(System.`in`)
            try {
                while (true) {
                    val what = input.read()
                    if (what < 0) break
                    if (what == WATCH) {
                        watch(input.read() == 1)
                        continue
                    }
                    val text = if (what == TEXT) String(ByteArray(input.readInt()).also(input::readFully)) else ""
                    val answer = runCatching {
                        when (what) {
                            TREE -> ScreenTree.dump(id)
                            TEXT -> ScreenTree.type(id, text).toByteArray()
                            else -> shot()
                        }
                    }.onFailure { System.err.println("yanıt verilemedi: $it") }.getOrNull() ?: ByteArray(0)
                    send(ANSWER, answer)
                }
            } finally {
                close()
                exitProcess(0)
            }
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

    private var whole: Bitmap? = null

    /** İzleme penceresi için küçük kare. */
    private fun small(image: Image, rotation: Int): ByteArray {
        val plane = image.planes[0]
        val stride = plane.rowStride / plane.pixelStride
        val full = whole?.takeIf { it.width == stride && it.height == image.height } ?: createBitmap(stride, image.height).also { whole = it }
        full.copyPixelsFromBuffer(plane.buffer.rewind())
        val scale = FRAME_WIDTH / minOf(image.width, image.height).toFloat()
        val fit = Matrix().apply {
            postScale(scale, scale)
            postRotate(-90f * rotation)
        }
        val part = Bitmap.createBitmap(full, 0, 0, image.width, image.height, fit, true)
        return ByteArrayOutputStream().also {
            part.compress(Bitmap.CompressFormat.JPEG, 72, it)
            if (part !== full) part.recycle()
        }.toByteArray()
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
