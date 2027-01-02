package com.gtarayici.browser.network

import android.content.Context
import android.net.ConnectivityManager
import com.gtarayici.browser.R
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.settings.DnsProvider
import com.gtarayici.browser.ui.feedback.Message
import com.gtarayici.browser.ui.feedback.MessageKind
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Seçilen güvenli DNS gerçekten kullanılıyor mu. */
enum class DnsState {
    OFF,
    CHECKING,
    WORKING,

    /** Hizmete ulaşılamıyor; siteler telefonun kendi DNS'iyle açılıyor. */
    FALLBACK,

    /** Hizmete ulaşılamıyor ve "yalnızca güvenli DNS" açık: siteler açılmaz. */
    FAILED,

    /** Sayfalar VPN'den geçiyor: adresleri VPN sunucusu bulur. */
    VPN,
}

/** Sayfayı açtırmayan DNS filtresi. */
sealed interface DnsBlock {
    val name: String

    /** Site adresi yerine boş adres geldi. */
    data class Certain(override val name: String) : DnsBlock

    /** Hizmet filtre uyguluyor ama engeli onun koyduğu kesin değil. */
    data class Possible(override val name: String) : DnsBlock
}

/**
 * Güvenli DNS'in doğruluğu: motor, seçilen hizmete ulaşamayınca sessizce telefonun DNS'ine döner. Burada motora gerçek bir
 * ad sordurulur; yanıtın güvenli DNS'ten gelip gelmediği ayarlarda ve bir kez iletiyle söylenir.
 */
