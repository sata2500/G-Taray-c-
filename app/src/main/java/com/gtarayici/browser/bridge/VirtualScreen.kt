package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.WorkSource
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.system.exitProcess

/**
 * "Ayrı ekranda çalıştır": telefonun ekranı kullanıcıda kalırken denenen uygulama görünmeyen ikinci bir ekranda açılır.
 * Uygulamanın içinde değil, hata ayıklama kabuğunun yetkisiyle ayrı bir işlem olarak (`app_process`) çalışır; ekran bu
 * işlem yaşadıkça durur. Çıktısı önce ekranın numarasıdır; sonrası tür (bir bayt), boy ve veriden oluşan paketlerdir:
 * [SHOT] (PNG), [TREE] ve [TEXT] isteklerine birer [ANSWER], [WATCH] açıkken ekran değiştikçe izleme
 * penceresine çizer (olmazsa birer [FRAME], JPEG) ve yön değişince [TURNED] yollar.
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
    const val TURNED = 3 // ekran döndü; bir bayt: 1 yan, 0 dik

    private const val FRAME_MS = 25L
    private const val RETRIES = 8
    private const val RETRY_MS = 150L
    private const val JPEG_MS = 100L
    private const val FRAME_WIDTH = 480

    /** WindowManager.DISPLAY_IME_POLICY_HIDE */
    private const val IME_HIDE = 2

    /** SCREEN_BRIGHT_WAKE_LOCK ve ACQUIRE_CAUSES_WAKEUP */
    private const val WAKE = 0x0000000a or 0x10000000
    private const val WAKE_CHECK_MS = 500L
    private const val USE_MS = 3_000L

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

    /** Yoksa ayrı ekrana her dokunuşta odak oraya geçer; kullanıcının geri tuşu ve klavyesi denenen uygulamaya gider. */
    private const val STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            run(args[0].toInt(), args[1].toInt(), args[2].toInt(), args[3])
        } catch (e: Throwable) {
            System.err.println("ayrı ekran açılamadı: $e")
            exitProcess(1)
        }
    }

    private fun run(width: Int, height: Int, dpi: Int, app: String) {
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        if (width == 0) return serve(0, shot = { null }, watch = {}, close = {})
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3, HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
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
        thread(isDaemon = true) { runCatching { keepAwake(id) }.onFailure { System.err.println("uyanık tutulamıyor: $it") } }
        val watching = AtomicInteger(0) // her açılışta büyür (yeni yüzey demektir); eksiyse kapalı
        thread(isDaemon = true) {
            var opened = 0
            var target: Target? = null
            var turned = -1
            var failures = 0
            // Sık değişen ekranda aradaki kareler atlanır; en son hâl hep gider.
            while (true) {
                changed.acquire()
                changed.drainPermits()
                val wanted = watching.get()
                if (wanted != opened) {
                    opened = wanted
                    turned = -1
                    failures = 0
                    target?.close()
                    target = if (wanted <= 0) null else runCatching { target(app) }.onFailure { System.err.println("yüzey alınamadı: $it") }.getOrNull()
                }
                if (wanted <= 0) continue
                val rotation = display.display.rotation
                if (rotation != turned) {
                    turned = rotation
                    send(TURNED, byteArrayOf((rotation % 2).toByte()))
                }
                val drawn = synchronized(lock) { last?.let { image -> target?.let { t -> runCatching { t.draw(image, rotation) }.onFailure { System.err.println("çizilemedi: $it") } } } }
                if (drawn == null && target == null) runCatching { synchronized(lock) { last?.let { small(it, rotation) } } }.getOrNull()?.let { send(FRAME, it) }
                if (drawn?.isSuccess == true) failures = 0
                // Pencere kapanıyor ya da boyu değişiyordur; yeni yüzey gelince tarayıcı yeniden haber verir. Ekran yeni
                // açıldıysa yüzey birazdan düzelir: haber beklemeden yeniden alınır, yoksa görüntü donup kalır.
                if (drawn?.isFailure == true) {
                    target?.close()
                    target = null
                    if (++failures > RETRIES) {
                        watching.compareAndSet(wanted, -wanted)
                    } else {
                        Thread.sleep(RETRY_MS * failures)
                        if (watching.get() == wanted) target = runCatching { target(app) }.getOrNull()
                        changed.release()
                    }
                }
                Thread.sleep(if (target == null) JPEG_MS else FRAME_MS)
            }
        }
        serve(
            id,
            shot = { synchronized(lock) { last?.let { encode(it, display.display.rotation) } } },
            watch = { on ->
                watching.updateAndGet { if (on) abs(it) + 1 else -abs(it) }
                changed.release()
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
        val windows = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        Class.forName("android.view.IWindowManager").getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(windows, display, IME_HIDE)
    }

    /**
     * Telefon kilitlenince ayrı ekranın güç grubu da uyur; Android o zaman dokunma ve yazıyı hata vermeden atar. Yalnızca
     * bu ekranın grubu uyandırılır: telefonun kendi ekranı kapalı, kilidi yerinde kalır. Kilit ekranının birkaç saniyelik
     * zaman aşımı bu gruba da uygulandığından ona ara ara "kullanımda" denir. İşlem bitince Android kilidi bırakır.
     */
    private fun keepAwake(display: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val type = Class.forName("android.os.IPowerManager")
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
        val power = Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val interactive = type.getMethod("isDisplayInteractive", Int::class.java)
        val acquire = type.getMethod(
            "acquireWakeLock", IBinder::class.java, Int::class.java, String::class.java, String::class.java,
            WorkSource::class.java, String::class.java, Int::class.java, Class.forName("android.os.IWakeLockCallback"),
        )
        val release = type.getMethod("releaseWakeLock", IBinder::class.java, Int::class.java)
        val use = type.getMethod("userActivity", Int::class.java, Long::class.java, Int::class.java, Int::class.java)
        var lock: IBinder? = null
        var used = 0L
        while (true) {
            if (lock == null || interactive.invoke(power, display) == false) {
                lock?.let { release.invoke(power, it, 0) }
                lock = Binder().also { acquire.invoke(power, it, WAKE, "gtarayici:ayri-ekran", SHELL, null, null, display, null) }
            }
            val now = SystemClock.uptimeMillis()
            if (now - used >= USE_MS) {
                used = now
                use.invoke(power, display, now, 0, 0)
            }
            Thread.sleep(WAKE_CHECK_MS)
        }
    }

    private fun flags(): Int {
        var flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or SUPPORTS_TOUCH or ROTATES_WITH_CONTENT or DESTROY_CONTENT_ON_REMOVAL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) flags = flags or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) flags = flags or OWN_FOCUS or DEVICE_DISPLAY_GROUP or STEAL_TOP_FOCUS_DISABLED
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

    /**
     * İzleme penceresinin yüzeyi. Kareyi grafik birimi küçültüp doğrudan oraya çizer; sıkıştırıp yollamaktan kat kat
     * ucuzdur. Yüzey tarayıcıdan [WatchSurfaceProvider] ile alınır.
     */
    private class Target(surface: Surface, private val width: Int, private val height: Int) : AutoCloseable {
        private val node = RenderNode("kare").apply { setPosition(0, 0, this@Target.width, this@Target.height) }
        private val renderer = HardwareRenderer().apply {
            setSurface(surface)
            setContentRoot(node)
            start()
        }
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val wrapped = HashMap<Long?, Bitmap>()

        /** Pencere kapandıysa hata verir. */
        fun draw(image: Image, rotation: Int) {
            val sideways = rotation % 2 != 0
            val scale = minOf(width / (if (sideways) image.height else image.width).toFloat(), height / (if (sideways) image.width else image.height).toFloat())
            val fit = Matrix().apply {
                postTranslate(-image.width / 2f, -image.height / 2f)
                postScale(scale, scale)
                postRotate(-90f * rotation)
                postTranslate(width / 2f, height / 2f)
            }
            node.beginRecording().run {
                drawColor(Color.BLACK)
                drawBitmap(bitmap(image), fit, paint)
            }
            node.endRecording()
            val result = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            check(result and (HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND or HardwareRenderer.SYNC_CONTEXT_IS_STOPPED) == 0) { "yüzey yok: $result" }
        }

        /** Ekran aynı birkaç tamponu sırayla kullanır; her karede yeniden sarmak belleği ve grafik birimini boşuna yorar. */
        private fun bitmap(image: Image): Bitmap = checkNotNull(image.hardwareBuffer).use { buffer ->
            // Tamponun kimliği Android 14 ile geldi; eskisinde her kare yeniden sarılır.
            val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) buffer.id else null
            wrapped[id]?.let { return it }
            if (wrapped.size >= 6) wrapped.clear()
            checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null)).also { if (id != null) wrapped[id] = it }
        }

        override fun close() = renderer.destroy()
    }

    private fun target(app: String): Target? {
        val authority = app + WatchSurfaceProvider.SUFFIX
        val activity = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
        val calls = Class.forName("android.app.IActivityManager")
        val token = Binder()
        val holder = calls.getMethod("getContentProviderExternal", String::class.java, Int::class.java, IBinder::class.java, String::class.java)
            .invoke(activity, authority, 0, token, "kopru") ?: return null
        try {
            val provider = holder.javaClass.getField("provider").get(holder)
            val answer = Class.forName("android.content.IContentProvider")
                .getMethod("call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java)
                .invoke(provider, AttributionSource.Builder(SHELL_UID).setPackageName(SHELL).build(), authority, WatchSurfaceProvider.CALL, null, null) as Bundle? ?: return null
            @Suppress("DEPRECATION") // yeni biçimi Android 13 ister
            val surface = answer.getParcelable<Surface>(WatchSurfaceProvider.SURFACE)?.takeIf { it.isValid } ?: return null
            return Target(surface, answer.getInt(WatchSurfaceProvider.WIDTH), answer.getInt(WatchSurfaceProvider.HEIGHT))
        } finally {
            runCatching { calls.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.java).invoke(activity, authority, token, 0) }
        }
    }

    private var whole: Bitmap? = null

    /** Yüzeye çizilemiyorsa: sıkıştırılmış küçük kare. */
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
        return ByteArrayOutputStream().also { part.compress(Bitmap.CompressFormat.JPEG, 72, it) }.toByteArray()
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
