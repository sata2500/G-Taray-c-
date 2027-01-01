package com.gtarayici.browser.watch

import android.content.Context
import com.gtarayici.browser.data.Profile
import com.gtarayici.browser.vpn.ProfileVpnMode
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sayfa izlemenin ana süreçteki yüzü: ekleme, silme, elle denetleme ve arka plan işinin kurulması. */
class PageWatcher(private val context: Context, private val scope: CoroutineScope) {
    private val store by lazy { WatchedPages(context) }
    val pages: StateFlow<List<WatchedPage>> get() = store.pages

    /** Arka plan denetimlerinin yolunu güncel tutar (bkz. [WatchRoute]). */
    fun start(vpnPort: Flow<Int?>, active: Flow<Profile>, rules: Flow<Map<String, ProfileVpnMode>>, profiles: Flow<List<Profile>>) {
        val started = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            combine(vpnPort, active, rules, profiles) { port, profile, ruled, all ->
                WatchRoute(port, profile.id, ruled.keys, all.filter { it.locked }.map { it.id }.toSet())
            }.distinctUntilChanged().collectLatest { route ->
                // Açılışta VPN henüz bağlanmaya başlamamışken "VPN yok" yazılmaz; önceki kayıt geçerli kalır.
                if (route.port == null) delay((STARTUP_MS - (System.currentTimeMillis() - started)).coerceAtLeast(0))
                store.saveRoute(route)
            }
        }
        scope.launch(Dispatchers.IO) {
            delay(STARTUP_MS)
            WatchJob.schedule(context, store.reload())
        }
    }

    suspend fun reload() = io { store.reload() }

    /** Sayfada hangi türlerin izlenebileceğini dener; indirilemiyorsa null. */
    suspend fun probe(url: String): org.jsoup.nodes.Document? = io { runCatching { WatchFetcher.document(url, store.route()?.port) }.getOrNull() }

    suspend fun add(page: WatchedPage, first: Reading) = io {
        val now = System.currentTimeMillis()
        val next = store.update { list -> list + page.copy(id = UUID.randomUUID().toString()).started(first, now) }
        WatchJob.schedule(context, next)
    }

    suspend fun put(page: WatchedPage) = io { WatchJob.schedule(context, store.update { list -> list.filter { it.id != page.id } + page }) }

    suspend fun remove(id: String) = io {
        WatchChecker.dismiss(context, id)
        WatchJob.schedule(context, store.update { list -> list.filter { it.id != id } })
    }

    suspend fun removeProfile(profileId: String) = io {
        WatchJob.schedule(context, store.update { list -> list.filter { it.profileId != profileId } })
    }

    fun seen(id: String) {
        WatchChecker.dismiss(context, id)
        scope.launch(Dispatchers.IO) { store.update { list -> list.map { if (it.id == id) it.copy(unseen = false) else it } } }
    }

    suspend fun checkNow(ids: Set<String>): Int = io { WatchChecker.run(context, onlyDue = false, ids = ids).also { store.reload() } }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        const val STARTUP_MS = 8_000L
    }
}
