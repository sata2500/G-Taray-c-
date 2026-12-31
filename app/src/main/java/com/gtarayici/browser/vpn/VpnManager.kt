package com.gtarayici.browser.vpn

import com.gtarayici.browser.R
import kotlinx.coroutines.flow.update

import android.content.Context
import android.net.ConnectivityManager
import androidx.core.content.edit
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.support.base.log.logger.Logger
import org.json.JSONArray
import org.json.JSONObject

/** Kullanıcının eklediği bir VPN sunucusu. [link] paylaşım bağlantısı, WireGuard metni veya JSON'dur. */
data class VpnServer(
    val id: String,
    val name: String,
    val protocol: String,
    val link: String,
    val username: String = "",
    val password: String = "",
) {
    val isOpenVpn: Boolean get() = protocol == OPENVPN
}

const val OPENVPN = "OpenVPN"

sealed interface VpnStatus {
    data object Off : VpnStatus
    data object Connecting : VpnStatus
    /** [unreachable]: süreç çalışıyor ama son denemede sunucuya ulaşılamadı (trafik geçmiyor). */
    data class Connected(val server: VpnServer, val port: Int, val unreachable: Boolean = false) : VpnStatus
    data class Error(val message: String) : VpnStatus
}

data class VpnTestResult(val ip: String?, val country: String?, val latencyMs: Long)

/**
 * Tarayıcıya özel VPN. Cihaz genelinde VPN izni istemeden, uygulamanın içinde bir sing-box süreci
 * başlatır ve yalnızca tarayıcı trafiğini yerel bir SOCKS5 vekil sunucusu üzerinden geçirir.
 * Diğer uygulamalar ve telefondaki başka VPN'ler etkilenmez.
 *
 * Bağlantı koparsa trafik doğrudan internete düşmez (sızıntıya karşı "kapalı başarısızlık").
 */
class VpnManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val core: VpnCore,
    private val router: com.gtarayici.browser.tor.ProxyRouter,
    /** Gizli sekmeler Tor kullanıyorsa o sekmelerden gelen isteklerin kapısı. */
    private val torPort: () -> Int? = { null },
) {
    private val logger = Logger("VpnManager")
    private val prefs = context.getSharedPreferences("gtarayici_vpn", Context.MODE_PRIVATE)

    /** VPN bağlantıları giriş bilgisi içerir; diskte anahtar deposundaki anahtarla şifreli tutulur. */
    private val serverCipher by lazy { com.gtarayici.browser.passwords.KeystoreLoginCipher() }
    private val workDir = File(context.filesDir, "vpn").apply { mkdirs() }

    private val _servers = MutableStateFlow(loadServers())
    val servers: StateFlow<List<VpnServer>> = _servers.asStateFlow()

    private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Off)
    val status: StateFlow<VpnStatus> = _status.asStateFlow()

    /** Kapalıysa son kullanılan (yoksa ilk) sunucuya bağlanır, açıksa keser. Eklenmiş sunucu yoksa false. */
    fun toggle(): Boolean {
        when (status.value) {
            VpnStatus.Off, is VpnStatus.Error -> connect(
                activeServerId?.let { id -> servers.value.firstOrNull { it.id == id } } ?: servers.value.firstOrNull() ?: return false,
            )
            else -> disconnect()
        }
        return true
    }

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    var activeServerId: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        private set(value) = prefs.edit { putString(KEY_ACTIVE, value) }

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, false)

    private val _privateOnly = MutableStateFlow(prefs.getBoolean(KEY_PRIVATE_ONLY, false))

    /** true ise VPN yalnızca gizli sekmelerde kullanılır; normal sekmeler doğrudan bağlanır. */
    val privateOnly: StateFlow<Boolean> = _privateOnly.asStateFlow()

    /**
     * Gizli sekme indirmelerinin geçeceği kapı: Tor ya da yalnızca gizli sekmelerde VPN. null: gizli sekmeler için ayrı
     * yönlendirme yok.
     */
    fun privatePort(): Int? = torPort() ?: proxyPort.takeIf { _privateOnly.value }

    /** Uygulanan vekil portu (bağlıysa VPN'in yerel portu, bağlantı koptuysa ölü port); kapalıyken null. */
    private var proxyPort: Int? = null

    fun setPrivateOnly(on: Boolean) {
        prefs.edit { putBoolean(KEY_PRIVATE_ONLY, on) }
        _privateOnly.value = on
        routeProxy()
    }

    @Volatile private var process: Process? = null
    private val processLock = Any()

    init {
        // Önceki oturum beklenmedik biçimde kapandıysa kalmış olabilecek giriş bilgileri.
        clearCredentials()
        // Sistem çağrısı olduğu için açılışta ana iş parçacığını bekletmez.
        scope.launch(Dispatchers.Default) { watchNetwork() }
    }

    /**
     * Wi-Fi ile mobil veri arasında geçilince sunucunun adını çözen DNS (bağlanırken o ağdan alınır) artık
     * erişilemez olabilir. Varsayılan ağ değişince VPN sınanır; geçmiyorsa aynı sunucuya yeniden bağlanılır.
     */
    private fun watchNetwork() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: android.net.Network? = null

            override fun onAvailable(network: android.net.Network) {
                val changed = current != null && current != network
                current = network
                if (changed) onNetworkChanged()
            }
        }
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure { logger.warn("Ağ değişimi izlenemiyor", it) }
    }

    private var networkJob: kotlinx.coroutines.Job? = null

    private fun onNetworkChanged() {
        networkJob?.cancel()
        networkJob = scope.launch {
            delay(NETWORK_SETTLE_MS)
            val server = (status.value as? VpnStatus.Connected)?.server ?: return@launch
            val result = test()
            if (result.isSuccess) return@launch markReachable(result)
            if ((status.value as? VpnStatus.Connected)?.server?.id != server.id || targetServerId != server.id) return@launch
            com.gtarayici.browser.diagnostics.Diagnostics.log("ağ değişti, VPN yeniden bağlanıyor", "vpn")
            connect(server, retries = RESTORE_RETRIES, persist = false)
        }
    }

    /**
     * Şu an bağlanılan ya da bağlı olunan sunucu. Genel ayardan ([activeServerId]) farklı olabilir: profilin kendi VPN
     * kuralı varsa o profilin sunucusudur. null: VPN bu oturumda kapalı.
     */
    @Volatile private var targetServerId: String? = null

    /**
     * Etkin profilin VPN kuralını uygular ve kullanılan yolu döndürür (sunucu kimliği ya da VPN yoksa null). Genel
     * ayar değiştirilmez: profilden çıkınca bir sonraki profil kendi kuralını ya da genel ayarı uygular. Uygulama
     * açılışında da bu çağrılır; [retries] açılışta ağ henüz hazır değilse yeniden denemek içindir.
     */
    fun applyForProfile(mode: ProfileVpnMode, retries: Int = 0): String? {
        val target: VpnServer? = when (mode) {
            ProfileVpnMode.Global -> activeServerId?.let { id -> servers.value.firstOrNull { it.id == id } }?.takeIf { enabled }
            ProfileVpnMode.Off -> null
            is ProfileVpnMode.Server -> servers.value.firstOrNull { it.id == mode.serverId }
        }
        if (target == null) {
            // Genel ayar açık ama sunucusu silinmişse genel ayar da kapatılır (eski restore() davranışı).
            if (mode == ProfileVpnMode.Global && enabled) prefs.edit { putBoolean(KEY_ENABLED, false) }
            // Önceki oturumdan ya da önceki profilden kalmış vekil ayarı da temizlenir.
            stopSession()
            return null
        }
        val healthy = _status.value is VpnStatus.Connected || _status.value == VpnStatus.Connecting
        if (targetServerId == target.id && healthy) return target.id
        connect(target, retries, persist = false)
        return target.id
    }

    /**
     * Metni sunuculara çevirir ama kaydetmez (ekleme penceresindeki ön izleme için). OpenVPN yapılandırması
     * tek sunucudur; paylaşım bağlantıları ve abonelik içerikleri birden çok sunucu verebilir.
     */
    fun parse(input: String, username: String = "", password: String = ""): Result<List<VpnServer>> = runCatching {
        if (OpenVpnConfig.looksLike(input)) {
            OpenVpnConfig.sanitize(input) // Desteklenmeyen yapılandırmayı (ör. TAP) eklerken bildir.
            return@runCatching listOf(
                VpnServer(UUID.randomUUID().toString(), OpenVpnConfig.displayName(input), OPENVPN, input.trim(), username.trim(), password),
            )
        }
        val entries = splitInput(input)
        require(entries.isNotEmpty()) { "Bağlantı bulunamadı" }
        entries.map { raw ->
            val parsed = ShareLinkParser.parse(raw)
            VpnServer(UUID.randomUUID().toString(), parsed.name, parsed.protocol, raw)
        }
    }

    /** Seçilen dosyalardan bulunan sunucular; anlaşılmayan ve zaten ekli olan dosya sayıları. */
    class FileImport(val servers: List<VpnServer>, val failed: Int, val existing: Int, val error: Throwable?)

    /** Sağlayıcıların verdiği yapılandırma dosyaları (dosya adı, içerik); sunucunun adı dosyadan alınır. */
    fun parseFiles(files: List<Pair<String, String>>): FileImport {
        val results = files.map { (name, text) ->
            parse(text).map { found -> if (found.size == 1) found.map { it.copy(name = vpnNameFromFile(name) ?: it.name) } else found }
        }
        val known = _servers.value.mapTo(HashSet()) { it.link }
        val found = results.flatMap { it.getOrDefault(emptyList()) }
        val fresh = found.filter { known.add(it.link) }
        return FileImport(fresh, results.count { it.isFailure }, found.size - fresh.size, results.firstNotNullOfOrNull { it.exceptionOrNull() })
    }

    /** Aynı sağlayıcının (aynı sertifika yetkilisi) daha önce eklenmiş sunucusunun giriş bilgileri: yeniden yazılmasın. */
    fun knownCredentials(server: VpnServer): Pair<String, String>? {
        val authority = OpenVpnConfig.authority(server.link) ?: return null
        return _servers.value.firstOrNull { it.isOpenVpn && it.username.isNotBlank() && OpenVpnConfig.authority(it.link) == authority }
            ?.let { it.username to it.password }
    }

    fun add(servers: List<VpnServer>) {
        if (servers.isEmpty()) return
        _servers.value = _servers.value + servers
        saveServers()
    }

    fun addServer(input: String, username: String = "", password: String = ""): Result<VpnServer> =
        parse(input, username, password).map { list -> add(list); list.first() }

    /** Sunucuya kullanıcının verdiği adı verir. */
    fun rename(server: VpnServer, name: String) {
        val clean = name.trim().ifBlank { return }
        _servers.value = _servers.value.map { if (it.id == server.id) it.copy(name = clean) else it }
        saveServers()
        (status.value as? VpnStatus.Connected)?.takeIf { it.server.id == server.id }?.let {
            _status.value = it.copy(server = it.server.copy(name = clean))
        }
    }

    /** "Geri al" ile silinen sunucuyu eski yerine koyar. */
    fun restore(server: VpnServer, index: Int) {
        if (_servers.value.any { it.id == server.id }) return
        _servers.value = _servers.value.toMutableList().apply { add(index.coerceIn(0, size), server) }
        saveServers()
    }

    /**
     * Abonelik adresindeki sunucu listesini indirir (sağlayıcıların verdiği https://… adresi). VPN açıksa
     * indirme VPN üzerinden yapılır.
     */
    suspend fun fetchSubscription(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            // Abonelik sunucu anahtarlarını taşır: şifresiz bağlantıyla indirilmez.
            require(url.startsWith("https://", ignoreCase = true)) { "Abonelik adresi https:// ile başlamalı" }
            val connection = URL(url).openConnection(vpnProxy()) as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "G-Tarayici")
            try {
                check(connection.responseCode == HttpURLConnection.HTTP_OK) { "HTTP ${connection.responseCode}" }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Bağlı sunucuyu test eder ve sonucu o sunucu için hatırlar. */
    suspend fun testActive(): Result<VpnTestResult> {
        val server = (status.value as? VpnStatus.Connected)?.server
        return test().onSuccess { result -> server?.let { rememberTest(it.id, result) } }.also(::markReachable)
    }

    /** Sınamanın sonucuna göre "Bağlı" ile "Sunucuya ulaşılamıyor" arasında geçer. */
    private fun markReachable(result: Result<VpnTestResult>) {
        _status.update { current ->
            if (current is VpnStatus.Connected) current.copy(unreachable = result.isFailure) else current
        }
    }

    @Volatile private var lastCheck = 0L

    /**
     * Bir sayfa VPN üzerinden açılamayınca çağrılır: sunucuya hâlâ ulaşılıyor mu diye bir kez denenir (en fazla
     * 20 saniyede bir). Sunucu kapandıysa VPN ekranı ve araç çubuğu bunu gösterir.
     */
    fun recheck() {
        if (status.value !is VpnStatus.Connected) return
        val now = System.currentTimeMillis()
        if (now - lastCheck < RECHECK_MS) return
        lastCheck = now
        scope.launch { markReachable(test()) }
    }

    /** Her sunucu için son bağlantı testinin sonucu (ülke, gecikme). */
    private val _lastTests = MutableStateFlow(loadTests())
    val lastTests: StateFlow<Map<String, VpnTestResult>> = _lastTests.asStateFlow()

    private fun rememberTest(serverId: String, result: VpnTestResult) {
        _lastTests.value = _lastTests.value + (serverId to result)
        val json = JSONObject()
        _lastTests.value.forEach { (id, r) ->
            json.put(id, JSONObject().put("ip", r.ip).put("country", r.country).put("latency", r.latencyMs))
        }
        prefs.edit { putString(KEY_TESTS, json.toString()) }
    }

    private fun loadTests(): Map<String, VpnTestResult> = runCatching {
        val json = JSONObject(prefs.getString(KEY_TESTS, "{}") ?: "{}")
        json.keys().asSequence().associateWith { id ->
            val o = json.getJSONObject(id)
            VpnTestResult(o.optString("ip").ifBlank { null }, o.optString("country").ifBlank { null }, o.optLong("latency"))
        }
    }.getOrDefault(emptyMap())

    fun removeServer(server: VpnServer) {
        if (activeServerId == server.id) disconnect() else if (targetServerId == server.id) stopSession()
        _servers.value = _servers.value.filterNot { it.id == server.id }
        saveServers()
        if (server.id in _lastTests.value) _lastTests.value = _lastTests.value - server.id
    }

    /**
     * Sunucuya bağlanır. [persist] true ise (kullanıcı VPN ekranından bağlandıysa) genel ayar olarak da kaydedilir;
     * profil kuralı uygulanırken false'tur.
     */
    fun connect(server: VpnServer, retries: Int = 0, persist: Boolean = true) {
        stopProcess()
        targetServerId = server.id
        if (persist) {
            activeServerId = server.id
            prefs.edit { putBoolean(KEY_ENABLED, true) }
        }
        // Bağlantı kurulana kadar trafik ölü porta gider: önceki profilin yolundan ya da doğrudan çıkmaz.
        applyProxy(DEAD_PORT)
        _status.value = VpnStatus.Connecting
        _log.value = emptyList()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { startProcess(server) } }
            result.onSuccess { port ->
                // Bu arada başka bir profile geçildiyse ya da VPN kapatıldıysa bu bağlantı artık kullanılmaz.
                if (targetServerId != server.id) return@onSuccess
                applyProxy(port)
                _status.value = VpnStatus.Connected(server, port)
                // Bağlanınca çıkış ülkesi ve gecikme kendiliğinden ölçülür; kullanıcı ayrıca test etmek zorunda kalmaz.
                test().onSuccess { rememberTest(server.id, it) }.also(::markReachable)
            }.onFailure { error ->
                logger.warn("VPN başlatılamadı", error)
                if (retries > 0 && targetServerId == server.id) {
                    com.gtarayici.browser.diagnostics.Diagnostics.log("bağlanamadı, yeniden deneniyor: ${error.message}", "vpn")
                    applyProxy(DEAD_PORT)
                    kotlinx.coroutines.delay(RETRY_DELAY_MS * (RESTORE_RETRIES - retries + 1))
                    if (targetServerId == server.id && _status.value == VpnStatus.Connecting) connect(server, retries - 1, persist = false)
                    return@onFailure
                }
                if (targetServerId != server.id) return@onFailure
                // Zaman aşımına uğrayan çekirdek arkada çalışmaya devam etmesin.
                stopProcess()
                // Kapalı başarısızlık: vekil ayarı ölü bir porta yönlendirilir, trafik sızmaz.
                applyProxy(DEAD_PORT)
                _status.value = VpnStatus.Error(com.gtarayici.browser.ui.feedback.HumanErrors.detail(error))
            }
        }
    }

    fun disconnect() {
        prefs.edit { putBoolean(KEY_ENABLED, false) }
        stopSession()
    }

    /** Bağlantıyı bu oturum için kapatır; genel ayara dokunmaz. */
    private fun stopSession() {
        targetServerId = null
        stopProcess()
        clearProxy()
        _status.value = VpnStatus.Off
    }

    /**
     * Java ağ istekleri (ör. YouTube indirici) için vekil; VPN kapalıysa doğrudan bağlantı. [private]: istek gizli
     * sekmeden mi geldi.
     */
    fun javaProxy(private: Boolean = true): Proxy {
        if (private) torPort()?.let { return Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", it)) }
        return vpnProxy(private)
    }

    private fun vpnProxy(private: Boolean = true): Proxy {
        // VPN yalnızca gizli sekmelerdeyse normal sekmeden başlatılan işler (ör. YouTube indirmesi) doğrudan bağlanır.
        if (_privateOnly.value && !private) return Proxy.NO_PROXY
        val connected = status.value as? VpnStatus.Connected ?: return if (targetServerId != null) blackhole() else Proxy.NO_PROXY
        return Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", connected.port))
    }

    /** VPN üzerinden çıkış IP'sini ve gecikmeyi ölçer. */
    suspend fun test(): Result<VpnTestResult> = withContext(Dispatchers.IO) {
        runCatching {
            val started = System.currentTimeMillis()
            val connection = URL("https://cloudflare.com/cdn-cgi/trace").openConnection(vpnProxy()) as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val values = body.lines().filter { it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }
            VpnTestResult(values["ip"], values["loc"], System.currentTimeMillis() - started)
        }
    }

    // --- Süreç yönetimi ------------------------------------------------------------------

    private suspend fun startProcess(server: VpnServer): Int =
        if (server.isOpenVpn) startOpenVpn(server) else startSingBox(server)

    /**
     * OpenVPN: gerçek OpenVPN istemcisi + kullanıcı alanı ağ yığını köprüsü. Köprü, bağlantı kurulunca
     * "GTOVPN READY" yazar; kimlik hatası "GTOVPN AUTH_FAILED" olarak bildirilir.
     */
    private suspend fun startOpenVpn(server: VpnServer): Int {
        val bridge = core.binary(VpnCore.OPENVPN_BRIDGE)
        val openvpn = core.binary(VpnCore.OPENVPN)
        check(bridge != null && openvpn != null) { context.getString(R.string.vpn_core_missing_error) }
        val dir = File(workDir, "openvpn").apply { deleteRecursively(); mkdirs() }
        val config = File(dir, "config.ovpn").apply { writeText(OpenVpnConfig.sanitize(server.link)) }
        val auth = File(dir, "auth.txt")
        if (OpenVpnConfig.needsCredentials(server.link)) {
            check(server.username.isNotBlank()) { "Bu OpenVPN sunucusu kullanıcı adı ve parola istiyor" }
            auth.writeText(server.username + "\n" + server.password + "\n")
            auth.setReadable(false, false)
            auth.setReadable(true, true)
        }
        val port = ServerSocket(0).use { it.localPort }
        val ready = kotlinx.coroutines.CompletableDeferred<Result<Int>>()
        val command = buildList {
            add(bridge.absolutePath)
            add("-openvpn"); add(openvpn.absolutePath)
            add("-config"); add(config.absolutePath)
            add("-workdir"); add(dir.absolutePath)
            add("-socks"); add("127.0.0.1:$port")
            if (auth.exists()) { add("-auth"); add(auth.absolutePath) }
        }
        launch(server, command) { line ->
            when {
                line.startsWith("GTOVPN READY") -> ready.complete(Result.success(port))
                line.startsWith("GTOVPN AUTH_FAILED") -> ready.complete(Result.failure(IllegalStateException("Kullanıcı adı veya parola hatalı")))
                line.startsWith("GTOVPN FATAL") -> ready.complete(Result.failure(IllegalStateException(line.removePrefix("GTOVPN FATAL").trim())))
                line.startsWith("GTOVPN EXIT") -> ready.complete(Result.failure(IllegalStateException(lastError() ?: "OpenVPN durdu")))
            }
        }
        return kotlinx.coroutines.withTimeoutOrNull(OPENVPN_TIMEOUT_MS) { ready.await() }?.getOrThrow()
            ?: error("OpenVPN sunucusuna bağlanılamadı (zaman aşımı)")
    }

    private fun lastError(): String? =
        log.value.lastOrNull { it.contains("AUTH_FAILED") || it.contains("FATAL") || it.contains("ERROR") || it.contains("error", true) }

    /** Süreci başlatır, çıktısını günlüğe yazar ve beklenmedik şekilde durursa sızıntıyı engeller. */
    private fun launch(server: VpnServer, command: List<String>, onLine: (String) -> Unit = {}): Process {
        val started = synchronized(processLock) {
            // Hazırlık sürerken başka sunucuya geçildi ya da VPN kapatıldı: sahipsiz bir çekirdek başlatılmaz.
            check(targetServerId == server.id) { "Bağlantı iptal edildi" }
            process?.destroy()
            ProcessBuilder(command).redirectErrorStream(true).start().also { process = it }
        }
        Thread {
            // Bağlantı kesilirken süreç kapatılınca okuma "read interrupted by close()" ile biter; bu beklenen bir
            // durumdur. Yakalanmazsa bu iş parçacığı uygulamayı çökertiyordu ("Bağlantıyı kes").
            runCatching {
                started.inputStream.bufferedReader().forEachLine { line ->
                    appendLog(line)
                    onLine(line)
                }
            }
            val code = runCatching { started.waitFor() }.getOrDefault(-1)
            onLine("GTOVPN EXIT")
            if (process === started) {
                process = null
                scope.launch {
                    applyProxy(DEAD_PORT)
                    _status.value = VpnStatus.Error(lastError() ?: "VPN çekirdeği durdu (kod $code)")
                }
            }
        }.apply { isDaemon = true }.start()
        return started
    }

    private suspend fun startSingBox(server: VpnServer): Int {
        val binary = core.binary(VpnCore.SING_BOX)
        checkNotNull(binary) { context.getString(R.string.vpn_core_missing_error) }
        val port = ServerSocket(0).use { it.localPort }
        val config = File(workDir, "config.json")
        config.writeText(buildConfig(server, port, systemDns()).toString(2))

        val started = launch(server, listOf(binary.absolutePath, "--disable-color", "run", "-c", config.absolutePath, "-D", workDir.absolutePath))

        // Yerel port dinlemeye başlayana kadar bekle.
        repeat(50) {
            if (!started.isAlive) error(log.value.lastOrNull() ?: "VPN çekirdeği başlatılamadı")
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) {
                // Çekirdek yapılandırmayı okudu; sunucu bilgileri şifresiz dosyada beklemesin.
                config.delete()
                return port
            }
            delay(100)
        }
        error("VPN çekirdeği yanıt vermedi")
    }

    private fun stopProcess() {
        synchronized(processLock) {
            process?.destroy()
            process = null
        }
        clearCredentials()
    }

    /** Çekirdeğe verilen yapılandırma giriş bilgilerini şifresiz içerir; iş bitince diskte bırakılmaz. */
    private fun clearCredentials() {
        File(workDir, "config.json").delete()
        File(workDir, "openvpn/auth.txt").delete()
        File(workDir, "openvpn/config.ovpn").delete()
    }

    private fun appendLog(line: String) {
        if ("packages.xml" in line) return // çekirdeğin zararsız, hep çıkan uyarısı
        // Çekirdek, kullanıcı adını kendi günlüğüne açık yazar; ekranda ve bildirimlerde görünmesin.
        val user = _servers.value.firstOrNull { it.id == targetServerId }?.username.orEmpty()
        val safe = if (user.length > 2) line.replace(user, "•••") else line
        _log.value = (_log.value + safe).takeLast(MAX_LOG_LINES)
    }

    private fun applyProxy(port: Int) {
        proxyPort = port
        routeProxy()
    }

    /** Vekili tüm tarayıcıya ya da (ayara göre) yalnızca gizli sekmelere uygular. */
    private fun routeProxy() = router.vpn(proxyPort, _privateOnly.value)

    private fun clearProxy() {
        proxyPort = null
        routeProxy()
    }

    private fun blackhole() = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", DEAD_PORT))

    private fun systemDns(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val servers = runCatching { cm?.getLinkProperties(cm.activeNetwork)?.dnsServers }.getOrNull().orEmpty()
        return servers.firstOrNull { it is Inet4Address }?.hostAddress ?: FALLBACK_DNS
    }

    // --- Kalıcılık -----------------------------------------------------------------------

    private fun splitInput(input: String): List<String> = splitVpnInput(input)

    private fun loadServers(): List<VpnServer> = runCatching {
        val sealed = prefs.getString(KEY_SERVERS_SEALED, null)
        val text = if (sealed != null) {
            serverCipher.decrypt(sealed)
        } else {
            // Eski sürümlerden kalan şifresiz liste: okunur ve hemen şifreli biçime taşınır.
            val plain = prefs.getString(KEY_SERVERS, null)
            if (plain != null) {
                runCatching { serverCipher.encrypt(plain) }.onSuccess { sealedNow ->
                    prefs.edit { putString(KEY_SERVERS_SEALED, sealedNow).remove(KEY_SERVERS) }
                }
            }
            plain ?: "[]"
        }
        val array = JSONArray(text)
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            VpnServer(
                o.getString("id"),
                o.getString("name"),
                o.getString("protocol"),
                o.getString("link"),
                o.optString("username"),
                o.optString("password"),
            )
        }
    }.getOrDefault(emptyList())

    private fun saveServers() {
        val array = JSONArray()
        _servers.value.forEach {
            array.put(
                JSONObject().put("id", it.id).put("name", it.name).put("protocol", it.protocol).put("link", it.link)
                    .put("username", it.username).put("password", it.password),
            )
        }
        val text = array.toString()
        val sealed = runCatching { serverCipher.encrypt(text) }
            .onFailure { com.gtarayici.browser.diagnostics.Diagnostics.log("VPN listesi şifrelenemedi: ${it.javaClass.simpleName}", "vpn") }
            .getOrNull()
        prefs.edit {
            if (sealed != null) {
                putString(KEY_SERVERS_SEALED, sealed)
                remove(KEY_SERVERS)
            } else {
                putString(KEY_SERVERS, text)
            }
        }
    }

    companion object {
        /** Ağ değişince yeni bağlantının oturması için beklenen süre. */
        private const val NETWORK_SETTLE_MS = 2_000L
        private const val RECHECK_MS = 20_000L
        private const val KEY_SERVERS = "servers"
        private const val KEY_SERVERS_SEALED = "servers_sealed"
        private const val RESTORE_RETRIES = 2
        private const val RETRY_DELAY_MS = 2_000L
        private const val KEY_ACTIVE = "active"
        private const val KEY_TESTS = "last_tests"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PRIVATE_ONLY = "private_only"
        private const val MAX_LOG_LINES = 200
        private const val DEAD_PORT = com.gtarayici.browser.tor.ProxyRouter.DEAD_PORT
        private const val FALLBACK_DNS = "1.1.1.1"
        private const val OPENVPN_TIMEOUT_MS = 60_000L

        /** sing-box yapılandırması: yerel "mixed" (SOCKS5/HTTP) giriş, seçilen sunucu çıkış. */
        fun buildConfig(server: VpnServer, port: Int, dnsServer: String): JSONObject {
            val parsed = ShareLinkParser.parse(server.link)
            val proxy = JSONObject(parsed.json.toString()).put("tag", "proxy")
            val config = JSONObject()
                .put("log", JSONObject().put("level", "warn").put("timestamp", false))
                .put(
                    "dns",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(JSONObject().put("type", "udp").put("tag", "bootstrap").put("server", dnsServer)),
                    ),
                )
                .put(
                    "inbounds",
                    JSONArray().put(
                        JSONObject().put("type", "mixed").put("tag", "local-in").put("listen", "127.0.0.1").put("listen_port", port),
                    ),
                )
                .put(
                    "route",
                    JSONObject()
                        .put("final", "proxy")
                        .put("default_domain_resolver", JSONObject().put("server", "bootstrap")),
                )
            val direct = JSONObject().put("type", "direct").put("tag", "direct")
            if (parsed.isEndpoint) {
                // WireGuard adları kendisi çözemez, çekirdek ona hazır IP verir. Tünelin içinden sorulmazsa ziyaret
                // edilen adlar VPN dışından, operatörün DNS'inden çözülüyordu.
                val dns = config.getJSONObject("dns")
                dns.getJSONArray("servers").put(
                    JSONObject().put("type", "udp").put("tag", "tunnel").put("server", parsed.dns ?: "1.1.1.1").put("detour", "proxy"),
                )
                dns.put("final", "tunnel")
                val addresses = parsed.json.optJSONArray("address")
                if (addresses != null && (0 until addresses.length()).none { ':' in addresses.optString(it) }) dns.put("strategy", "ipv4_only")
                config.put("endpoints", JSONArray().put(proxy))
                config.put("outbounds", JSONArray().put(direct))
            } else {
                config.put("outbounds", JSONArray().put(proxy).put(direct))
            }
            return config
        }
    }
}
