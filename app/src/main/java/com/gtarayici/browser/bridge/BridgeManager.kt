package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.URI
import java.util.concurrent.FutureTask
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
    private var session: BridgeSession? = null
    private var phone: PhoneState? = null
    private var screenLock: PowerManager.WakeLock? = null
    private var network: ConnectivityManager.NetworkCallback? = null

    val problem: BridgeProblem? get() = supportProblem()

    fun setOptions(value: BridgeOptions) {
        _options.value = value
        prefs.edit {
            putString("server", value.server)
            putString("scope", value.scope.name)
            putString("apps", value.apps)
            putInt("hours", value.hours)
            putBoolean("own_screen", value.ownScreen)
            putBoolean("without_wifi", value.withoutWifi)
        }
    }

    private fun loadOptions() = BridgeOptions(
        server = prefs.getString("server", null) ?: DEFAULT_SERVER,
        scope = runCatching { BridgeScope.valueOf(prefs.getString("scope", "")!!) }.getOrDefault(BridgeScope.DEBUG_APP),
        apps = prefs.getString("apps", "").orEmpty(),
        hours = prefs.getInt("hours", 2),
        ownScreen = prefs.getBoolean("own_screen", false),
        withoutWifi = prefs.getBoolean("without_wifi", false),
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
            keepAwake(if (_options.value.ownScreen) PowerManager.PARTIAL_WAKE_LOCK else SCREEN_ON, hours * 60L)
            expiry?.cancel()
            expiry = scope.launch { stopAfter(hours * 60L) }
        }
    }

    private suspend fun stopAfter(minutes: Long) {
        val end = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(minutes)
        while (SystemClock.elapsedRealtime() < end) delay(15_000)
        stop()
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

        override fun onAction(text: String, allowed: Boolean) =
            _events.update { (listOf(BridgeEvent(text, allowed, System.currentTimeMillis())) + it).take(MAX_EVENTS) }

        override fun onProblem(error: Exception) {
            val at = error.stackTrace.firstOrNull { "gtarayici" in it.className }
            Diagnostics.log("hata: ${error.javaClass.simpleName} ${at?.fileName}:${at?.lineNumber}", "köprü")
        }

        override fun onEnd(reason: BridgeSession.End) {
            Diagnostics.log("oturum bitti: $reason (kapsam ${options.scope})", "köprü")
            expiry?.cancel()
            session = null
            val used = phone
            phone = null
            releaseScreen()
            unwatchNetwork()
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
        fun release()
    }

    private class BridgeProblemException(val problem: BridgeProblem) : IOException(problem.name)

    /** Köprünün telefondaki ayağı: hata ayıklama hizmetine bağlantı, ayrı ekran ve kurulum dosyası. */
    @RequiresApi(Build.VERSION_CODES.S)
    private inner class Phone(private val options: BridgeOptions) : BridgeHost, PhoneState {
        private val local = LocalAdb(key())
        @Volatile private var client: AdbClient? = null
        @Volatile private var screen: OwnScreen? = null
        private var turnedOn = false
        private var released = false
        lateinit var policy: BridgePolicy
        val displayId: Int? get() = screen?.id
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
            if (options.ownScreen) screen = OwnScreen(client ?: adb).also { if (it.id == null) throw BridgeProblemException(BridgeProblem.OWN_SCREEN) }
        }

        @Synchronized
        override fun adb(): AdbTransport {
            client?.let { return it }
            return connect().also { if (options.ownScreen) screen = OwnScreen(it) }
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

        override fun hello(): String {
            val metrics = context.resources.displayMetrics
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
                .put("screen", "${metrics.widthPixels}x${metrics.heightPixels}@${metrics.densityDpi}")
                .put("scope", options.scope.name).put("apps", policy.allowedApps.joinToString(","))
                .put("ownScreen", displayId != null).put("display", displayId ?: 0)
                .put("until", System.currentTimeMillis() + TimeUnit.HOURS.toMillis(options.hours.toLong()))
                .put("features", features ?: "shell_v2,cmd")
                .put("note", note + displayId?.let { " Ayrı ekran no: $it; tek komutluk input, am start, screencap ve uiautomator dump oraya gider." }.orEmpty())
                .toString()
        }

        override fun virtualShot(): ByteArray? {
            adb()
            return screen?.ask(VirtualScreen.SHOT)
        }

        override fun virtualTree(): ByteArray? {
            adb()
            return screen?.ask(VirtualScreen.TREE)
        }

        override fun apkSink(): BridgeHost.ApkSink = object : BridgeHost.ApkSink {
            private val file = File.createTempFile("kopru", ".apk", context.cacheDir)
            private val out = file.outputStream().buffered()

            override fun write(data: ByteArray) = out.write(data)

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
            if (prefs.getBoolean(KEY_EXEMPTED, false)) runCatching {
                client?.let {
                    it.read("shell:cmd deviceidle whitelist -${context.packageName}", seconds = 3)
                    prefs.edit { remove(KEY_EXEMPTED) }
                }
            }
            client?.close()
            client = null
            if (turnedOn) runCatching { Settings.Global.putInt(context.contentResolver, WIRELESS, 0) }
        }

        private fun canChangeSettings() =
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        /** Kabuk yetkisiyle çalışan [VirtualScreen] işlemi. */
        private inner class OwnScreen(adb: AdbTransport) {
            private val input = PipedInputStream(1024 * 1024)
            private val sink = PipedOutputStream(input)
            private val reader = DataInputStream(input)
            private val pipe: AdbPipe
            val id: Int?

            init {
                val metrics = context.resources.displayMetrics
                val apk = BridgePolicy.quote(context.applicationInfo.sourceDir)
                pipe = adb.open(
                    "exec:CLASSPATH=$apk app_process / ${VirtualScreen::class.java.name} ${metrics.widthPixels and 1.inv()} ${metrics.heightPixels and 1.inv()} ${metrics.densityDpi} 2>/dev/null",
                    object : AdbPipeListener {
                        // Boru dolunca bekler; adb okuma döngüsünü tıkamamak için ayrı iş parçacığında yazılır.
                        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
                        override fun onData(data: ByteArray, ack: () -> Unit) = writer.execute { runCatching { sink.write(data); sink.flush(); ack() } }
                        override fun onClose() = writer.execute { runCatching { sink.close() } }.also { writer.shutdown() }
                    },
                )
                id = answer { reader.readInt().takeIf { it in 1..100_000 } }
                if (id == null) pipe.close()
            }

            @Synchronized
            fun ask(what: Int): ByteArray? = answer {
                pipe.write(byteArrayOf(what.toByte()))
                val size = reader.readInt()
                if (size in 1..MAX_SHOT) ByteArray(size).also(reader::readFully) else null
            }

            /** Yanıt gelmezse aracın komutu sonsuza dek beklemesin; akış da yarım kalacağı için ayrı ekran kapatılır. */
            private fun <T> answer(block: () -> T?): T? {
                val task = FutureTask { block() }
                thread(name = "kopru-ekran", isDaemon = true) { task.run() }
                return runCatching { task.get(10, TimeUnit.SECONDS) }.onFailure { pipe.close(); runCatching { input.close() } }.getOrNull()
            }

            fun close() = pipe.close()
        }
    }

    companion object {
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
        private const val WIRELESS = "adb_wifi_enabled"

        /**
         * CVE-2026-0073: Android 14-16'da Mayıs 2026 yamasından önce, kablosuz hata ayıklama açıkken aynı ağdaki biri izinsiz
         * bağlanabiliyordu. Yaması olmayan telefonda köprü açılmaz.
         */
        fun patchIsSafe(sdk: Int, patch: String): Boolean = sdk !in 34..36 || patch >= "2026-05-01"
    }
}
