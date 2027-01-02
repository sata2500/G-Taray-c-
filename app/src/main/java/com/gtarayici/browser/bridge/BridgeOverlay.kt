package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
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
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
 * Köprü açıkken aracın çalıştığını gösteren işaretler: telefonun ekranında denenirken kenarlarda ışık ve küçük bir düğme,
 * ayrı ekranda denenirken o ekranı canlı gösteren pencere. Araç iş yaparken kenarlarda mor-beyaz ışık döner, dururken sabit
 * mor kalır. İşaretler aracın yaptığına karışmaz; yalnızca kullanıcının ekranlar arasında geçmesini sağlar.
 */
@SuppressLint("NewApi") // start Android 12'den eskisinde hiçbir şey açmaz; köprü zaten orada yoktur
class BridgeOverlay(
    private val app: Context,
    private val scope: CoroutineScope,
    private val onOwn: (Boolean) -> Unit,
    private val onStop: () -> Unit,
    private val onWatch: (Boolean) -> Unit,
) {
    private val _watching = MutableStateFlow(false)
    val watching: StateFlow<Boolean> = _watching.asStateFlow()

    private val light = EdgeLight()
    private var glow: EdgeGlow? = null
    private var bubble: Bubble? = null
    private var watcher: Watcher? = null
    private var own = false
    private var running = false

    private var busy = false
    private var lastAction = 0L
    private var awake = true
    private var ticking = false
    private val handler = Handler(Looper.getMainLooper())

    /** Işığı ilerletir. Yalnızca araç çalışırken döner; durunca hiç çizim yapılmaz. */
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val since = now - lastAction
            // Açık unutulan bir istek (ör. sürekli günlük) ışığı saatlerce döndürmesin.
            val working = running && awake && (since < HOLD_MS || busy && since < BUSY_MAX_MS)
            val moving = light.step(now, working)
            glow?.redraw()
            watcher?.invalidate()
            ticking = moving
            if (moving) handler.postDelayed(this, TICK_MS)
        }
    }

    private fun wake() {
        if (ticking) return
        ticking = true
        handler.post(tick)
    }

    /** Ekran kapalıyken kare üretilmez. */
    private val screenState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            awake = intent.action == Intent.ACTION_SCREEN_ON
            if (awake) wake()
            if (watcher?.visible == true) onWatch(awake)
        }
    }

    fun start(ownScreen: Boolean) = main {
        if (running || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !Settings.canDrawOverlays(app)) return@main
        running = true
        own = ownScreen
        awake = app.getSystemService(PowerManager::class.java)?.isInteractive != false
        lastAction = SystemClock.uptimeMillis()
        ContextCompat.registerReceiver(
            app,
            screenState,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        open()
        wake()
    }

    private fun open() {
        if (own) openWatcher() else attempt {
            glow = EdgeGlow(windowContext(), light)
            bubble = Bubble(windowContext(), onOwn = { onOwn(true) }, onStop = onStop)
        }
    }

    /** Ayrı ekran ile telefonun ekranı arasında geçildi. */
    fun use(ownScreen: Boolean) = main {
        if (!running || own == ownScreen) return@main
        own = ownScreen
        close()
        open()
        wake()
    }

    fun openWatcher() = main {
        if (!running || !own || watcher != null) return@main
        attempt {
            watcher = Watcher(windowContext(), light, onWatch, onFull = { onOwn(false) }, ::closeWatcher)
            _watching.value = true
        }
    }

    private fun closeWatcher() {
        watcher?.remove()
        watcher = null
        _watching.value = false
    }

    private fun close() {
        closeWatcher()
        glow?.remove()
        glow = null
        bubble?.remove()
        bubble = null
    }

    fun stop() = main {
        if (!running) return@main
        running = false
        runCatching { app.unregisterReceiver(screenState) }
        handler.removeCallbacks(tick)
        ticking = false
        close()
    }

    /** Aracın yaptığı iş: ışık döner, izleme penceresinde dokunulan yer görünür. */
    fun action(text: String) = main {
        lastAction = SystemClock.uptimeMillis()
        if (INPUT.containsMatchIn(text)) bubble?.stepAside()
        watcher?.touched(TOUCH.find(text)?.groupValues?.drop(1)?.map { it.toFloatOrNull() })
        wake()
    }

    /** Aracın bir isteği sürüyor mu; uzun süren komutta ışık komut bitene dek döner. */
    fun work(on: Boolean) = main {
        busy = on
        lastAction = SystemClock.uptimeMillis()
        if (!on) bubble?.stepBack()
        wake()
    }

    /** Yüzeye doğrudan çizilemeyen telefonda gelir. Herhangi bir iş parçacığından; çözme burada yapılır, ana iş parçacığı yalnızca çizer. */
    fun frame(jpeg: ByteArray) {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull() ?: return
        main { watcher?.show(bitmap) }
    }

    /** Ayrı ekran yeniden kuruldu: önceki ekranın son karesi pencerede donup kalmasın. */
    fun renewed() = main { watcher?.renew() }

    fun turned(sideways: Boolean) = main { watcher?.turned(sideways) }

    /** Işık ve düğme, alınacak ekran görüntüsünden önce gerçekten kalkmış olmalı. */
    fun capturing(on: Boolean) {
        if (glow == null && bubble == null) return
        val done = CountDownLatch(1)
        main {
            glow?.hide(on)
            bubble?.hide(on)
            done.countDown()
        }
        if (on && done.await(500, TimeUnit.MILLISECONDS)) Thread.sleep(HIDE_MS)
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
        const val TICK_MS = 33L

        /** Son işlemden sonra ışık bu kadar daha döner: art arda gelen kısa komutlarda durup yeniden başlamaz. */
        const val HOLD_MS = 2_500L
        const val BUSY_MAX_MS = 180_000L

        /** Yeniden çizim ve ekrana gelmesi: en çok birkaç kare. */
        const val HIDE_MS = 100L
        val INPUT = Regex("""\b(input|monkey|uiautomator)\b""")
        val TOUCH = Regex("""^input (?:\w+ )?(?:-d \d+ )?(?:tap|swipe|draganddrop) (\d+(?:\.\d+)?) (\d+(?:\.\d+)?)(?: (\d+(?:\.\d+)?) (\d+(?:\.\d+)?))?""")
    }
}

