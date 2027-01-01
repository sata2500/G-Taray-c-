package com.gtarayici.browser.tabs

import com.gtarayici.browser.data.ClosedTab
import com.gtarayici.browser.data.ClosedTabDao
import com.gtarayici.browser.engine.PageLimits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.action.UndoAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/** Hangi sekmelerin "son kapatılanlar" listesine gireceği (saf, test edilebilir). */
internal object ClosedTabRules {
    /** Bu işlemle kapanacak sekmeler. */
    fun closing(state: BrowserState, action: BrowserAction): List<TabSessionState> = when (action) {
        is TabListAction.RemoveTabAction -> state.tabs.filter { it.id == action.tabId }
        is TabListAction.RemoveTabsAction -> action.tabIds.toSet().let { ids -> state.tabs.filter { it.id in ids } }
        is TabListAction.RemoveAllTabsAction, is TabListAction.RemoveAllNormalTabsAction -> state.tabs
        else -> emptyList()
    }

    /**
     * Gizli sekmeler hiçbir zaman yazılmaz. Web sayfası açılmamış sekmeler (ana sayfa) ve yalnızca indirme başlatıp kapanan
     * boş sekmeler de geri açılacak bir şey taşımaz.
     */
    fun worthKeeping(tab: TabSessionState): Boolean {
        val content = tab.content
        if (content.private || !(content.url.startsWith("https://") || content.url.startsWith("http://"))) return false
        return content.title.isNotBlank() || content.canGoBack || content.progress >= 100
    }
}

/** Son kapatılan sekmeler: "Geri al" mesajı kaybolduktan sonra da, uygulama kapansa da geri açılabilir. Profile aittir. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClosedTabs(
    private val dao: () -> ClosedTabDao,
    private val scope: CoroutineScope,
    private val profileIdFor: (contextId: String?) -> String?,
) {
    /** Yazma ve silmeler sırayla: temizlik, hemen önce kapatılan sekmelerin sonradan yazılmasıyla boşa çıkmaz. */
    private val order = Dispatchers.IO.limitedParallelism(1)

    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
            when (action) {
                is TabListAction -> keep(ClosedTabRules.closing(store.state, action).filter(ClosedTabRules::worthKeeping))
                // "Geri al" ile dönen sekme artık kapalı değildir.
                is UndoAction.RestoreRecoverableTabs -> forgetTabs(store.state.undoHistory.tabs.map { it.state.id })
                else -> Unit
            }
            next(action)
        }
    }

    private fun keep(tabs: List<TabSessionState>) {
        if (tabs.isEmpty()) return
        val now = System.currentTimeMillis()
        val rows = tabs.mapNotNull { tab ->
            val profile = profileIdFor(tab.contextId)?.takeIf { tab.content.url.length <= PageLimits.URL } ?: return@mapNotNull null
            ClosedTab(tabId = tab.id, profileId = profile, url = tab.content.url, title = PageLimits.cut(tab.content.title, PageLimits.TITLE), closedAt = now)
        }
        scope.launch(order) {
            dao().insert(rows)
            rows.map { it.profileId }.distinct().forEach { dao().trim(it, LIMIT) }
        }
    }

    private fun forgetTabs(ids: List<String>) {
        if (ids.isNotEmpty()) scope.launch(order) { dao().deleteTabs(ids) }
    }

    fun recent(profileId: String): Flow<List<ClosedTab>> = dao().recent(profileId)

    fun remove(tab: ClosedTab) = forgetTabs(listOf(tab.tabId))

    /** Sayfa geçmişten silinince buradan da silinir. */
    fun forgetPage(profileId: String, url: String) {
        scope.launch(order) { dao().deletePage(profileId, url) }
    }

    fun clear(profileId: String) {
        scope.launch(order) { dao().clear(profileId) }
    }

    suspend fun clearAll() = withContext(order) { dao().clearAll() }

    suspend fun removeOlderThan(time: Long) = withContext(order) { dao().deleteOlderThan(time) }

    private companion object {
        const val LIMIT = 50
    }
}
