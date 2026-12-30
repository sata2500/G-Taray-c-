package com.gtarayici.browser.bridge

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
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
            if (watcher != null) onWatch(intent.action == Intent.ACTION_SCREEN_ON)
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
            watcher = Watcher(windowContext(), ::closeWatcher)
            _watching.value = true
            onWatch(true)
        }
    }

    private fun closeWatcher() {
        watcher?.remove()
        watcher = null
        if (_watching.value) onWatch(false)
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

    /** Herhangi bir iş parçacığından; çözme burada yapılır, ana iş parçacığı yalnızca çizer. */
    fun frame(jpeg: ByteArray) {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull() ?: return
        main { watcher?.show(bitmap) }
    }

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

private const val ACCENT = 0xFFFF8A3D.toInt()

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
 * Kenar ışığı. Tek büyük pencere yerine dört ince şerittir: ortası tamamen boş kalır, izin pencereleri gibi "üstü örtülü"
 * dokunmayı kabul etmeyen ekranlar da denenebilir.
 */
@RequiresApi(Build.VERSION_CODES.S)
private class EdgeGlow(context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val thickness = (THICKNESS_DP * context.resources.displayMetrics.density).roundToInt()
    private val strips = List(4) { Strip(context, it) }
    private var hidden = false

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
        val t = thickness
        return when (strip.side) {
            0 -> overlayParams(w, t)
            1 -> overlayParams(w, t).apply { y = h - t }
            2 -> overlayParams(t, h - 2 * t).apply { y = t }
            else -> overlayParams(t, h - 2 * t).apply { x = w - t; y = t }
        }.passive().also { strip.offset.set(it.x, it.y) }
    }

    fun pulse() = strips.forEach { it.pulse() }

    fun hide(on: Boolean) {
        hidden = on
        strips.forEach { it.visibility = if (on) View.INVISIBLE else View.VISIBLE }
    }

    fun remove() = strips.forEach { runCatching { windows.removeViewImmediate(it) } }

    private inner class Strip(context: Context, val side: Int) : View(context) {
        val screen = Point()
        val offset = Point()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()
        private val fade = ObjectAnimator.ofFloat(this, ALPHA, 1f, REST).setDuration(FADE_MS)

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        fun pulse() {
            fade.cancel()
            fade.start()
        }

        /** Telefon dönünce şeritler yeni kenarlara taşınır. */
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
            super.onConfigurationChanged(newConfig)
            val now = windows.maximumWindowMetrics.bounds
            if (now.width() == screen.x && now.height() == screen.y) return
            screen.set(now.width(), now.height())
            runCatching { windows.updateViewLayout(this, place(this)) }
            invalidate()
        }

        // Her şerit aynı çerçevenin kendi payını çizer; köşeler böylece kesintisiz birleşir.
        override fun onDraw(canvas: Canvas) {
            val step = thickness / RINGS.toFloat()
            val corner = rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: (thickness * 1.5f)
            canvas.translate(-offset.x.toFloat(), -offset.y.toFloat())
            paint.strokeWidth = step + 0.6f
            for (i in 0 until RINGS) {
                val inset = (i + 0.5f) * step
                val strength = 1f - i / RINGS.toFloat()
                paint.color = ACCENT
                paint.alpha = (255 * strength * strength).roundToInt()
                rect.set(inset, inset, screen.x - inset, screen.y - inset)
                val r = (corner - inset).coerceAtLeast(step)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    private companion object {
        const val THICKNESS_DP = 14f
        const val RINGS = 14
        const val REST = 0.45f
        const val FADE_MS = 1_600L
    }
}

/**
 * Ayrı ekranı gösteren yüzen pencere: sürüklenir, dokununca düğmeleri çıkar (boyut, küçült, kapat). Dokunmalar denenen
 * uygulamaya gitmez.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class Watcher(context: Context, private val onClose: () -> Unit) : View(context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val params = overlayParams(1, 1)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val box = RectF()
    private var frame: Bitmap? = null
    private var aspect = 1f
    private var size = 1
    private var small = false

    /** Düğmeler görünürse bitiş zamanı. */
    private var controlsUntil = 0L
    private var pulsedAt = 0L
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
        val screen = windows.maximumWindowMetrics.bounds
        aspect = min(screen.width(), screen.height()) / maxOf(screen.width(), screen.height()).toFloat()
        measureWindow()
        params.x = screen.width() - params.width - dp(12)
        params.y = dp(96)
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
        runCatching { windows.updateViewLayout(this, params) }
        invalidateOutline()
        invalidate()
    }

    fun show(bitmap: Bitmap) {
        frame = bitmap
        val now = bitmap.width / bitmap.height.toFloat()
        if (abs(now - aspect) > 0.01f) {
            aspect = now
            relayout()
        } else {
            invalidate()
        }
    }

    /** [at]: dokunulan yer (x, y) ve kaydırmada bitişi; denenen ekranın kendi ölçüsüyle. */
    fun pulse(at: List<Float?>?) {
        pulsedAt = SystemClock.uptimeMillis()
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
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        val beat = 1f - ((now - pulsedAt) / PULSE_MS.toFloat()).coerceIn(0f, 1f)
        if (small) {
            canvas.drawColor(PANEL)
            canvas.drawBitmap(icon, (w - icon.width) / 2, (h - icon.height) / 2, paint)
        } else {
            canvas.drawColor(Color.BLACK)
            frame?.let {
                box.set(0f, 0f, w, h)
                canvas.drawBitmap(it, null, box, paint)
            }
            drawTouch(canvas, now, w)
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
        if (beat > 0f || now - touchAt < TOUCH_MS) postInvalidateOnAnimation() else if (now < controlsUntil) postInvalidateDelayed(controlsUntil - now + 20)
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
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
        super.onConfigurationChanged(newConfig)
        relayout()
    }

    private companion object {
        val SIZES = intArrayOf(240, 340, 480)
        const val PANEL = 0xFF23211F.toInt()
        const val CONTROLS_MS = 4_000L
        const val PULSE_MS = 900L
        const val TOUCH_MS = 700L
    }
}
