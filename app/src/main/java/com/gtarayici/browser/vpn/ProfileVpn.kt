package com.gtarayici.browser.vpn

import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.data.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.store.BrowserStore

/** Bir profilin VPN kuralı. */
sealed interface ProfileVpnMode {
    /** Ayarlardaki genel VPN durumunu izler (varsayılan). */
    data object Global : ProfileVpnMode

    /** Bu profilde VPN hiç kullanılmaz. */
    data object Off : ProfileVpnMode

    /** Bu profil her zaman bu sunucuya bağlanır. */
    data class Server(val serverId: String) : ProfileVpnMode

    fun encode(): String? = when (this) {
        Global -> null
        Off -> OFF
        is Server -> SERVER_PREFIX + serverId
    }

    companion object {
        private const val OFF = "off"
        private const val SERVER_PREFIX = "server:"

        fun decode(value: String?): ProfileVpnMode = when {
            value == null -> Global
            value == OFF -> Off
            value.startsWith(SERVER_PREFIX) && value.length > SERVER_PREFIX.length -> Server(value.removePrefix(SERVER_PREFIX))
            else -> Global
        }
    }
}

/**
 * Her profilin VPN kuralını saklar ve etkin profil değişince uygular.
 *
 * Gecko'da vekil ayarı tüm tarayıcı için tektir; profil sekmeleri ayrı ayrı yönlendirilemez (yardımcı eklentinin
 * `proxy.onRequest` olayı GeckoView kapsayıcı sekmelerinde yanlış kapsayıcıyı bildiriyor). Bu yüzden kural, etkin
 * profil seçildiğinde uygulanır ve yol değişince diğer profillerin sekmeleri askıya alınır: arka planda kalan bir
 * sekme yeni profilin bağlantısını kullanmaz, profile geri dönülünce kendi kuralıyla yeniden yüklenir.
 */
class ProfileVpn(
    context: Context,
    private val vpn: VpnManager,
    private val store: BrowserStore,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("gtarayici_profile_vpn", Context.MODE_PRIVATE)

    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<Map<String, ProfileVpnMode>> = _rules.asStateFlow()

    fun modeFor(profileId: String): ProfileVpnMode = _rules.value[profileId] ?: ProfileVpnMode.Global

    fun set(profileId: String, mode: ProfileVpnMode) {
        prefs.edit {
            val encoded = mode.encode()
            if (encoded == null) remove(profileId) else putString(profileId, encoded)
        }
        _rules.value = if (mode == ProfileVpnMode.Global) _rules.value - profileId else _rules.value + (profileId to mode)
    }

    fun remove(profileId: String) = set(profileId, ProfileVpnMode.Global)

    /**
     * Etkin profili izler ve kuralını uygular; uygulama açılışında da ilk kural buradan uygulanır (önceki
     * `VpnManager.restore()` çağrısının yerini alır).
     */
    fun start(active: StateFlow<Profile>) {
        var lastRoute: String? = null
        var first = true
        scope.launch {
            combine(active, _rules, vpn.servers) { profile, rules, servers ->
                val mode = rules[profile.id] ?: ProfileVpnMode.Global
                // Silinmiş bir sunucuya bağlı kural genel ayara düşer.
                val effective = if (mode is ProfileVpnMode.Server && servers.none { it.id == mode.serverId }) ProfileVpnMode.Global else mode
                profile to effective
            }.distinctUntilChanged().collect { (profile, mode) ->
                val route = vpn.applyForProfile(mode, retries = if (first) RESTORE_RETRIES else 0)
                if (!first && route != lastRoute) suspendOtherProfiles(profile)
                lastRoute = route
                first = false
            }
        }
    }

    private fun suspendOtherProfiles(profile: Profile) {
        store.state.tabs
            .filter { it.contextId != profile.contextId && it.engineState.engineSession != null }
            .forEach { store.dispatch(EngineAction.SuspendEngineSessionAction(it.id)) }
    }

    private fun load(): Map<String, ProfileVpnMode> =
        prefs.all.mapNotNull { (key, value) ->
            (value as? String)?.let { key to ProfileVpnMode.decode(it) }?.takeIf { it.second != ProfileVpnMode.Global }
        }.toMap()

    private companion object {
        const val RESTORE_RETRIES = 2
    }
}
