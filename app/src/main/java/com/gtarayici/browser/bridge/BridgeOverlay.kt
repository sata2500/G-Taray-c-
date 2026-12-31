package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Point
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.Surface
import android.view.SurfaceControl
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Köprü açıkken aracın çalıştığını gösteren işaretler: ana ekranda denenirken ekranın kenarlarında ışık, ayrı ekranda
 * denenirken o ekranı canlı gösteren küçük pencere. İkisi de yalnızca gösterir; aracın yaptığına karışmaz.
 */
@SuppressLint("NewApi") // start Android 12'den eskisinde hiçbir şey açmaz; köprü zaten orada yoktur
class BridgeOverlay(private val app: Context, private val scope: CoroutineScope, private val onWatch: (Boolean) -> Unit) {
    private val _watching = MutableStateFlow(false)
    val watching: StateFlow<Boolean> = _watching.asStateFlow()

    private var glow: EdgeGlow? = null
    private var watcher: Watcher? = null
    private var own = false
    private var running = false

    /** Ekran kapalıyken kare üretilmez. */
    private val screenState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (watcher?.visible == true) onWatch(intent.action == Intent.ACTION_SCREEN_ON)
        }
    }

    fun start(ownScreen: Boolean) = main {
        if (running || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !Settings.canDrawOverlays(app)) return@main
        running = true
        own = ownScreen
        ContextCompat.registerReceiver(
            app,
            screenState,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (own) openWatcher() else attempt { glow = EdgeGlow(windowContext()) }
    }

    fun openWatcher() = main {
        if (!running || !own || watcher != null) return@main
        attempt {
            watcher = Watcher(windowContext(), onWatch, ::closeWatcher)
            _watching.value = true
        }
    }

    private fun closeWatcher() {
        watcher?.remove()
        watcher = null
        _watching.value = false
    }

    fun stop() = main {
        if (!running) return@main
        running = false
        runCatching { app.unregisterReceiver(screenState) }
        closeWatcher()
        glow?.remove()
        glow = null
    }

    /** Aracın yaptığı iş: ışık canlanır, izleme penceresinde dokunulan yer görünür. */
    fun action(text: String) = main {
        glow?.pulse()
        watcher?.pulse(TOUCH.find(text)?.groupValues?.drop(1)?.map { it.toFloatOrNull() })
    }

    /** Yüzeye doğrudan çizilemeyen telefonda gelir. Herhangi bir iş parçacığından; çözme burada yapılır, ana iş parçacığı yalnızca çizer. */
    fun frame(jpeg: ByteArray) {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull() ?: return
        main { watcher?.show(bitmap) }
    }

    /** Ayrı ekran yeniden kuruldu: önceki ekranın son karesi pencerede donup kalmasın. */
    fun renewed() = main { watcher?.renew() }

    fun turned(sideways: Boolean) = main { watcher?.turned(sideways) }

    /** Işık, alınacak ekran görüntüsünden önce gerçekten kalkmış olmalı. */
    fun capturing(on: Boolean) {
        if (glow == null) return
        val done = CountDownLatch(1)
        main {
            glow?.hide(on)
            done.countDown()
        }
        if (on && done.await(500, TimeUnit.MILLISECONDS)) Thread.sleep(TWO_FRAMES)
    }

    private fun attempt(block: () -> Unit) {
        runCatching(block).onFailure { Diagnostics.log("işaret gösterilemedi: ${it.javaClass.simpleName}", "köprü") }
    }

    private fun main(block: () -> Unit) {
        scope.launch(Dispatchers.Main) { block() }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun windowContext(): Context {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        return app.createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }

    private companion object {
        const val TWO_FRAMES = 60L
        val TOUCH = Regex("""^input (?:\w+ )?(?:-d \d+ )?(?:tap|swipe|draganddrop) (\d+(?:\.\d+)?) (\d+(?:\.\d+)?)(?: (\d+(?:\.\d+)?) (\d+(?:\.\d+)?))?""")
    }
}

private const val ACCENT = 0xFF8B3DFF.toInt() // simgemizin moru
private const val ACCENT_LIGHT = 0xFFC79BFF.toInt()

private fun WindowManager.LayoutParams.passive() = apply {
    flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    // Android 12+: dokunma, üstünden geçtiği başka uygulama penceresi bundan matsa engellenir.
    alpha = 0.8f
}

@RequiresApi(Build.VERSION_CODES.S)
private fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
    width,
    height,
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
    PixelFormat.TRANSLUCENT,
).apply {
    gravity = Gravity.TOP or Gravity.START
    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    title = "G-Tarayıcı köprü"
}