class SecureDns(
    private val context: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val messenger: Messenger,
    private val overVpn: () -> Boolean,
    private val apply: () -> Unit,
) {
    /** Motorun bir adı nasıl çözdüğü: true güvenli DNS, false telefonun DNS'i, null yanıt yok (bkz. ExtensionManager). */
    var probe: suspend () -> Boolean? = { null }

    private val _state = MutableStateFlow(DnsState.OFF)
    val state: StateFlow<DnsState> = _state.asStateFlow()

    private val _unfiltered = MutableStateFlow(false)

    /** Kullanıcı engel sayfasından "filtresiz DNS ile aç" dedi; uygulama kapanınca biter. */
    val unfiltered: StateFlow<Boolean> = _unfiltered.asStateFlow()

    private var job: Job? = null
    private var warnedFor: String? = null

    /** Motora verilecek adres; güvenli DNS kapalıysa null. */
    fun url(): String? = if (_unfiltered.value) DnsProvider.CLOUDFLARE.url else settings.dohUrl()

    private fun strict() = settings.dnsStrict.value || _unfiltered.value

    private fun providerName(): String =
        if (_unfiltered.value) "Cloudflare" else if (settings.dnsProvider.value == DnsProvider.CUSTOM) hostOf(settings.dohUrl()).orEmpty() else settings.dnsProvider.value.title.substringBefore(" (")

    /** Telefonun ayarlarında girilen özel DNS (ör. dns.nextdns.io); yoksa null. */
    fun phoneDns(): String? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        return runCatching { manager.getLinkProperties(manager.activeNetwork)?.privateDnsServerName }.getOrNull()
    }

    fun setUnfiltered(on: Boolean) {
        if (_unfiltered.value == on) return
        _unfiltered.value = on
        apply()
    }

    /** Ayar ya da ağ değişince çağrılır. Motor yeni hizmete bağlanana kadar birkaç kez sorulur. */
    fun check(wait: Long = FIRST_WAIT_MS) {
        job?.cancel()
        val url = url()
        if (url == null) {
            _state.value = DnsState.OFF
            warnedFor = null
            return
        }
        if (overVpn()) {
            _state.value = DnsState.VPN
            return
        }
        if (_state.value == DnsState.OFF || _state.value == DnsState.VPN) _state.value = DnsState.CHECKING
        job = scope.launch(Dispatchers.Main.immediate) {
            var fallback = false
            for (attempt in 0 until TRIES) {
                delay(if (attempt == 0) wait else RETRY_MS)
                when (probe()) {
                    true -> {
                        _state.value = DnsState.WORKING
                        warnedFor = null
                        return@launch
                    }
                    false -> fallback = true
                    null -> Unit
                }
            }
            if (context.getSystemService(ConnectivityManager::class.java)?.activeNetwork == null) return@launch
            val strict = strict()
            // Yardımcı eklenti hiç yanıt vermediyse bilinmeyen bir şey söylenmez.
            if (!fallback && !strict) return@launch
            _state.value = if (strict) DnsState.FAILED else DnsState.FALLBACK
            if (warnedFor != url) {
                warnedFor = url
                messenger.show(
                    Message(
                        UiText.res(if (strict) R.string.dns_failed_message else R.string.dns_fallback_message, providerName()),
                        kind = MessageKind.Warning,
                        long = true,
                        key = MESSAGE_KEY,
                    ),
                )
            }
        }
    }

    /**
     * Açılamayan sitenin DNS'te engellenip engellenmediği. Telefonun DNS'ine yalnızca motor da onu kullanıyorsa sorulur;
     * güvenli DNS çalışırken site adı dışarı sızmaz.
     */
    fun blockOf(host: String, notFound: Boolean): DnsBlock? {
        if (host.isEmpty() || _unfiltered.value) return null
        if (_state.value == DnsState.WORKING || _state.value == DnsState.CHECKING || strict()) {
            return if (filters(settings.dnsProvider.value)) DnsBlock.Possible(providerName()) else null
        }
        val name = phoneDns()
        val answer = runCatching { lookups.submit<List<InetAddress>> { InetAddress.getAllByName(host).toList() }.get(LOOKUP_MS, TimeUnit.MILLISECONDS) }.getOrNull()
        if (answer != null && answer.isNotEmpty() && answer.all(::isSinkhole)) return DnsBlock.Certain(name ?: context.getString(R.string.dns_phone_name))
        return if (notFound && name != null) DnsBlock.Possible(name) else null
    }

    companion object {
        private const val FIRST_WAIT_MS = 1_500L
        private const val RETRY_MS = 2_000L
        private const val TRIES = 4
        private const val LOOKUP_MS = 400L
        private const val MESSAGE_KEY = "guvenli-dns"
        private val lookups = Executors.newCachedThreadPool { Thread(it, "dns-engel").apply { isDaemon = true } }

        fun hostOf(url: String?): String? = runCatching { URI(url.orEmpty()).host?.lowercase() }.getOrNull()

        /** Filtre uyguladığı bilinen ya da bilinemeyen hizmetler. */
        fun filters(provider: DnsProvider) = provider != DnsProvider.OFF && provider != DnsProvider.CLOUDFLARE

        /** Engelleyen DNS'in verdiği boş adres (0.0.0.0, ::) ya da telefonun kendisi. */
        fun isSinkhole(address: InetAddress) = address.isAnyLocalAddress || address.isLoopbackAddress

        /**
         * Bilinen hizmetlerin sabit adresi: telefondaki DNS filtresi başka DNS hizmetlerinin adını engellese de
         * (ör. NextDNS'in atlatma koruması) tarayıcı seçilen hizmete bağlanabilir. Bilinmeyen hizmette null.
         */
        fun addressOf(url: String?): String? {
            val host = hostOf(url) ?: return null
            return ADDRESSES.firstOrNull { (name, _) -> host == name || host.endsWith(".$name") }?.second
        }

        private val ADDRESSES = listOf(
            "mozilla.cloudflare-dns.com" to "162.159.61.4",
            "dns.quad9.net" to "9.9.9.9",
            "dns.adguard-dns.com" to "94.140.14.14",
            "adblock.dns.mullvad.net" to "194.242.2.3",
            "dns.nextdns.io" to "45.90.28.0",
            "dns.google" to "8.8.8.8",
        )
    }
}
