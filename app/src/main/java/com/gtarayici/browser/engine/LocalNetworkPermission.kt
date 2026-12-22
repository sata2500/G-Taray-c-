package com.gtarayici.browser.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gtarayici.browser.search.LocalHosts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Android 17'den beri ev/iş yeri ağındaki aygıtlara (modem arayüzü, yazıcı, depolama) bağlanmak ayrı bir izin ister;
 * izin yoksa bağlantı yalnızca zaman aşımına uğrar. Böyle bir adres açılınca izin istenir, verilirse sayfa yenilenir.
 * Uygulama açıkken bir kez sorulur. onCreate içinde oluşturulmalıdır.
 */
@SuppressLint("InlinedApi")
class LocalNetworkPermission(private val activity: ComponentActivity, private val reload: () -> Unit) {
    private var asked = false
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) reload()
    }

    /** [urls]: ekrandaki sayfanın adresi. */
    fun watch(urls: Flow<String?>) {
        if (android.os.Build.VERSION.SDK_INT < ANDROID_17) return
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                urls.distinctUntilChanged().collect { url ->
                    if (asked || url == null || !LocalHosts.isLan(url.toUri().host.orEmpty()) || granted()) return@collect
                    asked = true
                    launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                }
            }
        }
    }

    private fun granted() =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val ANDROID_17 = 37
    }
}
