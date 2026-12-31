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
 * Seçili sekme ve medya oynatan/duraklatılmış sekmeler hiçbir zaman uyutulmaz.
 */
class TabUnloader(
    private val store: BrowserStore,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    /** Pil tasarrufunda sekmeler çok daha erken uyutulur. */
    private val savingBattery: () -> Boolean,
) {
    fun start() {
        scope.launch {
            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                if (settings.unloadInactiveTabs.value) {
                    candidates(store.state, System.currentTimeMillis(), if (savingBattery()) SAVING_AFTER_MS else INACTIVE_AFTER_MS).forEach {
                        store.dispatch(EngineAction.SuspendEngineSessionAction(it))
                    }
                }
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
            isLoaded: (TabSessionState) -> Boolean = { it.engineState.engineSession != null },
        ): List<String> = state.tabs
            .filter { tab ->
                tab.id != state.selectedTabId &&
                    isLoaded(tab) &&
                    tab.mediaSessionState == null &&
                    !tab.content.loading &&
                    now - maxOf(tab.lastAccess, tab.createdAt) > after
            }
            .map { it.id }
    }
}
