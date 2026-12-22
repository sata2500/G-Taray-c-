package com.gtarayici.browser.downloads.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Telefonun o anki bağlantısı: internet var mı, ölçümsüz (Wi-Fi gibi) mi? */
data class NetworkState(val connected: Boolean, val unmetered: Boolean) {
    /** Bu ayarlarla indirme başlayabilir mi? Değilse neyi bekliyor? */
    fun blocker(wifiOnly: Boolean): WaitReason? = when {
        !connected -> WaitReason.NETWORK
        wifiOnly && !unmetered -> WaitReason.WIFI
        else -> null
    }

    companion object {
        val ONLINE = NetworkState(connected = true, unmetered = true)
    }
}

/** Bekleyen indirmenin neyi beklediği. [RETRY]: internet var ama sunucu bağlantıyı kesti; kısa süre sonra yeniden denenir. */
enum class WaitReason { NETWORK, WIFI, RETRY }

/** Bağlantı değişikliklerini izler (bağlantı kopunca indirmeler bekler, gelince kendiliğinden sürer). */
class DownloadNetwork(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(current())
    val state: StateFlow<NetworkState> = _state.asStateFlow()

    private var registered = false

    fun start() {
        if (registered || manager == null) return
        registered = runCatching {
            manager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        _state.value = from(capabilities)
                    }

                    override fun onLost(network: Network) {
                        _state.value = current()
                    }

                    override fun onUnavailable() {
                        _state.value = NetworkState(connected = false, unmetered = false)
                    }
                },
            )
        }.isSuccess
    }

    private fun current(): NetworkState {
        val capabilities = runCatching { manager?.getNetworkCapabilities(manager.activeNetwork) }.getOrNull()
            ?: return if (manager == null) NetworkState.ONLINE else NetworkState(connected = false, unmetered = false)
        return from(capabilities)
    }

    private fun from(capabilities: NetworkCapabilities) = NetworkState(
        connected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        unmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
    )
}
