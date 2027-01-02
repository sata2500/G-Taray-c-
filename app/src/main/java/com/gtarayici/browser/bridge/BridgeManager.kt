package com.gtarayici.browser.bridge

import com.gtarayici.browser.R
import android.widget.Toast
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.gtarayici.browser.BuildConfig
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.URI
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Bağlantı oluşturulurken seçilenler; sonraki sefer için hatırlanır. */
data class BridgeOptions(
    val server: String = "",
    val scope: BridgeScope = BridgeScope.DEBUG_APP,
    /** [BridgeScope.CHOSEN_APPS]: elle eklenen paket adları. */
    val apps: String = "",
    val hours: Int = 2,
    /** Uygulama ayrı (görünmeyen) bir ekranda açılsın; telefon kullanılabilir kalır. */
    val ownScreen: Boolean = false,
    /** Yalnızca mobil veriyle de çalışsın: hata ayıklama telefon yeniden başlayana kadar 5555'te açık kalır. */
    val withoutWifi: Boolean = false,
    /** Araç çalışırken işareti görünsün: ana ekranda kenar ışığı, ayrı ekranda yüzen izleme penceresi. */
    val marks: Boolean = true,
    /** Pil bu yüzdeye inince köprü kapanır; 0: hiç kapanmaz. */
    val batteryLimit: Int = 15,
) {
    val packages: Set<String> get() = apps.split(',', ' ', '\n').map { it.trim() }.filter { PACKAGE.matches(it) && it != BridgePolicy.OWN_APP }.toSet()

    companion object {
        private val PACKAGE = Regex("""[A-Za-z]\w*(\.\w+)+""")

        /** Yazılan sunucu adresi: yalnızca https ve yolsuz; geçersizse null. */
        fun cleanServer(text: String): String? {
            val raw = text.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
            val uri = runCatching { URI(raw) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.scheme != "https" || '.' !in host || !uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawUserInfo != null) return null
            return "https://$host${if (uri.port > 0) ":${uri.port}" else ""}"
        }
    }
}

sealed interface BridgeStatus {
    /** Kapalı; [ended] son oturumun nasıl bittiği. */
    data class Off(val ended: BridgeSession.End? = null, val problem: BridgeProblem? = null, val justPaired: Boolean = false) : BridgeStatus

    /** Eşleme kodu bekleniyor (bildirimden yazılır). [attempt] aynı hata yinelense de bildirimi yeniletir. */
    data class Pairing(val message: PairingStep = PairingStep.WAITING, val attempt: Int = 0) : BridgeStatus
    data object Preparing : BridgeStatus

    /** Bağlantı hazır, aracın bağlanması bekleniyor. */
    data class Waiting(val link: String) : BridgeStatus

    /** Araç bağlandı, izin bekliyor. */
    data class Asking(val code: String) : BridgeStatus
    data class Active(val until: Long, val online: Boolean = true, val ownScreen: Boolean = false) : BridgeStatus
}

enum class PairingStep { WAITING, WORKING, WRONG_CODE, NOT_FOUND }
enum class BridgeProblem { OLD_ANDROID, OLD_PATCH, NO_SERVER, NOT_PAIRED, WIRELESS_OFF, NO_FIXED_PORT, OWN_SCREEN, OTHER }
data class BridgeEvent(val text: String, val allowed: Boolean, val at: Long)

/**
 * Cihaz köprüsü: telefonun kendi hata ayıklama hizmetini, kullanıcının ürettiği tek kullanımlık bağlantıyla uzaktaki bir
 * araca açar. Varsayılan olarak hiçbir şey çalışmaz; her oturum elle başlatılır, araç bağlanınca izin ister ve süresi
 * dolunca kapanır. Web sayfaları bu sınıfa erişemez.
 */
