package com.gtarayici.browser.tor

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.edit
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.settings.AppSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.privateTabs
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.lib.state.ext.flow
import org.torproject.jni.TorService

sealed interface TorStatus {
    data object Off : TorStatus

    /** [bridge]: ağ engellediği için köprü deneniyor. [vpn]: VPN'in bağlanması bekleniyor. */
    data class Connecting(val progress: Int, val bridge: Boolean = false, val vpn: Boolean = false) : TorStatus
    data class Connected(val bridge: Boolean) : TorStatus

    /** [noBridges]: kendi köprüleri seçili ama geçerli satır yok. */
    data class Failed(val noBridges: Boolean = false) : TorStatus
}

/**
 * Gizli sekmeler için Tor (ayarlardan açılır, varsayılan kapalı).
 *
 * Tor yalnızca gerektiğinde çalışır: açık bir gizli sekme ya da süren bir gizli indirme varken. Bağlı değilken gizli
 * sekmelerin trafiği ölü bir kapıya gider; hiçbir koşulda doğrudan bağlanılmaz. Açık bir VPN varsa Tor onun içinden bağlanır.
 */
class TorManager(
    private val context: Context,
    private val settings: AppSettings,
    private val store: BrowserStore,
    private val router: ProxyRouter,
    private val scope: CoroutineScope,
    private val closePrivateTabs: () -> Unit,
) {
    private val prefs = context.getSharedPreferences("gtarayici_tor", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow<TorStatus>(TorStatus.Off)
    val status: StateFlow<TorStatus> = _status.asStateFlow()

    val enabled: Boolean get() = settings.torPrivate.value

    private data class Want(val enabled: Boolean, val tabs: Boolean, val asked: Boolean, val path: TorPath, val custom: String, val upstream: Int?, val attempt: Int)
    private data class Setup(val path: TorPath, val custom: String, val upstream: Int?)

    private val tabsOpen = MutableStateFlow(false)
    private val demand = MutableStateFlow(false)
    private val attempt = MutableStateFlow(0)

    private var connection: ServiceConnection? = null
    private var control: TorControl? = null

    /** Kitaplığın klasörü. Yolu ondan sorulmaz: sınıfına dokunmak Tor'un yerel kodunu bu sürece de yüklerdi. */
    private val home by lazy { context.getDir("TorService", Context.MODE_PRIVATE) }
    private val socket by lazy { File(home, "data/ControlSocket") }
    private var running: Setup? = null
    private var socksPort: Int? = null
    private val transports by lazy { Transports(File(context.noBackupFilesDir, "tor-pt")) }

    fun start() {
        scope.launch {
            store.flow().map { it.privateTabs.isNotEmpty() }.distinctUntilChanged().collect { open ->
                // Son gizli sekme kapanınca Tor hemen durmaz: oradan başlatılmış bir indirme sürüyor olabilir.
                if (!open && socksPort != null) demand.value = true
                tabsOpen.value = open
            }
        }
        scope.launch {
            // Sekme varken indirme isteğinin gelip gitmesi bağlantıyı etkilemez.
            val needed = combine(tabsOpen, demand) { tabs, asked -> tabs to (asked && !tabs) }
            val how = combine(settings.torPath, settings.torBridges) { path, lines -> path to lines }
            combine(settings.torPrivate, needed, how, router.upstream, attempt) { on, need, (path, lines), upstream, n ->
                Want(on, need.first, need.second, path, lines, upstream, n)
            }.distinctUntilChanged().collectLatest(::apply)
        }
    }

    /**
     * Gizli sekmeden gelen, motor dışı istekler (indirme, video) için kapı; Tor kapalıysa null. Tor çalışmıyorsa
     * başlatılır, bağlanana kadar istek başarısız olur.
     */
    fun portForPrivate(): Int? {
        if (!enabled) return null
        if (!demand.value) demand.value = true
        return socksPort ?: ProxyRouter.DEAD_PORT
    }

    private val _asking = MutableStateFlow<Boolean?>(null)

    /** Açık gizli sekmeler varken istenen değişiklik (true: aç); onay penceresini gösterir. */
    val asking: StateFlow<Boolean?> = _asking.asStateFlow()

    fun request(on: Boolean) {
        if (on == enabled) return
        if (store.state.privateTabs.any { it.content.url != "about:blank" }) _asking.value = on else settings.setTorPrivate(on)
    }

    fun answer(yes: Boolean) {
        val on = _asking.value ?: return
        _asking.value = null
        if (!yes) return
        closePrivateTabs()
        settings.setTorPrivate(on)
    }

    fun retry() {
        attempt.value++
    }

    /** Bütün siteler için yeni devre (yeni çıkış adresi). */
    fun newCircuits() {
        router.tor(socksPort ?: ProxyRouter.DEAD_PORT, java.util.UUID.randomUUID().toString())
        val tor = control ?: return
        scope.launch(Dispatchers.IO) { tor.signal("NEWNYM") }
    }

    private suspend fun apply(want: Want) {
        if (!want.enabled) {
            demand.value = false
            stop()
            router.tor(null)
            _status.value = TorStatus.Off
            return
        }
        if (!want.tabs && !want.asked) {
            stop()
            router.tor(null)
            _status.value = TorStatus.Off
            return
        }
        val setup = Setup(want.path, want.custom, want.upstream)
        if (running != setup || socksPort == null) connect(setup)
        if (socksPort == null) return
        if (want.tabs) return monitor()
        // Yalnızca bir gizli indirme için açıldı: veri akışı bitince istek geri çekilir.
        awaitIdle()
        demand.value = false
    }

    private suspend fun connect(setup: Setup) {
        stop()
        router.tor(ProxyRouter.DEAD_PORT)
        if (setup.upstream == ProxyRouter.DEAD_PORT) {
            _status.value = TorStatus.Connecting(0, vpn = true)
            awaitCancellation()
        }
        val roads = TorConfig.roads(setup.path, setup.custom, setup.upstream != null, prefs.getString(KEY_LAST_GOOD, null))
        if (roads.isEmpty()) {
            _status.value = TorStatus.Failed(noBridges = true)
            return
        }
        for ((index, road) in roads.withIndex()) {
            val bridge = road != TorRoad.Direct
            _status.value = TorStatus.Connecting(0, bridge)
            val port = runCatching { launchTor(road, setup.upstream, patience = if (index == roads.lastIndex) LAST_PATIENCE_MS else FIRST_PATIENCE_MS) }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    Diagnostics.log("başlatılamadı: ${it.javaClass.simpleName}", "tor")
                }.getOrNull()
            if (port != null) {
                socksPort = port
                running = setup
                if (setup.upstream == null) prefs.edit { putString(KEY_LAST_GOOD, road.toString().substringBefore('(')) }
                router.tor(port, java.util.UUID.randomUUID().toString())
                _status.value = TorStatus.Connected(bridge)
                Diagnostics.log("bağlandı${if (bridge) " (köprü)" else ""}", "tor")
                return
            }
            stop()
        }
        Diagnostics.log("bağlanamadı", "tor")
        _status.value = TorStatus.Failed()
    }

    /** Tor'u başlatır ve hazır olunca SOCKS kapısını döndürür; [patience] süresince hiç ilerleme olmazsa null. */
    private suspend fun launchTor(road: TorRoad, upstream: Int?, patience: Long): Int? {
        val bridges = when (road) {
            TorRoad.Direct -> emptyList()
            TorRoad.Snowflake -> listOf(TorConfig.SNOWFLAKE)
            is TorRoad.Bridges -> road.lines
        }
        withContext(Dispatchers.IO) {
            // Uygulama aniden kapandıysa eski Tor'un süreci sürüyor olabilir; ona bağlanılmaz.
            TorControl.open(socket)?.let { finish(it) }
            val ports = transports.start(bridges.mapNotNull(TorConfig::transport).toSet())
            File(home, "torrc").writeText(TorConfig.torrc(bridges, ports, upstream))
        }
        bind()
        var last = -1
        var changed = System.nanoTime()
        while ((System.nanoTime() - changed) / 1_000_000 < patience) {
            val (progress, port) = withContext(Dispatchers.IO) {
                val tor = control ?: TorControl.open(socket)?.also { control = it } ?: return@withContext null to null
                val now = TorConfig.progress(tor.getInfo("status/bootstrap-phase"))
                now to if (now == 100) TorConfig.port(tor.getInfo("net/listeners/socks")) else null
            }
            if (port != null) return port
            if (progress != null && progress != last) {
                last = progress
                changed = System.nanoTime()
                _status.value = TorStatus.Connecting(progress, bridge = road != TorRoad.Direct)
            }
            delay(400)
        }
        Diagnostics.log("ilerlemedi (%$last, ${if (road == TorRoad.Direct) "doğrudan" else "köprü"})", "tor")
        return null
    }

    /** Servis bağlanınca Tor kendi sürecinde (":tor") başlar; denetim bağlantısını [TorControl] kurar. */
    private suspend fun bind() {
        val link = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) = Unit
            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        connection = link
        withContext(Dispatchers.Main) { context.bindService(Intent(context, TorService::class.java), link, Context.BIND_AUTO_CREATE) }
    }

    /** Önce trafik ölü kapıya çevrilir, sonra Tor kapatılır ve gerçekten durması beklenir (aynı klasörü iki Tor kullanamaz). */
    private suspend fun stop() {
        val link = connection ?: return
        socksPort = null
        running = null
        router.tor(ProxyRouter.DEAD_PORT)
        withContext(NonCancellable) {
            withContext(Dispatchers.Main) { runCatching { context.unbindService(link) } }
            connection = null
            withContext(Dispatchers.IO) {
                (control ?: TorControl.open(socket))?.let { finish(it) }
                control = null
                transports.stop()
            }
        }
    }

    private suspend fun finish(tor: TorControl) {
        tor.shutdown()
        withTimeoutOrNull(STOP_MS) { while (TorControl.listening(socket)) delay(100) }
        tor.kill()
    }

    /** Tor beklenmedik biçimde durursa yeniden bağlanır. */
    private suspend fun monitor() {
        var silent = 0
        while (true) {
            delay(CHECK_MS)
            val alive = withContext(Dispatchers.IO) { control?.getInfo("version") } != null
            silent = if (alive) 0 else silent + 1
            if (silent < 2) continue
            Diagnostics.log("durdu, yeniden bağlanıyor", "tor")
            stop()
            attempt.value++
        }
    }

    /** Son gizli sekme kapandı: süren bir gizli indirme olabilir; birkaç dakika boyunca veri akmazsa döner. */
    private suspend fun awaitIdle() {
        var last = -1L
        var quiet = 0
        while (quiet < IDLE_CHECKS) {
            val read = withContext(Dispatchers.IO) { control?.getInfo("traffic/read") }?.toLongOrNull() ?: return
            quiet = if (last >= 0 && read - last < IDLE_BYTES) quiet + 1 else 0
            last = read
            delay(CHECK_MS)
        }
    }

    private companion object {
        const val KEY_LAST_GOOD = "last_good"
        const val FIRST_PATIENCE_MS = 20_000L
        const val LAST_PATIENCE_MS = 75_000L
        const val STOP_MS = 5_000L
        const val CHECK_MS = 15_000L
        const val IDLE_CHECKS = 8
        const val IDLE_BYTES = 200_000L
    }
}

/** Köprülerin taşıma eklentileri (Snowflake, obfs4, WebTunnel); yalnızca köprü kullanılırken yüklenir. */
private class Transports(private val dir: File) {
    private var controller: IPtProxy.Controller? = null
    private var started = emptySet<String>()

    fun start(names: Set<String>): Map<String, Int> {
        if (names.isEmpty()) return emptyMap()
        dir.mkdirs()
        val control = controller ?: IPtProxy.IPtProxy.newController(dir.path, false, false, "ERROR", null).also { controller = it }
        names.forEach { control.start(it, "") }
        started = names
        return names.associateWith { control.port(it).toInt() }
    }

    fun stop() {
        started.forEach { name -> runCatching { controller?.stop(name) } }
        started = emptySet()
    }
}
