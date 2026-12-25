package com.gtarayici.browser.media

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.mediasession.MediaSession
import mozilla.components.lib.state.ext.flow

/**
 * Resim içinde resim (PiP).
 *
 * - Video oynarken uygulamadan çıkılınca (ana ekran, son uygulamalar, başka uygulamaya geçiş),
 *   video tam ekranda olmasa da otomatik olarak küçük pencereye geçer; oynayan video tam ekrana alınır.
 * - Küçük pencerede önceki / oynat-duraklat / sonraki düğmeleri bulunur.
 * - Küçük pencere kapatılınca oynatma duraklatılır.
 */
class PipController(
    private val activity: ComponentActivity,
    private val components: Components,
    /** Yüklü web uygulaması penceresi gibi tek bir sekmeye bağlıysa o sekmenin kimliği. */
    private val fixedTabId: String? = null,
    /** Sekmenin gösterildiği motor görünümü. */
    private val engineView: () -> android.view.View? = { null },
    /** Seçili olmadığı hâlde uygulama içi küçük pencerede çizilmeye devam eden sekme (yoksa null). */
    private val backgroundTab: () -> String? = { null },
) {
    private val native = NativeVideoPip(
        activity,
        components.runtime,
        sourceView = { NativeVideoPip.findGeckoView(engineView()) },
        videoRect = { view -> components.extensions.videoRectFor(mediaUrl())?.toViewPixels(view.width, view.height) },
    )

    /**
     * Sayfa görünümünü PiP sırasında tam boyutunda tutan kilit. PiP istenmeden hemen önce kurulur; aksi halde pencere
     * küçülürken Gecko çizim yüzeyini yeniden boyutlar ve arayüz saniyelerce kilitlenebilir.
     */
    var sizeLock: PipSizeLock? = null

    /** Küçük pencerede gösterilen, yalnızca videoyu içeren görünüm (arayüz bunu sayfanın üstüne yerleştirir). */
    val pipView: android.view.View get() = native.pipView

    private data class MediaInfo(
        val tabId: String,
        val playing: Boolean,
        val features: Long,
        val width: Long,
        val height: Long,
        /** Bu sitede küçük pencere açılabilir mi (müzik sitelerinde varsayılan olarak hayır; site ayarı). */
        val pipAllowed: Boolean = true,
        /** Sekme şu an ekranda mı (seçili sekme ya da web uygulamasının kendi sekmesi). */
        val shown: Boolean = true,
    )

    private var media: MediaInfo? = null
    private val supported = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    /** Küçük pencere yalnızca görünür bir video oynarken anlamlıdır; yalnızca ses varsa arka planda çalmak yeterli. */
    private val enabled get() = supported && !ownPlayerOpen && components.settings.autoPictureInPicture.value &&
        !components.extensions.videoHiddenFor(mediaUrl()) && media?.pipAllowed != false && videoDrawn()

    /** Video uygulamanın oynatıcısındayken sayfanın küçük penceresi hiç açılmaz; oynatıcının kendi penceresi vardır. */
    private val ownPlayerOpen get() = components.webPlayer.current.value != null

    /** Oynatıcı ekranı açılmadan hemen önce çağrılır: Android otomatik geçişi ekran değişirken kendisi yaptığı için geç kalınmaz. */
    fun refresh() {
        handler.removeCallbacks(earlyEntry)
        handler.removeCallbacks(entryAfterPause)
        updateParams()
    }

    /**
     * Videonun sekmesi ekranda çiziliyor mu? Video başka bir sekmede çalarken uygulamadan çıkılınca küçük pencere
     * açılmaz: Gecko çizilmeyen sayfadan video kopyalayamadığı için pencerede öndeki sayfa sıkışmış görünüyordu. Ses
     * arka planda sürer.
     */
    private fun videoDrawn(): Boolean = media?.let { it.shown || it.tabId == backgroundTab() } ?: false

    /** Küçük penceredeki önceki / oynat-duraklat / sonraki düğmeleri. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val controller = mediaTab()?.mediaSessionState?.controller ?: return
            when (intent.getStringExtra(EXTRA_COMMAND)) {
                CMD_PLAY -> controller.play()
                CMD_PAUSE -> controller.pause()
                CMD_NEXT -> controller.nextTrack()
                CMD_PREVIOUS -> controller.previousTrack()
            }
        }
    }

    fun start() {
        if (!supported) return
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        activity.lifecycle.addObserver(lifecycleObserver)
        activity.lifecycleScope.launch {
            // Site ayarı (küçük pencere açık/kapalı) değişince de yeniden değerlendirilir.
            kotlinx.coroutines.flow.combine(components.store.flow(), components.siteSettings.sites) { state, _ -> state.mediaInfo() }
                .distinctUntilChanged()
                .collect { info ->
                    media = info
                    updateParams()
                }
        }
        // Videonun ekrandaki konumu değişince geçiş animasyonu ipucu güncellenir.
        activity.lifecycleScope.launch {
            components.extensions.videoRect.collect {
                if (media?.playing == true || activity.isInPictureInPictureMode) updateParams()
            }
        }
        activity.lifecycleScope.launch {
            androidx.compose.runtime.snapshotFlow { backgroundTab() }.collect { updateParams() }
        }
        activity.lifecycleScope.launch { components.webPlayer.current.collect { updateParams() } }
        activity.lifecycleScope.launch {
            components.extensions.videoVisibility.collect { if (media?.playing == true) updateParams() }
        }
    }

    fun stop() {
        handler.removeCallbacks(earlyEntry)
        handler.removeCallbacks(expand)
        handler.removeCallbacks(entryAfterPause)
        if (supported) runCatching { activity.unregisterReceiver(receiver) }
    }

    /**
     * Kullanıcı uygulamadan ayrılıyor (ana ekran, son uygulamalar, başka uygulamaya geçiş, bildirim).
     *
     * Android 12+ ana ekran hareketinde otomatik geçişi kendisi yapar ve bu durumda bu çağrı gelmez.
     * Otomatik geçiş kapalıyken (bkz. [onTopResumedChanged]) sistem, geçiş tamamlandığında bu ipucunu
     * verir ve PiP isteğini kabul eder. Uygulama içinde açılan pencerelerde PiP başlamaz.
     */
    fun onUserLeaveHint() {
        leaveHintSeen = true
        log("ayrılma ipucu")
        enterManually("ayrılma ipucu")
    }

    /**
     * Etkinlik ön plandaki "en üst" konumunu kaybetti ya da geri kazandı.
     *
     * Bazı üreticilerin hızlı uygulama değiştirme hareketi (ör. vivo'da alt çubuğu yana kaydırmak)
     * otomatik PiP'i yapmaz. Hareket başlayınca otomatik geçiş bayrağı kapatılır: böylece hareket
     * tamamlanırsa sistem ayrılma ipucu verip PiP'e izin verir, vazgeçilirse hiçbir şey olmaz ve bayrak
     * eski haline döner.
     *
     * Cihaz bu yolu da engelliyorsa (bir kez fark edilir ve hatırlanır) PiP hareket sürerken, uygulama
     * henüz açıkken istenir; yarım kalan hafif kaydırmalarda açılmaması için kısa bir süre beklenir.
     */
    fun onTopResumedChanged(isTop: Boolean) {
        log("en üst etkinlik=$isTop")
        handler.removeCallbacks(earlyEntry)
        if (isTop) {
            if (leaving) {
                leaving = false
                updateParams()
            }
            if (!activity.isInPictureInPictureMode) sizeLock?.unlock()
            return
        }
        val ownLaunch = android.os.SystemClock.uptimeMillis() - lastOwnLaunch < OWN_LAUNCH_GRACE_MS
        if (ownLaunch || !enabled || media?.playing != true) return
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        leaving = true
        // Otomatik geçişte pencere her an küçülebilir: sayfa boyutu şimdiden sabitlenir.
        sizeLock?.lock()
        updateParams()
        if (earlyMode) handler.postDelayed(earlyEntry, EARLY_ENTRY_DELAY_MS)
    }

    /** Uygulama kendisi bir ekran açarken çağrılır (bu sırada PiP'e geçilmez). */
    fun noteOwnLaunch() {
        lastOwnLaunch = android.os.SystemClock.uptimeMillis()
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences("gtarayici_state", Context.MODE_PRIVATE)
    private var earlyMode = prefs.getBoolean(KEY_EARLY_MODE, false)
    private var leaving = false
    private var leaveHintSeen = false
    private var lastOwnLaunch = 0L
    private var lastIntent = -INTENT_GRACE_MS
    private var lastEntry = -INTENT_GRACE_MS

    private val earlyEntry = Runnable {
        if (leaving && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) enterManually("hareket sürerken")
    }

    private val entryAfterPause = Runnable {
        if (!leaveHintSeen && !activity.isFinishing && !activity.isChangingConfigurations &&
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            enterManually("duraklatma")
        }
    }

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            leaveHintSeen = false
            if (!activity.isInPictureInPictureMode) sizeLock?.unlock()
        }

        // Ayrılma ipucu hiç gelmeden başka bir uygulama öne geçtiyse son bir deneme yapılır.
        override fun onPause(owner: LifecycleOwner) {
            log("duraklatıldı")
            if (activity.isInPictureInPictureMode) sizeLock?.lock()
            // Öndeki uygulamaya istek gelince (bağlantı, kısayol, bildirim) Android etkinliği tek adımda duraklatır, isteği
            // iletir ve devam ettirir. Hemen istenirse uygulama açıkken küçük pencereye geçip orada takılıyordu; bu adım
            // bitince hâlâ duraklatılmışsa gerçekten ayrılınıyordur.
            if (!leaveHintSeen) handler.post(entryAfterPause)
        }

        override fun onStop(owner: LifecycleOwner) {
            log("durduruldu")
            handler.removeCallbacks(earlyEntry)
            // Geçiş tamamlandı ama PiP açılamadı: bu cihaz tamamlanmış geçişte izin vermiyor.
            if (leaving && !earlyMode && media?.playing == true && !activity.isInPictureInPictureMode &&
                !activity.isChangingConfigurations && !activity.isFinishing && screenUnlocked()
            ) {
                earlyMode = true
                prefs.edit { putBoolean(KEY_EARLY_MODE, true) }
                Diagnostics.pip("PiP: bu cihaz tamamlanmış geçişte PiP'e izin vermiyor; bundan sonra hareket sürerken istenecek")
            }
            leaving = false
        }
    }

    private fun screenUnlocked(): Boolean {
        val power = activity.getSystemService(android.os.PowerManager::class.java)
        val keyguard = activity.getSystemService(android.app.KeyguardManager::class.java)
        return power?.isInteractive == true && keyguard?.isKeyguardLocked != true
    }

    /** Yalnızca video oynarken (PiP'in söz konusu olduğu durumlarda) tanılama kaydı tutulur. */
    private fun log(event: String) {
        if (media?.playing == true) Diagnostics.pip("PiP olayı: $event (PiP=${activity.isInPictureInPictureMode})")
    }

    /**
     * Uygulamanın kendisine bir istek geldi (başka uygulamadan bağlantı, kısayol, bildirim). Sistem bunu önce
     * "kullanıcı ayrılıyor" diye bildirdiği için video küçük pencereye geçmiş olabilir; kullanıcı ise uygulamayı görmek
     * istiyor: pencere tam boyuta döndürülür (yoksa uygulama ana ekranın üstünde boş bir pencerede kalıyordu).
     */
    fun onNewIntent(intent: Intent) {
        if (intent.hasExtra(EXTRA_EXPAND)) return
        val now = android.os.SystemClock.uptimeMillis()
        lastIntent = now
        handler.removeCallbacks(earlyEntry)
        if (activity.isInPictureInPictureMode || now - lastEntry < INTENT_GRACE_MS) scheduleExpand()
    }

    private val expand = Runnable {
        if (!activity.isInPictureInPictureMode || activity.isFinishing) return@Runnable
        Diagnostics.pip("PiP: uygulamaya istek geldi, tam boyuta dönülüyor")
        runCatching {
            activity.startActivity(
                Intent(activity, activity.javaClass)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_EXPAND, true),
            )
        }
    }

    private fun scheduleExpand() {
        handler.removeCallbacks(expand)
        handler.postDelayed(expand, EXPAND_DELAY_MS)
    }

    private fun enterManually(reason: String) {
        if (!enabled || media?.playing != true || activity.isInPictureInPictureMode) return
        // İstek az önce geldi: etkinliğin kısa duraklaması ayrılma değildir.
        if (android.os.SystemClock.uptimeMillis() - lastIntent < INTENT_GRACE_MS) return
        // Otomatik geçiş bayrağı açıkken sistem, duraklatılan etkinliğin elle isteğini reddeder.
        val params = buildParams(autoEnter = false)
        sizeLock?.lock()
        val entered = runCatching { activity.enterPictureInPictureMode(params) }
            .onFailure { Diagnostics.pip("PiP elle istenemedi ($reason): ${it.message}") }
            .getOrDefault(false)
        if (entered) lastEntry = android.os.SystemClock.uptimeMillis() else if (!leaving) sizeLock?.unlock()
        Diagnostics.pip("PiP elle istendi ($reason): ${if (entered) "kabul edildi" else "sistem reddetti"}")
    }

    fun onPictureInPictureModeChanged(inPip: Boolean) {
        val tab = mediaTab()
        Diagnostics.pip("PiP ${if (inPip) "başladı" else "bitti"} (yaşam döngüsü=${activity.lifecycle.currentState})")
        if (inPip) {
            sizeLock?.lock()
            // Geçiş başarıyla PiP'e döndü; sonradan pencere kapatılınca bu "başarısız geçiş" sayılmamalı.
            leaving = false
            if (android.os.SystemClock.uptimeMillis() - lastIntent < INTENT_GRACE_MS) scheduleExpand()
            // Pencere oranı son bilinen video boyutuyla bir kez daha ayarlanır (geçiş sırasında güncellenmiş olabilir).
            runCatching { activity.setPictureInPictureParams(buildParams(autoEnter = false)) }
            if (tab != null && !native.enter()) Diagnostics.pip("PiP: kaynak görünüm bulunamadı")
        } else {
            // Pencere kapatıldıysa etkinlik artık görünür değildir; büyütüldüyse tarayıcıya dönülür.
            val dismissed = !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            native.exit(dismissed)
            sizeLock?.unlock()
            if (dismissed) tab?.mediaSessionState?.controller?.pause()
            updateParams()
        }
    }

    private fun updateParams() {
        if (!supported) return
        runCatching { activity.setPictureInPictureParams(buildParams()) }
    }

    private fun buildParams(autoEnter: Boolean = !leaving): PictureInPictureParams {
        val info = media
        val builder = PictureInPictureParams.Builder()
        val hint = sourceRectHint()
        // Önce videonun sayfadaki gerçek boyutu: motorun bildirdiği boyut sıradaki videoya (ör. yatay videodan sonra
        // açılan dikey Shorts) geçince eski kalabiliyor ve dikey video yatay pencerede siyah kenarlarla görünüyordu.
        val ratio = videoRatio()
            ?: hint?.takeIf { it.width() > 0 && it.height() > 0 }?.let { Rational(it.width(), it.height()) }
            ?: Rational(16, 9)
        // Android yalnızca 1:2.39 ile 2.39:1 arasındaki oranları kabul eder.
        val clamped = ratio.toFloat().coerceIn(1 / 2.39f, 2.39f)
        builder.setAspectRatio(if (clamped == ratio.toFloat()) ratio else Rational((clamped * 1000).toInt(), 1000))
        // Geçiş animasyonu tüm sayfadan değil, videonun ekrandaki yerinden başlar.
        hint?.let { builder.setSourceRectHint(it) }
        builder.setActions(actions(info))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter && enabled && info?.playing == true)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /**
     * Videonun gerçek oranı. Önce sayfadaki video öğesinin piksel boyutu (son bilinen; sayfa kısa süre "video görünmüyor"
     * bildirse de korunur), yoksa motorun bildirdiği boyut. Motorun boyutu sıradaki videoya geçince eski kalabildiği
     * için (ör. yatay videodan sonra dikey Shorts) yalnızca son çaredir.
     */
    private fun videoRatio(): Rational? {
        components.extensions.videoSizeFor(mediaUrl())?.let { (w, h) -> return Rational(w, h) }
        val info = media ?: return null
        return if (info.width > 0 && info.height > 0) Rational(info.width.toInt(), info.height.toInt()) else null
    }

    /** Videonun pencere koordinatlarındaki yeri (yardımcı eklentinin bildirdiği konumdan). */
    private fun sourceRectHint(): android.graphics.Rect? {
        if (activity.isInPictureInPictureMode) return null
        val view = NativeVideoPip.findGeckoView(engineView()) ?: return null
        val rect = components.extensions.videoRectFor(mediaUrl())?.toViewPixels(view.width, view.height) ?: return null
        val location = IntArray(2)
        view.getLocationInWindow(location)
        rect.offset(location[0], location[1])
        return rect
    }

    private fun actions(info: MediaInfo?): List<RemoteAction> {
        if (info == null) return emptyList()
        val list = mutableListOf<RemoteAction>()
        if (info.features and MediaSession.Feature.PREVIOUS_TRACK != 0L) {
            list += action(CMD_PREVIOUS, R.drawable.ic_pip_previous, R.string.pip_previous)
        }
        list += if (info.playing) {
            action(CMD_PAUSE, R.drawable.ic_pip_pause, R.string.pip_pause)
        } else {
            action(CMD_PLAY, R.drawable.ic_pip_play, R.string.pip_play)
        }
        if (info.features and MediaSession.Feature.NEXT_TRACK != 0L) {
            list += action(CMD_NEXT, R.drawable.ic_pip_next, R.string.pip_next)
        }
        return list
    }

    private fun action(command: String, icon: Int, title: Int): RemoteAction {
        val intent = Intent(ACTION).setPackage(activity.packageName).putExtra(EXTRA_COMMAND, command)
        val pending = PendingIntent.getBroadcast(
            activity,
            command.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val label = activity.getString(title)
        return RemoteAction(Icon.createWithResource(activity, icon), label, label, pending)
    }

    /** Videonun oynadığı sekmenin adresi. */
    private fun mediaUrl(): String? = mediaTab()?.content?.url

    private fun mediaTab(): SessionState? {
        val id = media?.tabId ?: return null
        val state = components.store.state
        return state.tabs.firstOrNull { it.id == id } ?: state.customTabs.firstOrNull { it.id == id }
    }

    private fun BrowserState.mediaInfo(): MediaInfo? {
        val candidates: List<SessionState> = if (fixedTabId != null) {
            listOfNotNull(tabs.firstOrNull { it.id == fixedTabId } ?: customTabs.firstOrNull { it.id == fixedTabId })
        } else {
            listOfNotNull(selectedTab) + tabs
        }
        val tab = candidates.firstOrNull { it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PLAYING }
            ?: candidates.firstOrNull { it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PAUSED }
            ?: return null
        val state = tab.mediaSessionState ?: return null
        return MediaInfo(
            tabId = tab.id,
            playing = state.playbackState == MediaSession.PlaybackState.PLAYING,
            features = state.features.flags,
            width = state.elementMetadata?.width ?: 0,
            height = state.elementMetadata?.height ?: 0,
            pipAllowed = components.siteSettings.pipAllowed(tab.content.url),
            shown = fixedTabId != null || tab.id == selectedTabId,
        )
    }

    private companion object {
        const val ACTION = "com.gtarayici.browser.PIP_CONTROL"
        const val EXTRA_COMMAND = "command"
        const val CMD_PLAY = "play"
        const val CMD_PAUSE = "pause"
        const val CMD_NEXT = "next"
        const val CMD_PREVIOUS = "previous"
        const val OWN_LAUNCH_GRACE_MS = 2_000L
        const val EXTRA_EXPAND = "pip_expand"
        const val INTENT_GRACE_MS = 1_500L
        const val EXPAND_DELAY_MS = 350L
        const val EARLY_ENTRY_DELAY_MS = 250L
        const val KEY_EARLY_MODE = "pip_quick_switch_early"
    }
}