/**
 * Kenar ışığı. Tek büyük pencere yerine dört şerittir: ortası tamamen boş kalır, izin pencereleri gibi "üstü örtülü"
 * dokunmayı kabul etmeyen ekranlar da denenebilir.
 */
@RequiresApi(Build.VERSION_CODES.S)
private class EdgeGlow(context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val thickness = (THICKNESS_DP * context.resources.displayMetrics.density).roundToInt()
    private val corner = windows.maximumWindowMetrics.windowInsets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.takeIf { it > 0 } ?: (thickness * 2)

    /** Köşenin kıvrımı üst ve alt şeridin içinde kalsın. */
    private val cap = maxOf(thickness, corner)
    private val strips = List(4) { Strip(context, it) }

    private var level = 1f
    private var hidden = false
    private var startedAt = 0L
    private var until = 0L

    /** Soluk alır gibi parlayıp söner. Ekranın her tazelenişinde değil saniyede 15 kez değişir: gözle aynı, yükü çok az. */
    private val breathe = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val phase = ((now - startedAt) % BREATH_MS) / BREATH_MS.toFloat()
            val level = LOW + (1f - LOW) * (1f + cos(2f * PI.toFloat() * phase)) / 2f
            // İş durunca, ışığın en kısık olduğu anda durur; sonra hiç çizim yapılmaz.
            val rest = now > until && level < LOW + 0.03f
            show(if (rest) LOW else level)
            if (rest) startedAt = 0 else strips[0].postDelayed(this, TICK_MS)
        }
    }

    init {
        val screen = windows.maximumWindowMetrics.bounds
        strips.forEach { strip ->
            strip.screen.set(screen.width(), screen.height())
            windows.addView(strip, place(strip))
        }
        pulse()
    }

    private fun place(strip: Strip): WindowManager.LayoutParams {
        val (w, h) = strip.screen.x to strip.screen.y
        return when (strip.side) {
            0 -> overlayParams(w, cap)
            1 -> overlayParams(w, cap).apply { y = h - cap }
            2 -> overlayParams(thickness, h - 2 * cap).apply { y = cap }
            else -> overlayParams(thickness, h - 2 * cap).apply { x = w - thickness; y = cap }
        }.passive().also { strip.offset.set(it.x, it.y) }
    }

    /** Araç bir iş yaptı. */
    fun pulse() {
        until = SystemClock.uptimeMillis() + AWAKE_MS
        if (startedAt != 0L) return
        startedAt = SystemClock.uptimeMillis()
        breathe.run()
    }

    fun hide(on: Boolean) {
        hidden = on
        show(level)
    }

    /** Dört şeridin saydamlığı tek işlemle, hiçbiri yeniden çizilmeden değişir. */
    private fun show(to: Float) {
        level = to
        SurfaceControl.Transaction().use { change ->
            strips.forEach { strip -> strip.light?.let { change.setAlpha(it, if (hidden) 0f else to) } }
            change.apply()
        }
    }

    fun remove() {
        strips[0].removeCallbacks(breathe)
        strips.forEach { runCatching { windows.removeViewImmediate(it) } }
    }

    private inner class Strip(context: Context, val side: Int) : View(context) {
        val screen = Point()
        val offset = Point()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setWillNotDraw(false)
        }

        /** Işığın çizildiği katman; pencerenin altındadır, onunla birlikte yok olur. */
        var light: SurfaceControl? = null
            private set

        private val attach = Runnable {
            if (light != null || width == 0 || !isAttachedToWindow) return@Runnable
            val control = SurfaceControl.Builder().setName("kopru-isik").setBufferSize(width, height).setFormat(PixelFormat.RGBA_8888).build()
            val joined = rootSurfaceControl?.buildReparentTransaction(control)
            if (joined == null) { // pencerenin yüzeyi henüz hazır değil
                control.release()
                invalidate()
                return@Runnable
            }
            Surface(control).run {
                val canvas = lockHardwareCanvas()
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                drawLight(canvas)
                unlockCanvasAndPost(canvas)
                release()
            }
            light = control
            joined.setVisibility(control, true).setLayer(control, 1).setAlpha(control, if (hidden) 0f else level).apply()
        }

        // Pencerenin kendisi boştur; ilk çiziminden sonra yüzeyi hazır olur.
        override fun onDraw(canvas: Canvas) {
            if (light == null) postDelayed(attach, 16)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = drop()

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            drop()
        }

        private fun drop() {
            val old = light ?: return
            light = null
            SurfaceControl.Transaction().use { it.reparent(old, null).apply() }
            old.release()
            invalidate()
        }

        /** Telefon dönünce şeritler yeni kenarlara taşınır. */
        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            val now = windows.maximumWindowMetrics.bounds
            if (now.width() == screen.x && now.height() == screen.y) return
            screen.set(now.width(), now.height())
            runCatching { windows.updateViewLayout(this, place(this)) }
            drop()
        }

        // Her şerit aynı çerçevenin kendi payını çizer; köşeler böylece kesintisiz birleşir.
        private fun drawLight(canvas: Canvas) {
            val step = thickness / RINGS.toFloat()
            canvas.translate(-offset.x.toFloat(), -offset.y.toFloat())
            paint.strokeWidth = step + 0.6f
            for (i in 0 until RINGS) {
                val inset = (i + 0.5f) * step
                val strength = 1f - i / RINGS.toFloat()
                paint.color = ColorUtils.blendARGB(ACCENT_LIGHT, ACCENT, strength)
                paint.alpha = (255 * strength * strength).roundToInt()
                rect.set(inset, inset, screen.x - inset, screen.y - inset)
                val r = (corner - inset).coerceAtLeast(step)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    private companion object {
        const val THICKNESS_DP = 16f
        const val RINGS = 16
        const val LOW = 0.35f
        const val BREATH_MS = 2_800L
        const val TICK_MS = 66L

        /** Son işlemden sonra soluma bu kadar sürer; araç düşünürken de çalıştığı anlaşılır. */
        const val AWAKE_MS = 20_000L
    }
}

/**
 * Ayrı ekranı gösteren yüzen pencere: sürüklenir, dokununca düğmeleri çıkar (boyut, küçült, kapat). Dokunmalar denenen
 * uygulamaya gitmez.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class Watcher(context: Context, private val onWatch: (Boolean) -> Unit, private val onClose: () -> Unit) :
    FrameLayout(context), TextureView.SurfaceTextureListener {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val params = overlayParams(1, 1)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val box = RectF()
    /** Kabuk işlemi kareleri buraya kendisi çizer (bkz. WatchSurfaceProvider). */
    private val screenView = TextureView(context).apply { isOpaque = false }
    private var surface: Surface? = null

    /** Görüntüye ihtiyaç var mı: pencere küçültülmüşse yoktur. */
    val visible get() = surface != null
    private var frame: Bitmap? = null
    private var aspect = 1f
    private var size = 1
    private var small = false

    /** Düğmeler görünürse bitiş zamanı. */
    private var controlsUntil = 0L
    private var pulsedAt = 0L

    /** Aracın son işi; hiç yoksa pencerenin açılışı. */
    private var lastWork = SystemClock.uptimeMillis()
    private var touch: FloatArray? = null
    private var touchAt = 0L

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    private val icon by lazy { ContextCompat.getDrawable(context, R.drawable.ic_stat_bridge)!!.mutate().apply { setTint(Color.WHITE) }.toBitmap(dp(24), dp(24)) }

    init {
        contentDescription = context.getString(R.string.bridge_watch_window)
        elevation = 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius())
        }
        clipToOutline = true
        setWillNotDraw(false)
        screenView.surfaceTextureListener = this
        addView(screenView)
        val screen = windows.maximumWindowMetrics.bounds
        aspect = min(screen.width(), screen.height()) / maxOf(screen.width(), screen.height()).toFloat()
        measureWindow()
        params.x = screen.width() - params.width - dp(12)
        params.y = dp(96)
        keepInside()
        windows.addView(this, params)
        controlsUntil = SystemClock.uptimeMillis() + CONTROLS_MS
    }

    private fun dp(value: Int) = (value * density).roundToInt()
    private fun radius() = if (small) width / 2f else dp(16).toFloat()

    /** Uzun kenar [SIZES]'tan gelir; içerik yan dönünce pencere de döner. */
    private fun measureWindow() {
        if (small) {
            params.width = dp(52)
            params.height = dp(52)
        } else {
            val screen = windows.maximumWindowMetrics.bounds
            val long = min(dp(SIZES[size]).toFloat(), if (aspect < 1f) screen.height() * 0.8f else screen.width() * 0.94f)
            params.width = (if (aspect < 1f) long * aspect else long).roundToInt()
            params.height = (if (aspect < 1f) long else long / aspect).roundToInt()
        }
        keepInside()
    }

    private fun keepInside() {
        val screen = windows.maximumWindowMetrics.bounds
        params.x = params.x.coerceIn(0, (screen.width() - params.width).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screen.height() - params.height).coerceAtLeast(0))
    }

    private fun relayout() {
        measureWindow()
        screenView.visibility = if (small) GONE else VISIBLE
        runCatching { windows.updateViewLayout(this, params) }
        invalidateOutline()
        invalidate()
    }

    /** Görüntü yüzeyi baştan kurulur; yeni ekran bir şey çizene dek pencere boştur. */
    fun renew() {
        frame = null
        removeView(screenView)
        addView(screenView, 0)
        invalidate()
    }

    fun show(bitmap: Bitmap) {
        frame = bitmap
        invalidate()
    }

    fun turned(sideways: Boolean) {
        if (sideways == (aspect > 1f)) return
        aspect = 1f / aspect
        frame = null
        relayout()
    }

    // Yüzeyin her değişimi kabuk işlemine bildirilir; o da yenisini gelip alır.
    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = offer(texture, width, height)
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = offer(texture, width, height)
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        withdraw()
        onWatch(false)
        return true
    }

    private fun offer(texture: SurfaceTexture, width: Int, height: Int) {
        withdraw()
        surface = Surface(texture).also { WatchSurfaceProvider.current = Triple(it, width, height) }
        onWatch(true)
    }

    private fun withdraw() {
        WatchSurfaceProvider.current = null
        surface?.release()
        surface = null
    }

    /** [at]: dokunulan yer (x, y) ve kaydırmada bitişi; denenen ekranın kendi ölçüsüyle. */
    fun pulse(at: List<Float?>?) {
        pulsedAt = SystemClock.uptimeMillis()
        lastWork = pulsedAt
        val x = at?.getOrNull(0)
        val y = at?.getOrNull(1)
        if (x != null && y != null) {
            touch = floatArrayOf(x, y, at.getOrNull(2) ?: x, at.getOrNull(3) ?: y)
            touchAt = pulsedAt
        }
        invalidate()
    }

    fun remove() {
        runCatching { windows.removeViewImmediate(this) }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(if (small) PANEL else Color.BLACK)
        val shown = frame ?: return
        if (small) return
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(shown, null, box, paint)
    }

    /** Görüntünün üstüne: dokunulan yer, düğmeler ve çerçeve. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        val beat = 1f - ((now - pulsedAt) / PULSE_MS.toFloat()).coerceIn(0f, 1f)
        if (small) {
            canvas.drawBitmap(icon, (w - icon.width) / 2, (h - icon.height) / 2, paint)
        } else {
            drawTouch(canvas, now, w)
            drawIdle(canvas, now, w, h)
            if (now < controlsUntil) drawControls(canvas, w)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3).toFloat()
        paint.color = ACCENT
        paint.alpha = (255 * (0.45f + 0.55f * beat)).roundToInt()
        val half = paint.strokeWidth / 2
        val r = radius() - half
        canvas.drawRoundRect(half, half, w - half, h - half, r, r, paint)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        // Canlandırma yalnızca iş olunca sürer; boşta duran pencere hiç çizilmez.
        if (beat > 0f || now - touchAt < TOUCH_MS) {
            postInvalidateOnAnimation()
        } else {
            // Bekleme yazısı ilk dakikada on saniyede bir, sonra dakikada bir yenilenir.
            val idle = now - lastWork
            val step = if (idle < 60_000) IDLE_MS else 60_000L
            val next = if (small) Long.MAX_VALUE else step - idle % step
            val wait = if (now < controlsUntil) min(next, controlsUntil - now) else next
            removeCallbacks(refresh)
            if (wait != Long.MAX_VALUE) postDelayed(refresh, wait + 20)
        }
    }

    private fun drawTouch(canvas: Canvas, now: Long, w: Float) {
        val t = touch ?: return
        val age = (now - touchAt) / TOUCH_MS.toFloat()
        if (age >= 1f) return
        // Denenen ekran telefonunki kadardır; kare ona göre küçültülmüştür.
        val screen = windows.maximumWindowMetrics.bounds
        val real = if (aspect < 1f) min(screen.width(), screen.height()) else maxOf(screen.width(), screen.height())
        val scale = w / real
        val go = (age * 1.6f).coerceAtMost(1f)
        paint.color = ACCENT
        paint.alpha = (230 * (1f - age)).roundToInt()
        canvas.drawCircle((t[0] + (t[2] - t[0]) * go) * scale, (t[1] + (t[3] - t[1]) * go) * scale, dp(5) + dp(9) * age, paint)
        paint.alpha = 255
    }

    private val refresh = Runnable { invalidate() }

    /** Araç bir süredir komut göndermiyor: görüntünün durması arıza sanılmasın. */
    private fun drawIdle(canvas: Canvas, now: Long, w: Float, h: Float) {
        val idle = now - lastWork
        if (idle < IDLE_MS) return
        val text = if (idle < 60_000) {
            resources.getString(R.string.bridge_watch_idle_seconds, idle / IDLE_MS * (IDLE_MS / 1000))
        } else {
            resources.getString(R.string.bridge_watch_idle_minutes, idle / 60_000)
        }
        paint.textSize = dp(11).toFloat()
        paint.textAlign = Paint.Align.CENTER
        paint.color = PANEL
        paint.alpha = 215
        val half = min(paint.measureText(text) / 2 + dp(8), w / 2 - dp(6))
        val bottom = h - dp(8)
        canvas.drawRoundRect(w / 2 - half, bottom - dp(20), w / 2 + half, bottom, dp(10).toFloat(), dp(10).toFloat(), paint)
        paint.color = Color.WHITE
        canvas.drawText(text, w / 2, bottom - dp(6), paint)
    }

    private fun drawControls(canvas: Canvas, w: Float) {
        paint.color = PANEL
        paint.alpha = 215
        canvas.drawRect(0f, 0f, w, bar(), paint)
        paint.alpha = 255
        paint.color = Color.WHITE
        paint.strokeWidth = dp(2).toFloat()
        paint.strokeCap = Paint.Cap.ROUND
        paint.style = Paint.Style.STROKE
        val y = bar() / 2
        val s = dp(6).toFloat()
        val (a, b, c) = Triple(w / 6, w / 2, w * 5 / 6)
        canvas.drawRoundRect(a - s, y - s, a + s, y + s, s / 3, s / 3, paint) // boyut
        canvas.drawLine(b - s, y, b + s, y, paint) // küçült
        canvas.drawLine(c - s, y - s, c + s, y + s, paint) // kapat
        canvas.drawLine(c - s, y + s, c + s, y - s, paint)
        paint.style = Paint.Style.FILL
    }

    private fun bar() = dp(44).toFloat()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                startX = params.x
                startY = params.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(e.rawX - downX, e.rawY - downY) > slop) dragging = true
                if (dragging) {
                    params.x = startX + (e.rawX - downX).roundToInt()
                    params.y = startY + (e.rawY - downY).roundToInt()
                    keepInside()
                    runCatching { windows.updateViewLayout(this, params) }
                }
            }
            MotionEvent.ACTION_UP -> if (!dragging) tapped(e.x, e.y)
        }
        return true
    }

    private fun tapped(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        when {
            small -> {
                small = false
                controlsUntil = now + CONTROLS_MS
                relayout()
            }
            now >= controlsUntil || y > bar() -> {
                controlsUntil = if (now < controlsUntil) 0 else now + CONTROLS_MS
                invalidate()
            }
            x < width / 3f -> {
                size = (size + 1) % SIZES.size
                controlsUntil = now + CONTROLS_MS
                relayout()
            }
            x < width * 2 / 3f -> {
                small = true
                relayout()
            }
            else -> onClose()
        }
    }

    /** Telefon dönünce ya da katlanınca pencere ekranda kalır. */
    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        relayout()
    }

    private companion object {
        val SIZES = intArrayOf(240, 340, 480)
        const val PANEL = 0xFF23211F.toInt()
        const val CONTROLS_MS = 4_000L
        const val PULSE_MS = 900L
        /** Bu kadar komut gelmezse "araç bekliyor" yazar. */
        const val IDLE_MS = 10_000L
        const val TOUCH_MS = 700L
    }
}