class BridgeManager(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("gtarayici_bridge", Context.MODE_PRIVATE)

    private val _status = MutableStateFlow<BridgeStatus>(BridgeStatus.Off())
    val status: StateFlow<BridgeStatus> = _status.asStateFlow()

    private val _paired = MutableStateFlow(prefs.getBoolean(KEY_PAIRED, false))
    val paired: StateFlow<Boolean> = _paired.asStateFlow()

    private val _options = MutableStateFlow(loadOptions())
    val options: StateFlow<BridgeOptions> = _options.asStateFlow()

    /** Bu oturumda aracın yaptıkları (en yenisi başta). Yalnızca bellekte durur. */
    private val _events = MutableStateFlow<List<BridgeEvent>>(emptyList())
    val events: StateFlow<List<BridgeEvent>> = _events.asStateFlow()

    private var work: Job? = null
    private var expiry: Job? = null
    private var battery: Job? = null
    private var session: BridgeSession? = null
    private var phone: PhoneState? = null
    private var screenLock: PowerManager.WakeLock? = null
    private var network: ConnectivityManager.NetworkCallback? = null
    /** Tek sıra: hızlı kapanıp açılan ekranda "kapandı" haberi "açıldı"dan sonra işlenip pencereyi dondurmasın. */
    private val watchLine = Dispatchers.IO.limitedParallelism(1)
    private val overlay: BridgeOverlay = BridgeOverlay(context, scope, onOwn = ::useOwnScreen, onStop = ::stop) { on -> phone?.let { used -> scope.launch(watchLine) { used.watch(on) } } }

    /** Yüzen pencere açık mı; kapatıldıysa bildirimden ya da ayarlardan geri açılır. */
    val watching: StateFlow<Boolean> get() = overlay.watching
    fun showWatcher() = overlay.openWatcher()

    val problem: BridgeProblem? get() = supportProblem()

    /** Aracın bildirimleri ve soruları. */
    val messages = BridgeMessages(context)

    fun setOptions(value: BridgeOptions) {
        _options.value = value
        prefs.edit {
            putString("server", value.server)
            putString("scope", value.scope.name)
            putString("apps", value.apps)
            putInt("hours", value.hours)
            putBoolean("own_screen", value.ownScreen)
            putBoolean("without_wifi", value.withoutWifi)
            putBoolean("marks", value.marks)
            putInt("battery_limit", value.batteryLimit)
        }
    }

    private fun loadOptions() = BridgeOptions(
        server = prefs.getString("server", null) ?: DEFAULT_SERVER,
        scope = runCatching { BridgeScope.valueOf(prefs.getString("scope", "")!!) }.getOrDefault(BridgeScope.DEBUG_APP),
        apps = prefs.getString("apps", "").orEmpty(),
        hours = prefs.getInt("hours", 2),
        ownScreen = prefs.getBoolean("own_screen", true),
        withoutWifi = prefs.getBoolean("without_wifi", false),
        marks = prefs.getBoolean("marks", true),
        batteryLimit = prefs.getInt("battery_limit", 15),
    )

    private fun supportProblem(): BridgeProblem? = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> BridgeProblem.OLD_ANDROID
        !patchIsSafe(Build.VERSION.SDK_INT, Build.VERSION.SECURITY_PATCH) -> BridgeProblem.OLD_PATCH
        else -> null
    }

    // --- eşleştirme ---

    fun startPairing() {
        if (supportProblem() != null || session != null) return
        _status.value = BridgeStatus.Pairing()
        startService()
    }

    /** Bildirime yazılan altı haneli kod. */
    @SuppressLint("NewApi") // startPairing Android 12'den eskisinde başlamaz
    fun pair(text: String) {
        val attempt = ((_status.value as? BridgeStatus.Pairing)?.takeIf { it.message != PairingStep.WORKING } ?: return).attempt + 1
        val code = text.filter(Char::isDigit)
        if (code.length != 6) {
            _status.value = BridgeStatus.Pairing(PairingStep.WRONG_CODE, attempt)
            return
        }
        _status.value = BridgeStatus.Pairing(PairingStep.WORKING, attempt)
        work = scope.launch(Dispatchers.IO) {
            val result = runCatching { LocalAdb(key()).pair(code) }.getOrDefault(LocalAdb.Pairing.NOT_FOUND)
            Diagnostics.log("eşleştirme: $result", "köprü")
            if (!isActive) return@launch
            _status.value = when (result) {
                LocalAdb.Pairing.DONE -> {
                    setPaired(true)
                    BridgeStatus.Off(justPaired = true)
                }
                LocalAdb.Pairing.WRONG_CODE -> BridgeStatus.Pairing(PairingStep.WRONG_CODE, attempt)
                LocalAdb.Pairing.NOT_FOUND -> BridgeStatus.Pairing(PairingStep.NOT_FOUND, attempt)
            }
        }
    }

    private fun setPaired(value: Boolean) {
        prefs.edit { putBoolean(KEY_PAIRED, value) }
        _paired.value = value
    }

    private fun key() = AdbKey.loadOrCreate(File(context.noBackupFilesDir, "kopru-adb"))

    /**
     * Wi‑Fi hiç yoksa: bir bilgisayardan `adb tcpip 5555` verilmiş telefona bağlanır. Telefon izin penceresini gösterir;
     * izin verilince eşlemeye gerek kalmaz.
     */
    @SuppressLint("NewApi") // supportProblem eski Android'i eler
    fun useFixedPort() {
        if (_status.value !is BridgeStatus.Off || supportProblem() != null) return
        _status.value = BridgeStatus.Preparing
        startService()
        work = scope.launch(Dispatchers.IO) {
            val result = runCatching { LocalAdb(key()).attempt(TCP_PORT, askUser = true) }.getOrNull()
            val connected = result as? LocalAdb.Result.Connected
            connected?.client?.close()
            Diagnostics.log("sabit bağlantı noktası: ${result?.javaClass?.simpleName}", "köprü")
            if (!isActive) return@launch
            if (connected == null) {
                _status.value = BridgeStatus.Off(problem = BridgeProblem.NO_FIXED_PORT)
            } else {
                setPaired(true)
                setOptions(_options.value.copy(withoutWifi = true))
                _status.value = BridgeStatus.Off(justPaired = true)
            }
        }
    }

    /** "Yalnızca mobil veriyle çalış" kapatılınca açık bırakılan bağlantı noktası da kapanır. */
    @SuppressLint("NewApi") // yalnızca eşlenmiş telefonda çağrılır
    fun closeFixedPort() {
        if (supportProblem() != null || session != null) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val found = LocalAdb(key()).attempt(TCP_PORT) as? LocalAdb.Result.Connected ?: return@launch
                found.client.read("usb:", seconds = 2)
                found.client.close()
            }
        }
    }

    // --- oturum ---

    @SuppressLint("NewApi") // supportProblem eski Android'i eler
    fun start() {
        if (_status.value !is BridgeStatus.Off) return
        val options = _options.value
        val server = BridgeOptions.cleanServer(options.server)
        val problem = supportProblem() ?: BridgeProblem.NO_SERVER.takeIf { server == null }
        if (problem != null || server == null) {
            _status.value = BridgeStatus.Off(problem = problem)
            return
        }
        _status.value = BridgeStatus.Preparing
        _events.value = emptyList()
        startService()
        work = scope.launch(Dispatchers.IO) {
            val phone = Phone(options)
            try {
                phone.prepare()
                val policy = BridgePolicy(options.scope, options.packages) { phone.displayId }
                phone.policy = policy
                val session = BridgeSession(server, policy, phone, SessionListener(options))
                withContext(Dispatchers.Main) {
                    this@BridgeManager.phone = phone
                    this@BridgeManager.session = session
                    keepAwake(PowerManager.PARTIAL_WAKE_LOCK, WAIT_MINUTES)
                    _status.value = BridgeStatus.Waiting(session.link)
                    expiry = scope.launch { stopAfter(WAIT_MINUTES) }
                    watchNetwork(session)
                    session.start()
                }
            } catch (e: BridgeProblemException) {
                phone.release()
                if (!isActive) return@launch
                if (e.problem == BridgeProblem.NOT_PAIRED) setPaired(false)
                Diagnostics.log("başlatılamadı: ${e.problem}", "köprü")
                _status.value = BridgeStatus.Off(problem = e.problem)
            } catch (e: Exception) {
                phone.release()
                if (!isActive) return@launch
                Diagnostics.log("başlatılamadı: ${e.javaClass.simpleName}", "köprü")
                _status.value = BridgeStatus.Off(problem = BridgeProblem.OTHER)
            }
        }
    }

    fun answer(allow: Boolean) {
        if (_status.value !is BridgeStatus.Asking) return
        session?.accept(allow)
        if (allow) {
            val hours = _options.value.hours
            _status.value = BridgeStatus.Active(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(hours.toLong()), ownScreen = phone?.hasOwnScreen == true)
            keepAwake(if (phone?.hasOwnScreen == true) PowerManager.PARTIAL_WAKE_LOCK else SCREEN_ON, hours * 60L)
            expiry?.cancel()
            expiry = scope.launch { stopAfter(hours * 60L) }
            battery?.cancel()
            battery = scope.launch { watchBattery(_options.value.batteryLimit) }
            if (_options.value.marks) overlay.start(ownScreen = phone?.hasOwnScreen == true)
        }
    }

    private val _switching = MutableStateFlow(false)

    /** Ekran değiştiriliyor; birkaç saniye sürebilir. */
    val switching: StateFlow<Boolean> = _switching.asStateFlow()

    /**
     * Köprü açıkken ayrı ekran ile telefonun ekranı arasında geçer; denenen uygulama da birlikte taşınır. Yalnızca telefondan
     * yapılabilir, araç isteyemez.
     */
    fun useOwnScreen(own: Boolean) {
        val now = _status.value as? BridgeStatus.Active ?: return
        val used = phone ?: return
        if (now.ownScreen == own || !_switching.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            val done = runCatching { used.switchTo(own) }.onFailure { Diagnostics.log("ekran değiştirilemedi: ${it.javaClass.simpleName}", "köprü") }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                _switching.value = false
                if (phone !== used) return@withContext
                if (!done) {
                    Toast.makeText(context, R.string.bridge_switch_failed, Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val left = TimeUnit.MILLISECONDS.toMinutes(now.until - System.currentTimeMillis()).coerceAtLeast(1)
                keepAwake(if (own) PowerManager.PARTIAL_WAKE_LOCK else SCREEN_ON, left)
                _status.update { if (it is BridgeStatus.Active) it.copy(ownScreen = own) else it }
                overlay.use(own)
                session?.refresh() // araç bundan sonra hangi ekranda olduğunu öğrensin
            }
        }
    }

    private suspend fun stopAfter(minutes: Long) {
        val end = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(minutes)
        while (SystemClock.elapsedRealtime() < end) delay(15_000)
        stop()
    }

    /** Pil, seçilen sınıra inince köprüyü kapatır. Şarjdayken kapatmaz. */
    private suspend fun watchBattery(limit: Int) {
        val first = readBattery() ?: return
        val stopAt = batteryStop(limit, first.first) ?: return
        while (true) {
            val (level, charging) = readBattery() ?: return
            if (!charging && level <= stopAt) {
                Diagnostics.log("pil %$level: köprü kapatılıyor", "köprü")
                session?.stopForBattery(level)
                return
            }
            delay(BATTERY_CHECK)
        }
    }

    /** Pil yüzdesi ve telefon şarjda mı. */
    private fun readBattery(): Pair<Int, Boolean>? {
        val now = ContextCompat.registerReceiver(context, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED) ?: return null
        val level = now.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = now.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        return level * 100 / scale to (now.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    /** "Durdur": her aşamada çalışır. */
    fun stop() {
        val running = session
        if (running != null) {
            running.stop()
        } else {
            work?.cancel()
            _status.value = BridgeStatus.Off()
        }
    }

    private inner class SessionListener(private val options: BridgeOptions) : BridgeSession.Listener {
        override fun onAsk(code: String) {
            _status.value = BridgeStatus.Asking(code)
        }

        override fun onConnection(online: Boolean) = _status.update { if (it is BridgeStatus.Active) it.copy(online = online) else it }

        override fun onAction(text: String, allowed: Boolean) {
            if (allowed) overlay.action(text)
            _events.update { (listOf(BridgeEvent(text, allowed, System.currentTimeMillis())) + it).take(MAX_EVENTS) }
        }

        override fun onWork(busy: Boolean) = overlay.work(busy)

        override fun onProblem(error: Exception) {
            val at = error.stackTrace.firstOrNull { "gtarayici" in it.className }
            Diagnostics.log("hata: ${error.javaClass.simpleName} ${at?.fileName}:${at?.lineNumber}", "köprü")
        }

        override fun onEnd(reason: BridgeSession.End) {
            Diagnostics.log("oturum bitti: $reason (kapsam ${options.scope})", "köprü")
            expiry?.cancel()
            battery?.cancel()
            messages.end()
            session = null
            val used = phone
            phone = null
            releaseScreen()
            unwatchNetwork()
            overlay.stop()
            _status.value = BridgeStatus.Off(ended = reason)
            scope.launch(Dispatchers.IO) { used?.release() }
        }
    }

    /** Mobil veri ile Wi‑Fi arasında geçişte sıradaki deneme beklenmesin. */
    private fun watchNetwork(session: BridgeSession) {
        unwatchNetwork()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = session.networkBack()
        }
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(callback) }.onSuccess { network = callback }
    }

    private fun unwatchNetwork() {
        network?.let { runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) } }
        network = null
    }

    /**
     * Denenen uygulama öndeyken tarayıcı arka plandadır; bazı telefonlar (ör. vivo) ön plan hizmeti olsa da onu birkaç
     * dakika sonra durdurur ve köprü kopar. Pil kısıtlaması kaldırılmışsa true.
     */
    fun runsInBackground(): Boolean = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) != false

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, BridgeService::class.java)) }
            .onFailure { Diagnostics.log("hizmet başlatılamadı: ${it.javaClass.simpleName}", "köprü") }
    }

    /**
     * Ana ekranda denenirken ekran açık kalmalı (kilitlenirse dokunulamaz). Uyanık tutma kilidi uygulama kapanınca
     * kendiliğinden kalkar; telefonun ekran ayarı değiştirilmez.
     */
    private fun keepAwake(level: Int, minutes: Long) {
        releaseScreen()
        val power = context.getSystemService(PowerManager::class.java) ?: return
        screenLock = power.newWakeLock(level, "gtarayici:kopru").apply {
            setReferenceCounted(false)
            acquire(TimeUnit.MINUTES.toMillis(minutes + 1))
        }
    }

    private fun releaseScreen() {
        runCatching { screenLock?.release() }
        screenLock = null
    }

    /** [Phone]'un Android sürümüne bağlı olmayan yüzü. */
    private interface PhoneState {
        val hasOwnScreen: Boolean

        /** Açılamadıysa false. Engelleyicidir. */
        fun switchTo(own: Boolean): Boolean

        /** Ayrı ekranın kareleri izleme penceresine gelsin mi. */
        fun watch(on: Boolean)
        fun release()
    }

    private class BridgeProblemException(val problem: BridgeProblem) : IOException(problem.name)

    /** Köprünün telefondaki ayağı: hata ayıklama hizmetine bağlantı, ayrı ekran ve kurulum dosyası. */
    @RequiresApi(Build.VERSION_CODES.S)
    private inner class Phone(private val options: BridgeOptions) : BridgeHost, PhoneState {
        private val local = LocalAdb(key())
        @Volatile private var client: AdbClient? = null
        @Volatile private var screen: ScreenHelper? = null

        /** Ayrı ekran yokken ana ekranı okuyan; ilk istekte başlar. */
        @Volatile private var reader: ScreenHelper? = null
        @Volatile private var watched = false

        /** Denemeler ayrı ekranda mı; köprü açıkken değişebilir. Telefon ekranına geçilince ayrı ekran kapanmaz, bekler. */
        @Volatile private var separate = options.ownScreen

        /** Son geçişte denenen uygulama da taşındı; aracın onu yeniden açması gerekmez. */
        @Volatile private var moved = false
        private var turnedOn = false
        @Volatile private var released = false
        @Volatile private var prepared = false
        lateinit var policy: BridgePolicy
        @Volatile private var lastId: Int? = null

        /**
         * Ayrı ekran kaybolduysa yenisi kurulana dek eski numara verilir: o arada gelen komut boşa gider, ama kullanıcının
         * ana ekranına düşmez.
         */
        val displayId: Int? get() = if (separate) (screen?.id ?: lastId)?.also { lastId = it } else null
        override val hasOwnScreen get() = displayId != null

        fun prepare() {
            val adb = connect()
            // Kablosuz hata ayıklamayı sonraki seferlerde ayarlara girmeden açıp kapatabilmek için (kullanıcı uygulama
            // bilgisinden göremez; kablosuz hata ayıklama eşlemesi silinince köprü zaten çalışmaz).
            if (!canChangeSettings()) adb.read("shell:pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
            // Bazı telefonlar arka plandaki uygulamayı birkaç dakika sonra dondurur; izin yoksa oturum boyunca eklenir.
            if (!runsInBackground()) {
                adb.read("shell:cmd deviceidle whitelist +${context.packageName}", seconds = 5)
                prefs.edit { putBoolean(KEY_EXEMPTED, true) }
            }
            if (options.withoutWifi) switchToTcp(adb)
            keepWhenLocked()
            if (options.ownScreen) screen = ScreenHelper(client ?: adb, own = true).also { if (it.id == null) throw BridgeProblemException(BridgeProblem.OWN_SCREEN) }
            prepared = true
            // Köprünün işaretleri başka uygulamaların üstünde görünür; izin oturum bitince geri alınır.
            if (options.marks && !Settings.canDrawOverlays(context)) {
                prefs.edit { putBoolean(KEY_OVERLAY, true) }
                (client ?: adb).read("shell:appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow", seconds = 5)
            }
        }

        @Synchronized
        override fun adb(): AdbTransport {
            if (released) throw IOException("kapalı")
            val adb = client ?: connect()
            // Hizmet yeniden başladıysa ya da ayrı ekranı yürüten işlem kapandıysa ekran yeniden kurulur.
            if (separate && prepared && screen == null) {
                moved = false
                screen = ScreenHelper(adb, own = true).also { if (it.id == null) throw IOException("ayrı ekran açılamadı") }.also { if (watched) it.watch(true) }
                overlay.renewed()
                session?.refresh() // araç yeni ekran numarasını öğrensin
                Diagnostics.log("ayrı ekran yeniden kuruldu", "köprü")
            }
            return adb
        }

        @Synchronized
        private fun connect(): AdbClient {
            if (released) throw IOException("kapalı")
            var result = local.connect(prefs.getInt(KEY_PORT, 0))
            if (result is LocalAdb.Result.NotFound && canChangeSettings()) {
                val off = Settings.Global.getInt(context.contentResolver, WIRELESS, 0) == 0
                turnedOn = turnedOn || off
                runCatching {
                    if (off) Settings.Global.putInt(context.contentResolver, WIRELESS, 1)
                    repeat(10) {
                        if (result !is LocalAdb.Result.NotFound) return@runCatching
                        Thread.sleep(700)
                        result = local.connect(0)
                    }
                }
            }
            return when (val r = result) {
                is LocalAdb.Result.Connected -> attach(r)
                LocalAdb.Result.NotPaired -> throw BridgeProblemException(BridgeProblem.NOT_PAIRED)
                LocalAdb.Result.NotFound -> throw BridgeProblemException(BridgeProblem.WIRELESS_OFF)
            }
        }

        private fun attach(r: LocalAdb.Result.Connected): AdbClient {
            prefs.edit { putInt(KEY_PORT, r.port) }
            client = r.client
            r.client.onClosed = {
                if (client === r.client) {
                    client = null
                    screen = null
                    reader = null
                }
            }
            return r.client
        }

        /** Hizmeti Wi‑Fi'ye bağlı olmayan kipe geçirir; kimlik denetimi (eşlenmiş anahtar) orada da sürer. */
        private fun switchToTcp(adb: AdbClient) {
            if (prefs.getInt(KEY_PORT, 0) == TCP_PORT) return
            // Wi‑Fi kopunca "kablosuz hata ayıklama" kapanır; hizmetin durmaması için olağan hata ayıklama açık olmalı.
            if (Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 1) {
                adb.read("shell:settings put global adb_enabled 1", seconds = 5)
                Thread.sleep(2_000) // hizmet bu sırada yeniden başlayabilir
            }
            val open = client ?: connect()
            open.read("tcpip:$TCP_PORT", seconds = 3)
            open.close()
            client = null
            repeat(10) {
                Thread.sleep(500)
                val r = local.attempt(TCP_PORT, askUser = true)
                if (r is LocalAdb.Result.Connected) return attach(r).let { }
            }
            throw BridgeProblemException(BridgeProblem.NO_FIXED_PORT)
        }

        /**
         * "USB varsayılanı" dosya aktarımı gibi bir işlevse Android onu kilitte kapatır, açılışta açar; her seferinde hata
         * ayıklama hizmeti yeniden başlar ve ayrı ekran içindeki uygulamayla birlikte gider. Telefon cepte kilitliyken de
         * denenebilsin diye oturum boyunca kapatılır, [release] geri koyar.
         */
        private fun keepWhenLocked() {
            val open = client ?: connect()
            val current = usbFunctions(String(open.read("shell:dumpsys usb", seconds = 5))) ?: return
            // Önceki oturum yarıda kaldıysa asıl değer odur.
            if (!prefs.contains(KEY_USB)) prefs.edit { putString(KEY_USB, current) }
            runCatching { open.read("shell:$USB_ON_UNLOCK", seconds = 3) } // hizmet bu sırada yeniden başlar
            open.close()
            client = null
            // Kapanmakta olan hizmete bağlanılmasın: önce beklenir, sonra bağlantının gerçekten çalıştığına bakılır.
            Thread.sleep(2_000)
            repeat(8) {
                if (runCatching { connect().read("shell:echo", seconds = 3) }.isSuccess) return
                client?.close()
                client = null
                Thread.sleep(700)
            }
            connect()
        }

        /** Telefonun kendi ekranının ölçüsü. Uygulamanınki yanıltır: tarayıcı küçük penceredeyse pencereninkini verir. */
        private fun screenSize(adb: AdbTransport): Triple<Int, Int, Int> {
            val metrics = context.resources.displayMetrics
            return parseScreen(runCatching { String(adb.read("shell:wm size; wm density", seconds = 5)) }.getOrDefault(""))
                ?: Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }

        override fun hello(): String {
            val (width, height, density) = screenSize(adb())
            val note = when (options.scope) {
                BridgeScope.WHOLE_PHONE -> "Kapsam: telefonun tamamı. Kişisel verilere dokunmayın."
                else -> "Kapsam: ${policy.allowedApps.joinToString().ifEmpty { "bu oturumda kurulan uygulamalar" }}. ${BridgePolicy.HELP}"
            }
            // Dar kapsamda dosya eşitleme (adb push/pull) yoktur.
            val features = if (options.scope == BridgeScope.WHOLE_PHONE) client?.banner?.get("features")?.split(',')?.minus("delayed_ack")?.joinToString(",") else null
            return JSONObject()
                .put("model", Build.MODEL).put("product", Build.PRODUCT).put("device", Build.DEVICE)
                .put("release", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT).put("patch", Build.VERSION.SECURITY_PATCH)
                .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("screen", "${width}x$height@$density")
                .put("scope", options.scope.name).put("apps", policy.allowedApps.joinToString(","))
                .put("switched", moved).put("ownScreen", displayId != null).put("display", displayId ?: 0)
                .put("until", System.currentTimeMillis() + TimeUnit.HOURS.toMillis(options.hours.toLong()))
                .put("features", features ?: "shell_v2,cmd")
                // Aracın köprüye özgü istekleri (bkz. BridgePolicy.own); eski tarayıcıda alan yoktur.
                .put("own", "tree,text,index,patch,notify,ask").put("app", BuildConfig.VERSION_NAME)
                .put("note", note + displayId?.let { " Ayrı ekran no: $it; tek komutluk input, am start, screencap ve uiautomator dump oraya gider." }.orEmpty())
                .toString()
        }

        @Synchronized
        override fun switchTo(own: Boolean): Boolean {
            val adb = adb()
            if (own && screen == null) screen = ScreenHelper(adb, own = true).takeIf { it.id != null } ?: return false
            val there = screen?.id
            moved = there != null && if (own) move(adb, 0, there) else move(adb, there, 0)
            separate = own
            return true
        }

        /** [from] ekranında görünen uygulamayı [to] ekranına taşır; yeniden açılmaz, kaldığı yerden sürer. */
        private fun move(adb: AdbTransport, from: Int, to: Int): Boolean {
            val (stack, name) = visibleTask(String(adb.read("shell:am stack list", seconds = 5)), from) ?: return false
            val home = context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (name == context.packageName || name == home || name == "com.android.systemui") return false
            if (options.scope != BridgeScope.WHOLE_PHONE && name !in policy.allowedApps) return false
            adb.read("shell:am display move-stack $stack $to", seconds = 5)
            return true
        }

        override fun virtualShot(): ByteArray? {
            adb()
            return screen?.ask(VirtualScreen.SHOT)?.takeIf { it.isNotEmpty() }
        }

        override fun virtualTree(): ByteArray? {
            return helper()?.ask(VirtualScreen.TREE)?.takeIf { it.isNotEmpty() }
        }

        @Synchronized
        private fun helper(): ScreenHelper? {
            val adb = adb()
            if (separate) return screen
            return reader ?: ScreenHelper(adb, own = false).takeIf { it.id != null }?.also { reader = it }
        }

        override fun type(text: String): String? = when (val answer = helper()?.ask(VirtualScreen.TEXT, text)) {
            null -> "yazılamadı"
            else -> String(answer).ifEmpty { null }
        }

        override fun installedApk(packageName: String): File? {
            val paths = String(adb().read("shell:pm path ${BridgePolicy.quote(packageName)}")).lines().filter { it.startsWith("package:") }
            // Parçalı kurulmuş uygulamanın farkı alınmaz; araç tamamını yollar.
            return paths.singleOrNull()?.removePrefix("package:")?.trim()?.let(::File)?.takeIf(File::canRead)
        }

        override fun watch(on: Boolean) {
            watched = on
            runCatching { screen?.watch(on) }
        }

        override fun capturing(on: Boolean) = overlay.capturing(on)

        override fun notify(text: String): Boolean = messages.notify(text)

        override fun ask(text: String, options: List<String>, onAnswer: (String?) -> Unit): () -> Unit {
            val id = messages.ask(text, options, onAnswer)
            return { messages.cancel(id) }
        }

        override fun apkSink(): BridgeHost.ApkSink = object : BridgeHost.ApkSink {
            private val file = File.createTempFile("kopru", ".apk", context.cacheDir)
            private val out = file.outputStream().buffered()

            override val size get() = file.length()
            override fun write(data: ByteArray) = out.write(data)
            override fun close() = out.close()

            override fun finish(): Pair<String, Boolean>? {
                out.close()
                val name = context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName ?: return null
                // Tarayıcı her uygulamayı göremez (paket görünürlüğü); kabuk görür.
                val installed = String(adb().read("shell:pm path ${BridgePolicy.quote(name)}; echo tamam"))
                // Yanıt yarım kaldıysa "kurulu değil" sayılmaz; kurulum reddedilir.
                if ("tamam" !in installed) return null
                return name to ("package:" in installed)
            }

            override fun read(consumer: (ByteArray) -> Unit) = file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    consumer(buffer.copyOf(n))
                }
            }

            override fun discard() {
                runCatching { out.close() }
                file.delete()
            }
        }

        /** Oturum bitince telefon bulunduğu hale döner. */
        override fun release() {
            synchronized(this) { released = true }
            screen?.close()
            reader?.close()
            if (prefs.getBoolean(KEY_OVERLAY, false)) runCatching {
                client?.let {
                    it.read("shell:appops set ${context.packageName} SYSTEM_ALERT_WINDOW default", seconds = 3)
                    prefs.edit { remove(KEY_OVERLAY) }
                }
            }
            val usb = prefs.getString(KEY_USB, null)
            if (prefs.getBoolean(KEY_EXEMPTED, false)) runCatching {
                client?.let {
                    it.read("shell:cmd deviceidle whitelist -${context.packageName}", seconds = 3)
                    prefs.edit { remove(KEY_EXEMPTED) }
                }
            }
            // En sona kalır: hizmeti yeniden başlatır.
            if (usb != null) runCatching {
                client?.let {
                    it.read("shell:$USB_ON_UNLOCK $usb", seconds = 3)
                    prefs.edit { remove(KEY_USB) }
                }
            }
            client?.close()
            client = null
            if (turnedOn) runCatching { Settings.Global.putInt(context.contentResolver, WIRELESS, 0) }
        }

        private fun canChangeSettings() =
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        /** Kabuk yetkisiyle çalışan [VirtualScreen] işlemi; [own] değilse yalnızca ana ekranı okur. */
        private inner class ScreenHelper(adb: AdbTransport, own: Boolean) {
            private val input = PipedInputStream(1024 * 1024)
            private val sink = PipedOutputStream(input)
            private val opened = ArrayBlockingQueue<Int>(1)
            private val answers = LinkedBlockingQueue<ByteArray>()
            private val pipe: AdbPipe
            private val born = SystemClock.elapsedRealtime()
            @Volatile var id: Int? = null
                private set

            init {
                val (wide, high, density) = if (own) screenSize(adb) else Triple(0, 0, 0)
                val apk = BridgePolicy.quote(context.applicationInfo.sourceDir)
                val (width, height) = (wide and 1.inv()) to (high and 1.inv())
                pipe = adb.open(
                    "exec:CLASSPATH=$apk app_process / ${VirtualScreen::class.java.name} $width $height $density ${context.packageName} 2>/dev/null",
                    object : AdbPipeListener {
                        // Boru dolunca bekler; adb okuma döngüsünü tıkamamak için ayrı iş parçacığında yazılır.
                        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
                        override fun onData(data: ByteArray, ack: () -> Unit) = writer.execute { runCatching { sink.write(data); sink.flush(); ack() } }
                        override fun onClose() = writer.execute { runCatching { sink.close() } }.also { writer.shutdown() }
                    },
                )
                thread(name = "kopru-ekran", isDaemon = true) {
                    runCatching { receive() }
                    // İşlem öldü ya da hizmet kapandı. Hemen ölen ekran döngüye girmesin; o, sıradaki komutta denenir.
                    val lived = SystemClock.elapsedRealtime() - born
                    val mine = own && id != null
                    lost()
                    if (mine && !released && lived > REBUILD_AFTER_MS) runCatching { adb() }
                }
                id = opened.poll(ANSWER_SECONDS, TimeUnit.SECONDS)?.takeIf { if (own) it in 1..100_000 else it == 0 }
                if (id == null) close()
            }

            private fun receive() {
                val reader = DataInputStream(input)
                opened.put(reader.readInt())
                while (true) {
                    val kind = reader.readUnsignedByte()
                    val size = reader.readInt()
                    if (size !in 0..MAX_SHOT) return close()
                    val data = ByteArray(size).also(reader::readFully)
                    when (kind) {
                        VirtualScreen.FRAME -> overlay.frame(data)
                        VirtualScreen.TURNED -> overlay.turned(sideways = data.firstOrNull() == 1.toByte())
                        else -> answers.put(data)
                    }
                }
            }

            /** Yanıt gelmezse aracın komutu sonsuza dek beklemesin; sıra şaşacağı için işlem de kapatılır. */
            @Synchronized
            fun ask(what: Int, text: String? = null): ByteArray? {
                val body = text?.toByteArray() ?: ByteArray(0)
                pipe.write(byteArrayOf(what.toByte()) + (if (text == null) body else BridgeProtocol.int(body.size) + body))
                return answers.poll(ANSWER_SECONDS, TimeUnit.SECONDS).also { if (it == null) lost() }
            }

            fun watch(on: Boolean) = pipe.write(byteArrayOf(VirtualScreen.WATCH.toByte(), if (on) 1 else 0))

            private fun lost() {
                close()
                if (reader === this) reader = null
                if (screen === this) screen = null
            }

            fun close() {
                pipe.close()
                runCatching { input.close() }
            }
        }
    }

    companion object {
        private val STACK = Regex("""RootTask id=(\d+) .*displayId=(\d+)""")
        private val TASK = Regex("""taskId=\d+: ([\w.]+)/""")

        /** `am stack list` çıktısında [display] ekranında görünen ilk uygulama: yığının numarası ve paketi. */
        fun visibleTask(list: String, display: Int): Pair<Int, String>? {
            var stack: Int? = null
            for (line in list.lineSequence()) {
                STACK.find(line)?.let { found -> stack = found.groupValues[1].toInt().takeIf { found.groupValues[2].toInt() == display } }
                val name = TASK.find(line)?.groupValues?.get(1) ?: continue
                if ("visible=true" in line) stack?.let { return it to name }
            }
            return null
        }

        /** Ayrı ekran en az bu kadar yaşadıysa kaybolunca kendiliğinden yeniden kurulur. */
        private const val REBUILD_AFTER_MS = 20_000L

        /** Boşsa kullanıcı kendi sunucusunun adresini yazar (bkz. tools/device-bridge/README.md). */
        const val DEFAULT_SERVER = ""
        const val TCP_PORT = 5555

        /** Araç bağlanmazsa bağlantı bu kadar sonra geçersiz olur. */
        private const val WAIT_MINUTES = 30L

        @Suppress("DEPRECATION")
        private const val SCREEN_ON = PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP
        private const val MAX_EVENTS = 300
        private const val MAX_SHOT = 64 * 1024 * 1024
        private const val KEY_PAIRED = "paired"
        /** Pil izni bu köprü tarafından eklendi: oturum bitince kaldırılır, kullanıcının kendi verdiği izne dokunulmaz. */
        private const val KEY_EXEMPTED = "exempted"
        private const val KEY_PORT = "port"

        /** Diğer uygulamaların üstünde görünme iznini bu köprü verdi; oturum bitince geri alınır. */
        private const val KEY_OVERLAY = "overlay"

        /** Kilitte hizmet yeniden başlamasın diye kapatılan "USB varsayılanı"; oturum bitince geri konur. */
        private const val KEY_USB = "usb"
        private const val USB_ON_UNLOCK = "svc usb setScreenUnlockedFunctions"
        private const val ANSWER_SECONDS = 10L
        private const val WIRELESS = "adb_wifi_enabled"

        /** `dumpsys usb` çıktısında kilit açılınca açılan işlevler, `svc usb` komutunun istediği biçimde; yoksa null. */
        fun usbFunctions(dump: String): String? = Regex("screen_unlocked_functions=([A-Za-z0-9_|, ]+)").find(dump)?.groupValues?.get(1)
            ?.lowercase()?.split('|', ',')?.map(String::trim)?.filter { it.isNotEmpty() && it != "none" && it != "0" && it != "charging" && it != "adb" }
            ?.joinToString(",")?.ifEmpty { null }

        /** `wm size` ve `wm density`: değiştirilmişse (Override) son satır geçerlidir. */
        fun parseScreen(text: String): Triple<Int, Int, Int>? {
            val size = Regex("size: (\\d+)x(\\d+)").findAll(text).lastOrNull()?.groupValues ?: return null
            val density = Regex("density: (\\d+)").findAll(text).lastOrNull()?.groupValues ?: return null
            return Triple(size[1].toInt(), size[2].toInt(), density[1].toInt())
        }

        /**
         * Köprünün kapanacağı yüzde; null: hiç kapanmaz. Oturum zaten sınırın altındayken bilerek başlatıldıysa hemen
         * kapanmaz, yalnız telefon kapanmak üzereyken kapanır.
         */
        internal fun batteryStop(limit: Int, atStart: Int): Int? = when {
            limit <= 0 -> null
            atStart > limit -> limit
            else -> minOf(BATTERY_LAST, limit)
        }

        private const val BATTERY_LAST = 5
        private const val BATTERY_CHECK = 30_000L

        /**
         * CVE-2026-0073: Android 14-16'da Mayıs 2026 yamasından önce, kablosuz hata ayıklama açıkken aynı ağdaki biri izinsiz
         * bağlanabiliyordu. Yaması olmayan telefonda köprü açılmaz.
         */
        fun patchIsSafe(sdk: Int, patch: String): Boolean = sdk !in 34..36 || patch >= "2026-05-01"
    }
}
