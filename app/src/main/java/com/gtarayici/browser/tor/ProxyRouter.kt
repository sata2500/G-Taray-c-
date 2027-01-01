package com.gtarayici.browser.tor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow

/**
 * Yardımcı eklentiye verilen yönlendirme. Gizli sekmelerin istekleri [private] kapısına gider. [strict] iken diğer
 * istekler de eklentiye uğrar ve [normal] kapısına (yoksa doğrudan) gönderilir; motorun kendi vekil ayarı ise ölü bir
 * kapıdır, yani eklentinin görmediği hiçbir istek internete çıkamaz. [salt] değişince her site yeni Tor devresi alır.
 */
data class HelperRoute(val private: Int? = null, val normal: Int? = null, val strict: Boolean = false, val salt: String = "")

/**
 * Tarayıcı trafiğinin hangi yerel vekilden geçeceğine tek yerden karar verir: VPN (bütün sekmeler ya da yalnızca gizli
 * sekmeler) ve gizli sekmeler için Tor.
 */
class ProxyRouter(private val setPref: (String, Any) -> Unit, private val clearPref: (String) -> Unit) {
    private var vpnPort: Int? = null
    private var vpnPrivateOnly = false
    private var torPort: Int? = null
    private var salt = ""

    private val _helper = MutableStateFlow(HelperRoute())
    val helper: StateFlow<HelperRoute> = _helper.asStateFlow()

    /** Eklentinin uyguladığını bildirdiği son yönlendirme; bağlantı yoksa null. */
    private val applied = MutableStateFlow<HelperRoute?>(null)

    private val _upstream = MutableStateFlow<Int?>(null)

    /** VPN'in yerel kapısı (kapsamı ne olursa olsun); VPN kapalıysa null, bağlanıyorsa ya da koptuysa [DEAD_PORT]. */
    val upstream: StateFlow<Int?> = _upstream.asStateFlow()

    private val _normal = MutableStateFlow<Int?>(null)

    /** Normal sekmelerin kapısı; VPN kapalıysa ya da yalnızca gizli sekmeler içinse null. */
    val normal: StateFlow<Int?> = _normal.asStateFlow()

    /** Gizli sekmelerin istekleri şu an gitmesi gereken yola yönleniyor mu (yönlendirme yoksa her zaman true). */
    val privateReady: Flow<Boolean> = combine(_helper, applied) { wanted, done -> ready(wanted, done) }
    val isPrivateReady: Boolean get() = ready(_helper.value, applied.value)

    private fun ready(wanted: HelperRoute, done: HelperRoute?) = wanted.private == null || wanted == done

    @Synchronized
    fun vpn(port: Int?, privateOnly: Boolean) {
        vpnPort = port
        vpnPrivateOnly = privateOnly
        _upstream.value = port
        update()
    }

    /** [port]: Tor'un SOCKS kapısı; Tor isteniyor ama bağlı değilse [DEAD_PORT]; Tor kullanılmıyorsa null. */
    @Synchronized
    fun tor(port: Int?, salt: String = this.salt) {
        torPort = port
        this.salt = salt
        update()
    }

    /** Eklenti yönlendirmeyi uyguladı. */
    @Synchronized
    fun onApplied(route: HelperRoute) {
        applied.value = route
        applyPrefs()
    }

    @Synchronized
    fun onHelperLost() {
        applied.value = null
    }

    private fun update() {
        val wide = vpnPort.takeUnless { vpnPrivateOnly }
        _normal.value = wide
        _helper.value = when {
            torPort != null -> HelperRoute(private = torPort, normal = wide, strict = true, salt = salt)
            vpnPrivateOnly -> HelperRoute(private = vpnPort)
            else -> HelperRoute()
        }
        applyPrefs()
    }

    private var lastGlobal: Int? = UNSET
    private var lastStrict: Boolean? = null
    private var lastQuiet: Boolean? = null

    private fun applyPrefs() {
        val wanted = _helper.value
        // Eklenti dinlemeye başlamadan motorun yolu kapatılmaz; yoksa normal sekmeler de bağlanamazdı. O ana kadar gizli
        // sekmelerin yüklemeleri uygulama tarafından bekletilir (bkz. TorGate).
        val strict = wanted.strict && applied.value?.strict == true
        val global = if (strict) DEAD_PORT else vpnPort.takeUnless { vpnPrivateOnly }
        if (global != lastGlobal) {
            lastGlobal = global
            if (global == null) {
                setPref("network.proxy.type", 0)
            } else {
                setPref("network.proxy.socks", "127.0.0.1")
                setPref("network.proxy.socks_port", global)
                setPref("network.proxy.socks_version", 5)
                setPref("network.proxy.socks_remote_dns", true)
                setPref("network.proxy.socks5_remote_dns", true)
                setPref("network.proxy.no_proxies_on", "")
                setPref("network.proxy.type", 1)
            }
        }
        // Tor istenir istenmez: site adını Tor dışından sorabilecek ön hazırlıklar kapatılır, .onion adresleri açılır.
        if (wanted.strict != lastStrict) {
            lastStrict = wanted.strict
            if (wanted.strict) TOR_PREFS.forEach { (name, value) -> setPref(name, value) }
            // İlk çağrıda da temizlenir: uygulama Tor açıkken kapanmışsa değerler Gecko profilinde kalır.
            else TOR_PREFS.keys.forEach(clearPref)
        }
        // Önceden bağlanma sayfaları belirgin hızlandırır ama hangi sekmeden istendiği kesin bilinmez: VPN ya da Tor
        // kullanılırken tümüyle kapalıdır, hiçbir bağlantı tünelin dışından kurulamaz.
        val quiet = wanted.strict || wanted.private != null || vpnPort != null
        if (quiet != lastQuiet) {
            lastQuiet = quiet
            if (quiet) setPref(PRECONNECT, 0) else clearPref(PRECONNECT)
        }
    }

    companion object {
        /** Kimsenin dinlemediği kapı: buraya giden istek başarısız olur, doğrudan internete düşmez. */
        const val DEAD_PORT = 9
        private const val UNSET = -1
        private const val PRECONNECT = "network.http.speculative-parallel-limit"

        val TOR_PREFS: Map<String, Any> = mapOf(
            "network.dns.blockDotOnion" to false,
            "network.proxy.failover_direct" to false,
            // Gecko telefonun kendi adresini (localhost) vekile hiç sormaz: Tor'daki site yerel hizmetleri yoklayabilirdi.
            "network.proxy.allow_hijacking_localhost" to true,
            "network.dns.upgrade_with_https_rr" to false,
            "network.dns.use_https_rr_as_altsvc" to false,
            "security.OCSP.enabled" to 0,
        )
    }
}
