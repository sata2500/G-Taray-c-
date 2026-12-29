package com.gtarayici.browser.downloads.manager

import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/**
 * Sayfadan başlayan indirmenin adı, indirme penceresi açılmadan düzeltilir. GitHub sürüm dosyası gibi imzalı
 * adreslerde Gecko bazen dosya adı olarak depolama anahtarını (bir UUID) önerir; asıl ad adresin sorgusunda
 * yazılıdır. Sayfa PDF olarak kaydedilirken ad, adresin son parçası ("yazi.html.pdf") yerine sayfanın başlığıdır. Ad
 * anlamlıysa hiçbir şey değişmez.
 */
class DownloadNameMiddleware : Middleware<BrowserState, BrowserAction> {
    override fun invoke(
        store: Store<BrowserState, BrowserAction>,
        next: (BrowserAction) -> Unit,
        action: BrowserAction,
    ) {
        if (action is ContentAction.UpdateDownloadAction) {
            val download = action.download
            val better = pageTitle(store.state, action.sessionId, download)
                ?: DownloadNames.preferReadable(download.fileName, null, download.url)
            if (better != null && better != download.fileName) {
                next(ContentAction.UpdateDownloadAction(action.sessionId, download.copy(fileName = DownloadNames.sanitize(better))))
                return
            }
        }
        next(action)
    }

    /** "PDF kaydet": indirilen, sekmede açık sayfanın kendisidir ama türü PDF'tir. */
    private fun pageTitle(state: BrowserState, tabId: String, download: DownloadState): String? {
        if (download.contentType?.startsWith("application/pdf") != true) return null
        val page = state.findTabOrCustomTab(tabId)?.content ?: return null
        if (page.url != download.url || page.url.substringBefore('?').endsWith(".pdf", ignoreCase = true)) return null
        return page.title.trim().takeIf { it.isNotEmpty() && "://" !in it }?.let { "$it.pdf" }
    }
}