private const val ACCENT = 0xFF8B3DFF.toInt() // simgemizin moru
private const val PANEL = 0xFF23211F.toInt()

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
private class EdgeGlow(context: Context, private val light: EdgeLight) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val thickness = (THICKNESS_DP * context.resources.displayMetrics.density).roundToInt()
    private val corner = windows.maximumWindowMetrics.windowInsets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.takeIf { it > 0 } ?: (thickness * 2)

    /** Köşenin kıvrımı üst ve alt şeridin içinde kalsın. */
    private val cap = maxOf(thickness, corner)
    private val strips = List(4) { Strip(context, it) }
    private var hidden = false

    /** Dört şerit aynı boyayı kullanır; her adımda bir kez hazırlanır. */
    private var shader: Shader? = null

    init {
        val screen = windows.maximumWindowMetrics.bounds
        strips.forEach { strip ->
            strip.screen.set(screen.width(), screen.height())
            windows.addView(strip, place(strip))
        }
        redraw()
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

    fun redraw() {
        val screen = strips[0].screen
        shader = light.shader(screen.x.toFloat(), screen.y.toFloat())
        strips.forEach { it.invalidate() }
    }

    fun hide(on: Boolean) {
        hidden = on
        strips.forEach { it.invalidate() }
    }

    fun remove() = strips.forEach { runCatching { windows.removeViewImmediate(it) } }

    private inner class Strip(context: Context, val side: Int) : View(context) {
        val screen = Point()
        val offset = Point()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setWillNotDraw(false)
        }

        /** Telefon dönünce şeritler yeni kenarlara taşınır. */
        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            val now = windows.maximumWindowMetrics.bounds
            if (now.width() == screen.x && now.height() == screen.y) return
            screen.set(now.width(), now.height())
            runCatching { windows.updateViewLayout(this, place(this)) }
            redraw()
        }

        // Her şerit aynı çerçevenin kendi payını çizer; köşeler böylece kesintisiz birleşir.
        override fun onDraw(canvas: Canvas) {
            if (hidden) return
            val step = thickness / RINGS.toFloat()
            canvas.translate(-offset.x.toFloat(), -offset.y.toFloat())
            paint.shader = shader
            paint.strokeWidth = step + 0.6f
            for (i in 0 until RINGS) {
                val inset = (i + 0.5f) * step
                val strength = 1f - i / RINGS.toFloat()
                paint.alpha = (255 * strength * strength).roundToInt()
                rect.set(inset, inset, screen.x - inset, screen.y - inset)
                val r = (corner - inset).coerceAtLeast(step)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    private companion object {
        const val THICKNESS_DP = 14f
        const val RINGS = 12
    }
}

/**
 * Telefonun ekranında denenirken duran küçük düğme: dokununca "Ayrı ekrana geç" ve "Durdur" çıkar. Sürüklenebilir; ekran
 * görüntüsüne girmez ve aracın dokunuşlarını kesmez.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class Bubble(context: Context, private val onOwn: () -> Unit, private val onStop: () -> Unit) : LinearLayout(context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val shown = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    private val params = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply { flags = flags or shown; alpha = ALPHA }
    private var open = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    private val icon = ImageView(context).apply {
        setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_stat_bridge)!!.mutate().apply { setTint(Color.WHITE) })
        contentDescription = context.getString(R.string.bridge_title)
        setPadding(dp(11), dp(11), dp(11), dp(11))
    }

    init {
        orientation = VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        background = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(22).toFloat(); setStroke(dp(2), ACCENT) }
        clipToOutline = true
        fold()
        val screen = windows.maximumWindowMetrics.bounds
        params.x = screen.width() - dp(44) - dp(10)
        params.y = screen.height() / 3
        windows.addView(this, params)
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    private fun fold() {
        open = false
        removeAllViews()
        addView(icon, LayoutParams(dp(44), dp(44)))
    }

    private fun unfold() {
        open = true
        removeAllViews()
        addView(line(R.string.bridge_to_own, onOwn), LayoutParams(dp(WIDTH), dp(52)))
        addView(line(R.string.bridge_stop, onStop), LayoutParams(dp(WIDTH), dp(52)))
        removeCallbacks(close)
        postDelayed(close, OPEN_MS)
    }

    private fun line(text: Int, run: () -> Unit) = TextView(context).apply {
        setText(text)
        setTextColor(Color.WHITE)
        textSize = 15f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), 0, dp(18), 0)
        setOnClickListener { change(false); run() }
    }

    private val close = Runnable { if (open) change(false) }

    private fun change(to: Boolean) {
        if (to) unfold() else fold()
        update()
    }

    private fun update() {
        val screen = windows.maximumWindowMetrics.bounds
        val (w, h) = if (open) dp(WIDTH) to dp(104) else dp(44) to dp(44)
        params.x = params.x.coerceIn(0, (screen.width() - w).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screen.height() - h).coerceAtLeast(0))
        runCatching { windows.updateViewLayout(this, params) }
    }

    private val back = Runnable {
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        update()
    }

    /** Araç dokunacak: düğmenin altındaki yere de dokunabilsin. */
    fun stepAside() {
        removeCallbacks(back)
        postDelayed(back, ASIDE_MAX_MS)
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (open) fold()
        update()
    }

    fun stepBack() {
        removeCallbacks(back)
        postDelayed(back, 400)
    }

    fun hide(on: Boolean) {
        params.alpha = if (on) 0f else ALPHA
        update()
    }

    fun remove() {
        removeCallbacks(back)
        removeCallbacks(close)
        runCatching { windows.removeViewImmediate(this) }
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = !open

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> if (open) change(false)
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
                    update()
                }
            }
            MotionEvent.ACTION_UP -> if (!dragging && !open) change(true)
        }
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        update()
    }

    private companion object {
        const val WIDTH = 200
        const val ALPHA = 0.9f
        const val OPEN_MS = 6_000L

        /** Komutun bittiği haberi gelmezse düğme yine de çalışır duruma döner. */
        const val ASIDE_MAX_MS = 20_000L
    }
}

