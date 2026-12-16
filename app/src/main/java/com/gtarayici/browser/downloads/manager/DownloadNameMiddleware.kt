package com.gtarayici.browser.downloads.manager

import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/**
 * Sayfadan başlayan indirmenin adı, indirme penceresi açılmadan düzeltilir. GitHub sürüm dosyası gibi imzalı
 * adreslerde Gecko bazen dosya adı olarak depolama anahtarını (bir UUID) önerir; asıl ad adresin sorgusunda
 * yazılıdır. Ad anlamlıysa hiçbir şey değişmez.
 */
class DownloadNameMiddleware : Middleware<BrowserState, BrowserAction> {
    override fun invoke(
        store: Store<BrowserState, BrowserAction>,
        next: (BrowserAction) -> Unit,
        action: BrowserAction,
    ) {
        if (action is ContentAction.UpdateDownloadAction) {
            val download = action.download
            val better = DownloadNames.preferReadable(download.fileName, null, download.url)
            if (better != null && better != download.fileName) {
                next(ContentAction.UpdateDownloadAction(action.sessionId, download.copy(fileName = DownloadNames.sanitize(better))))
                return
            }
        }
        next(action)
    }
}
