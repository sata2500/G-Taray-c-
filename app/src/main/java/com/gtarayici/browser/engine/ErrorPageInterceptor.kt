package com.gtarayici.browser.engine

import android.content.Context
import android.net.Uri
import com.gtarayici.browser.R
import com.gtarayici.browser.links.LinkRequest
import com.gtarayici.browser.search.LocalHosts
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.theme.appColorScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.request.ErrorType
import mozilla.components.concept.engine.request.RequestInterceptor

/**
 * Sayfa yüklenemediğinde (alan adı bulunamadı, bağlantı yok, güvenli site yok…) motorun boş kalmaması için
 * uygulamanın kendi hata sayfasını (assets/hata) gösterir. Bu yakalayıcı olmadan GeckoView önceki sayfada kalır ve
 * kullanıcı hiçbir geri bildirim almaz (ör. QR koduyla açılan bir adres sessizce başarısız olur).
 *
 * Hata sayfası gösterilen adresler [failedUrls] içinde tutulur: arayüz bu adreslerde çeviri önerisini ve okuma
 * simgesini gizler.
 */
class ErrorPageInterceptor(
    private val context: Context,
    private val dark: () -> Boolean = { false },
    private val look: () -> com.gtarayici.browser.settings.PrivateLook,
    /** Bu oturumun trafiği VPN'den mi geçiyor: hata sunucudan kaynaklanıyor olabilir. */
    private val overVpn: (EngineSession) -> Boolean = { false },
    private val overTor: (EngineSession) -> Boolean = { false },
    private val isPrivate: (EngineSession) -> Boolean = { false },
    /** VPN üzerinden açılan sayfa bağlantı hatası verdi: VPN sunucusu yeniden sınanır. */
    private val onNetworkError: () -> Unit = {},
    /** Yüklenmeden önce bakılanlar: şüpheli bağlantı uyarısı ve bağlantıyı açabilen uygulamalar. */
    private val beforeLoad: (EngineSession, LinkRequest) -> RequestInterceptor.InterceptionResponse? = { _, _ -> null },
    /** Site DNS filtresinde mi takıldı (oturum, site adı, "ad bulunamadı" hatası mı). */
    private val dnsBlock: (EngineSession, String, Boolean) -> com.gtarayici.browser.network.DnsBlock? = { _, _, _ -> null },
    /** "Yalnızca güvenli DNS" açık ve hizmete ulaşılamıyor. */
    private val dnsFailed: () -> Boolean = { false },
    /** Sayfanın saklanmış kopyasını açan adres; kopya yoksa null. */
    private val savedCopy: (String) -> String? = { null },
    /** Tehlikeli site sayfasındaki "Yine de aç" düğmesinin adresi. */
    private val passFor: (String) -> String? = { null },
) : RequestInterceptor {
    private val failed = MutableStateFlow<Set<String>>(emptySet())
    val failedUrls: StateFlow<Set<String>> = failed.asStateFlow()

    // Adres çubuğundan yapılan yüklemeler de görülsün (yeniden deneme başarılı olunca işaret kalkar).
    override fun interceptsAppInitiatedRequests(): Boolean = true

    override fun onLoadRequest(
        engineSession: EngineSession,
        uri: String,
        lastUri: String?,
        hasUserGesture: Boolean,
        isSameDomain: Boolean,
        isRedirect: Boolean,
        isDirectNavigation: Boolean,
        isSubframeRequest: Boolean,
    ): RequestInterceptor.InterceptionResponse? {
        if (!isSubframeRequest && uri in failed.value) failed.update { it - uri }
        return beforeLoad(
            engineSession,
            LinkRequest(
                url = uri,
                from = lastUri,
                gesture = hasUserGesture,
                redirect = isRedirect,
                direct = isDirectNavigation,
                subframe = isSubframeRequest,
                private = false,
            ),
        )
    }

    override fun onErrorRequest(
        session: EngineSession,
        errorType: ErrorType,
        uri: String?,
    ): RequestInterceptor.ErrorResponse {
        if (uri != null) failed.update { (it + uri).toList().takeLast(MAX_TRACKED).toSet() }
        // Yalnızca hata türü yazılır; adres (gizli sekme olabilir) kayda girmez.
        com.gtarayici.browser.diagnostics.Diagnostics.log("yüklenemedi (${errorType.name})", "sayfa")
        // Bağlantı yokken motor "alan adı bulunamadı" der; kullanıcı adresi yanlış yazdığını sanmasın.
        val type = if (errorType == ErrorType.ERROR_UNKNOWN_HOST && !online()) ErrorType.ERROR_OFFLINE else errorType
        return RequestInterceptor.ErrorResponse(page(session, type, uri.orEmpty()))
    }

    private fun online(): Boolean =
        context.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork != null

    private fun page(session: EngineSession, type: ErrorType, uri: String): String {
        val text = ErrorPageText.of(type)
        val params = linkedMapOf(
            "baslik" to context.getString(text.title),
            "aciklama" to context.getString(text.body),
            "adres" to UrlInput.host(uri),
            "simge" to text.icon,
            "kod" to type.name.removePrefix("ERROR_"),
            "yeniden" to context.getString(R.string.errpage_retry),
            "renkler" to colors(isPrivate(session)),
        )
        if (text.network && overTor(session)) {
            params["not"] = context.getString(R.string.errpage_tor_note)
        } else if (text.network && overVpn(session)) {
            params["not"] = context.getString(R.string.errpage_vpn_note)
            onNetworkError()
        }
        explainDns(session, type, uri, params)
        if (text.network) {
            savedCopy(uri)?.let {
                params["saklanan"] = it
                params["saklananyazi"] = context.getString(R.string.errpage_saved)
            }
        }
        if (type == ErrorType.ERROR_HTTPS_ONLY && UNFILTERED_SCHEME !in params["httpadres"].orEmpty()) params["yalnizhttps"] = "1"
        httpAddress(type, uri)?.let { params["httpadres"] = it }
        if ("http" !in params && (type == ErrorType.ERROR_HTTPS_ONLY || "httpadres" in params)) params["http"] = context.getString(R.string.errpage_try_http)
        if (text.icon == ErrorPageText.LOCK || text.dangerous) params["geri"] = context.getString(R.string.errpage_back)
        if (text.dangerous) {
            passFor(uri)?.let { pass ->
                params["devam"] = pass
                params["ayrinti"] = context.getString(R.string.errpage_details)
                params["panel"] = context.getString(R.string.errpage_danger_details, UrlInput.host(uri))
                params["kabul"] = context.getString(R.string.reflex_open_anyway)
            }
        }
        if (type == ErrorType.ERROR_SECURITY_BAD_CERT) {
            params["sertifika"] = "1"
            params["ayrinti"] = context.getString(R.string.errpage_details)
            params["panel"] = context.getString(R.string.errpage_cert_details, UrlInput.host(uri))
            params["kabul"] = context.getString(R.string.errpage_cert_accept)
        }
        return PAGE + params.entries.joinToString("&") { "${it.key}=${Uri.encode(it.value)}" }
    }

    /** Siteyi açtırmayan DNS ise kimin engellediği ve nasıl açılabileceği yazılır. */
    private fun explainDns(session: EngineSession, type: ErrorType, uri: String, params: MutableMap<String, String>) {
        if (type !in DNS_RELATED) return
        val notFound = type == ErrorType.ERROR_UNKNOWN_HOST
        if (notFound && dnsFailed()) {
            params["baslik"] = context.getString(R.string.errpage_dns_down)
            params["aciklama"] = context.getString(R.string.errpage_dns_down_body)
            return
        }
        val host = LocalHosts.hostOf(uri)
        if (LocalHosts.isLocal(host)) return
        when (val block = dnsBlock(session, host, notFound) ?: return) {
            is com.gtarayici.browser.network.DnsBlock.Certain -> {
                params["baslik"] = context.getString(R.string.errpage_dns_blocked)
                params["aciklama"] = context.getString(R.string.errpage_dns_blocked_body, block.name)
                params["simge"] = ErrorPageText.WARNING
                params["kod"] = "DNS_FILTER"
                params -= "yalnizhttps"
            }
            is com.gtarayici.browser.network.DnsBlock.Possible -> {
                // Güvenli sürümü olmayan sitede asıl neden başkadır; kesin değilse karıştırılmaz.
                if (type == ErrorType.ERROR_HTTPS_ONLY) return
                params["not"] = context.getString(R.string.errpage_dns_maybe, block.name)
            }
        }
        params["httpadres"] = "$UNFILTERED_SCHEME:${unfilteredToken(uri)}"
        params["http"] = context.getString(R.string.errpage_dns_open)
    }

    private val unfiltered = LinkedHashMap<String, String>()

    private fun unfilteredToken(uri: String): String = synchronized(unfiltered) {
        val token = java.util.UUID.randomUUID().toString()
        unfiltered[token] = uri
        while (unfiltered.size > MAX_TRACKED) unfiltered.remove(unfiltered.keys.first())
        token
    }

    /** Engel sayfasındaki düğmenin tek kullanımlık anahtarı; siteler üretemez. */
    fun takeUnfiltered(url: String): String? = synchronized(unfiltered) { unfiltered.remove(url.substringAfter(':').trim('/')) }

    /** Hata sayfasının sırasıyla beklediği renkler (bkz. assets/hata/hata.js). */
    private fun colors(private: Boolean): String {
        val scheme = appColorScheme(context, dark(), private, look())
        return listOf(
            scheme.surface, scheme.surfaceContainer, scheme.onSurface, scheme.onSurfaceVariant,
            scheme.primary, scheme.onPrimary, scheme.secondaryContainer, scheme.onSecondaryContainer,
        ).joinToString(",") { color ->
            fun part(value: Float) = "%02x".format((value * 255).toInt().coerceIn(0, 255))
            part(color.red) + part(color.green) + part(color.blue)
        }
    }

    internal companion object {
        private const val MAX_TRACKED = 50
        const val UNFILTERED_SCHEME = "gtarayici-dns"
        private val DNS_RELATED = setOf(
            ErrorType.ERROR_UNKNOWN_HOST, ErrorType.ERROR_CONNECTION_REFUSED, ErrorType.ERROR_NET_RESET,
            ErrorType.ERROR_NET_INTERRUPT, ErrorType.ERROR_NET_TIMEOUT, ErrorType.ERROR_HTTPS_ONLY,
        )
        private const val PAGE = "resource://android/assets/hata/hata.html?"

        private val HTTP_WORTH_TRYING = setOf(
            ErrorType.ERROR_SECURITY_SSL, ErrorType.ERROR_SECURITY_BAD_CERT, ErrorType.ERROR_CONNECTION_REFUSED,
            ErrorType.ERROR_NET_RESET, ErrorType.ERROR_NET_INTERRUPT, ErrorType.ERROR_NET_TIMEOUT,
        )

        /** Yerel ağdaki aygıt https ile açılmadıysa denenecek http adresi; internet sitelerinde önerilmez. */
        fun httpAddress(type: ErrorType, uri: String): String? =
            if (type in HTTP_WORTH_TRYING && uri.startsWith("https://") && LocalHosts.isLocal(LocalHosts.hostOf(uri))) {
                "http://" + uri.removePrefix("https://")
            } else {
                null
            }
    }
}