/**
 * Ayrı ekranı gösteren yüzen pencere: sürüklenir, dokununca düğmeleri çıkar (boyut, küçült, kapat, telefonun
 * ekranına geç). Dokunmalar denenen
 * uygulamaya gitmez.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class Watcher(
    context: Context,
    private val light: EdgeLight,
    private val onWatch: (Boolean) -> Unit,
    private val onFull: () -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context), TextureView.SurfaceTextureListener {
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
    fun touched(at: List<Float?>?) {
        val x = at?.getOrNull(0)
        val y = at?.getOrNull(1)
        if (x != null && y != null) {
            touch = floatArrayOf(x, y, at.getOrNull(2) ?: x, at.getOrNull(3) ?: y)
            touchAt = SystemClock.uptimeMillis()
            invalidate()
        }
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
        if (small) {
            canvas.drawBitmap(icon, (w - icon.width) / 2, (h - icon.height) / 2, paint)
        } else {
            drawTouch(canvas, now, w)
            if (now < controlsUntil) drawControls(canvas, w, h)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(4).toFloat()
        paint.color = Color.BLACK
        paint.shader = light.shader(w, h)
        val half = paint.strokeWidth / 2
        val r = radius() - half
        canvas.drawRoundRect(half, half, w - half, h - half, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        // Canlandırma yalnızca iş olunca sürer; boşta duran pencere hiç çizilmez.
        if (now - touchAt < TOUCH_MS) {
            postInvalidateOnAnimation()
        } else if (!small && now < controlsUntil) {
            removeCallbacks(refresh)
            postDelayed(refresh, controlsUntil - now + 20)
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

    private fun drawControls(canvas: Canvas, w: Float, h: Float) {
        paint.color = PANEL
        paint.alpha = 215
        canvas.drawRect(0f, 0f, w, bar(), paint)
        canvas.drawRect(0f, h - bar(), w, h, paint)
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
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = dp(13).toFloat()
        canvas.drawText(resources.getString(R.string.bridge_to_main), w / 2, h - bar() / 2 + dp(5), paint)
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
            now < controlsUntil && y > height - bar() -> {
                controlsUntil = 0
                invalidate()
                onFull()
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
        const val CONTROLS_MS = 4_000L
        const val TOUCH_MS = 700L
    }
}
