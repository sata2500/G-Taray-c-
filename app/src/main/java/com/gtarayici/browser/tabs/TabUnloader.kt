package com.gtarayici.browser.tabs

import com.gtarayici.browser.settings.AppSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.action.UndoAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore

/**
 * Uzun süredir açılmayan sekmeleri bellekten boşaltır ("uyutur"). Sekme listede kalır; dokununca
 * kaldığı yerden yeniden yüklenir. Çok sekme açıkken RAM ve pil tasarrufu sağlar.
 * Telefonun belleği daralınca daha erken davranılır ([Memory]): Android 14'ten beri açık uygulamalara "bellek azaldı"
 * uyarısı gönderilmediğinden durum buradan sorulur. Arka planda yüklü duran sekme sayısı da telefona göre sınırlıdır.
 * Seçili sekme ve medya oynatan/duraklatılmış sekmeler hiçbir zaman uyutulmaz.
 */
class TabUnloader(
    private val store: BrowserStore,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    /** Pil tasarrufunda sekmeler çok daha erken uyutulur. */
    private val savingBattery: () -> Boolean,
    private val memory: () -> Memory,
) {
    /** Telefonun bellek durumu ve arka planda en çok kaç sekmenin yüklü kalacağı. */
    data class Memory(val low: Boolean, val tight: Boolean, val maxLoaded: Int)

    /** Sekmenin son görüldüğü an: motor yalnızca sekmeye girişi kaydeder, uzun okunan sekme ayrılır ayrılmaz eski sayılırdı. */
    private val seen = HashMap<String, Long>()

    /**
     * [leaving]: uygulama ekrandan çekiliyor. Sistem süreci birazdan dondurur, dakikalık denetim bir daha çalışmaz;
     * sınırı aşan sekmeler bu yüzden hemen uyutulur ve sistem tarayıcıyı kapatmak zorunda kalmaz.
     */
    fun checkNow(leaving: Boolean = false) {
        val now = System.currentTimeMillis()
        store.state.selectedTabId?.let { seen[it] = now }
        if (!settings.unloadInactiveTabs.value) return
        seen.keys.retainAll(store.state.tabs.mapTo(HashSet()) { it.id })
        val memory = memory()
        (candidates(store.state, now, waitFor(memory, savingBattery()), seen) + overLimit(store.state, now, memory.maxLoaded, seen, leaving)).distinct().forEach {
            store.dispatch(EngineAction.SuspendEngineSessionAction(it))
        }
    }

    fun start() {
        scope.launch {
            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                checkNow()
                if (settings.closeEmptyTabs.value) closeEmpty()
            }
        }
    }

    /** Kullanıcı bir şey kapatmadı: "Geri al" gösterilmez. Kendi kapattığı sekmeyi geri alabilecekken beklenir. */
    private fun closeEmpty() {
        if (store.state.undoHistory.tabs.isNotEmpty()) return
        val empty = emptyTabs(store.state, System.currentTimeMillis())
        if (empty.isEmpty()) return
        store.dispatch(TabListAction.RemoveTabsAction(empty))
        store.dispatch(UndoAction.ClearRecoverableTabs(store.state.undoHistory.tag ?: return))
    }

    companion object {
        private val CHECK_INTERVAL_MS = TimeUnit.MINUTES.toMillis(1)
        val INACTIVE_AFTER_MS = TimeUnit.MINUTES.toMillis(30)

        val SAVING_AFTER_MS = TimeUnit.MINUTES.toMillis(5)

        /** Bellek darken sekme bu süreden sonra, bitmek üzereyken ise hemen denecek kadar kısa sürede uyutulur. */
        private val TIGHT_AFTER_MS = TimeUnit.MINUTES.toMillis(5)
        private val LOW_AFTER_MS = TimeUnit.SECONDS.toMillis(30)
        private val LIMIT_AFTER_MS = TimeUnit.MINUTES.toMillis(2)

        internal fun waitFor(memory: Memory, savingBattery: Boolean): Long = when {
            memory.low -> LOW_AFTER_MS
            memory.tight -> TIGHT_AFTER_MS
            savingBattery -> SAVING_AFTER_MS
            else -> INACTIVE_AFTER_MS
        }

        private fun lastSeen(tab: TabSessionState, seen: Map<String, Long>) = maxOf(tab.lastAccess, tab.createdAt, seen[tab.id] ?: 0)

        fun memoryOf(context: android.content.Context): Memory {
            val info = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
            return memoryOf(info.lowMemory, info.availMem, info.threshold, info.totalMem)
        }

        internal fun memoryOf(low: Boolean, available: Long, threshold: Long, total: Long) = Memory(
            low = low,
            tight = available < maxOf(threshold * 2, total / 7),
            // Haber sitesi gibi bir sekme yaklaşık 100 MB tutar.
            maxLoaded = (total / GB).toInt().coerceIn(2, 10),
        )

        private const val GB = 1L shl 30

        /**
         * Sınırı aşan yüklü sekmelerin en eskileri. Yeni bakılmış olanlar (2 dakika) sayılır ama uyutulmaz; uygulamadan
         * çıkılırken ve art arda çok sekme açılıp sınırın iki katı aşıldığında bu süre 30 saniyedir.
         */
        internal fun overLimit(
            state: BrowserState,
            now: Long,
            limit: Int,
            seen: Map<String, Long> = emptyMap(),
            leaving: Boolean = false,
            isLoaded: (TabSessionState) -> Boolean = { it.engineState.engineSession != null },
        ): List<String> {
            val loaded = state.tabs.count { it.id != state.selectedTabId && isLoaded(it) }
            if (loaded <= limit) return emptyList()
            val ids = candidates(state, now, if (leaving || loaded > limit * 2) LOW_AFTER_MS else LIMIT_AFTER_MS, seen, isLoaded).toSet()
            return state.tabs.filter { it.id in ids }.sortedBy { lastSeen(it, seen) }.take(loaded - limit).map { it.id }
        }

        /** Hiç sayfa açılmamış, 30 dakikadır bakılmayan sekmeler; o an seçili olana dokunulmaz. */
        internal fun emptyTabs(state: BrowserState, now: Long): List<String> = state.tabs
            .filter { tab ->
                tab.id != state.selectedTabId &&
                    (tab.content.url.isBlank() || tab.content.url == "about:blank") &&
                    !tab.content.loading && !tab.content.canGoBack && !tab.content.canGoForward &&
                    now - maxOf(tab.lastAccess, tab.createdAt) > INACTIVE_AFTER_MS
            }
            .map { it.id }

        /** Uyutulacak sekmelerin kimlikleri. [isLoaded]: sekmenin motor oturumu bellekte mi (testte değiştirilebilir). */
        internal fun candidates(
            state: BrowserState,
            now: Long,
            after: Long = INACTIVE_AFTER_MS,
            seen: Map<String, Long> = emptyMap(),
            isLoaded: (TabSessionState) -> Boolean = { it.engineState.engineSession != null },
        ): List<String> = state.tabs
            .filter { tab ->
                tab.id != state.selectedTabId &&
                    isLoaded(tab) &&
                    tab.mediaSessionState == null &&
                    !tab.content.loading &&
                    now - lastSeen(tab, seen) > after
            }
            .map { it.id }
    }
}