/** Hata türünün başlığı, ne yapılacağını söyleyen açıklaması ve simgesi. */
internal class ErrorPageText(
    val title: Int,
    val body: Int,
    val icon: String,
    /** Bağlantı hatası: VPN açıksa sayfada ayrıca belirtilir. */
    val network: Boolean = false,
    val dangerous: Boolean = false,
) {
    companion object {
        const val NETWORK = "baglanti"
        const val WARNING = "uyari"
        const val LOCK = "kilit"

        fun of(type: ErrorType): ErrorPageText = when (type) {
            ErrorType.ERROR_OFFLINE, ErrorType.ERROR_NO_INTERNET ->
                ErrorPageText(R.string.errpage_offline, R.string.errpage_offline_body, NETWORK, network = true)
            ErrorType.ERROR_UNKNOWN_HOST ->
                ErrorPageText(R.string.errpage_host, R.string.errpage_host_body, NETWORK, network = true)
            ErrorType.ERROR_NET_TIMEOUT ->
                ErrorPageText(R.string.errpage_timeout, R.string.errpage_timeout_body, NETWORK, network = true)
            ErrorType.ERROR_CONNECTION_REFUSED, ErrorType.ERROR_NET_RESET, ErrorType.ERROR_NET_INTERRUPT,
            ErrorType.ERROR_UNKNOWN_SOCKET_TYPE,
            -> ErrorPageText(R.string.errpage_refused, R.string.errpage_refused_body, NETWORK, network = true)
            // Uygulamada vekil yalnızca VPN içindir.
            ErrorType.ERROR_PROXY_CONNECTION_REFUSED, ErrorType.ERROR_UNKNOWN_PROXY_HOST ->
                ErrorPageText(R.string.errpage_proxy, R.string.errpage_proxy_body, NETWORK)
            ErrorType.ERROR_LOCAL_NETWORK_ACCESS_DENIED ->
                ErrorPageText(R.string.errpage_local, R.string.errpage_local_body, NETWORK)
            ErrorType.ERROR_SECURITY_SSL, ErrorType.ERROR_SECURITY_BAD_CERT, ErrorType.ERROR_BAD_HSTS_CERT ->
                ErrorPageText(R.string.errpage_cert, R.string.errpage_cert_body, LOCK)
            ErrorType.ERROR_HTTPS_ONLY -> ErrorPageText(R.string.errpage_https, R.string.errpage_https_body, LOCK)
            ErrorType.ERROR_SAFEBROWSING_MALWARE_URI, ErrorType.ERROR_SAFEBROWSING_UNWANTED_URI,
            ErrorType.ERROR_SAFEBROWSING_HARMFUL_URI, ErrorType.ERROR_SAFEBROWSING_PHISHING_URI,
            ErrorType.ERROR_HARMFULADDON_URI,
            -> ErrorPageText(R.string.errpage_danger, R.string.errpage_danger_body, WARNING, dangerous = true)
            ErrorType.ERROR_REDIRECT_LOOP -> ErrorPageText(R.string.errpage_loop, R.string.errpage_loop_body, WARNING)
            ErrorType.ERROR_FILE_NOT_FOUND, ErrorType.ERROR_FILE_ACCESS_DENIED ->
                ErrorPageText(R.string.errpage_file, R.string.errpage_file_body, WARNING)
            ErrorType.ERROR_MALFORMED_URI, ErrorType.ERROR_UNKNOWN_PROTOCOL, ErrorType.ERROR_PORT_BLOCKED ->
                ErrorPageText(R.string.errpage_address, R.string.errpage_address_body, WARNING)
            else -> ErrorPageText(R.string.errpage_generic, R.string.errpage_generic_body, WARNING)
        }
    }
}
