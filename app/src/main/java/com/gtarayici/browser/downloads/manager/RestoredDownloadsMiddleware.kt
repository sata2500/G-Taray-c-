package com.gtarayici.browser.downloads.manager

import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/**
 * Açılışta kayıttan geri yüklenen yarım indirmeler: Mozilla'nın indirme katmanı bunları kendi hizmetiyle baştan
 * indirmeye başlar; oysa yarım kalan işleri [DownloadQueue] kaldığı yerden sürdürür. Kayıt "başarısız" olarak geri
 * yüklenir; kuyruk işi üstlenirse durumu hemen günceller, üstlenmezse kullanıcı "Yeniden dene"yi görür.
 * Mozilla'nın indirme katmanından önce gelmelidir.
 */
class RestoredDownloadsMiddleware : Middleware<BrowserState, BrowserAction> {
    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        if (action is DownloadAction.RestoreDownloadStateAction) {
            next(DownloadAction.RestoreDownloadStateAction(restored(action.download)))
        } else {
            next(action)
        }
    }

    companion object {
        internal fun restored(download: DownloadState): DownloadState = when (download.status) {
            DownloadState.Status.COMPLETED, DownloadState.Status.CANCELLED, DownloadState.Status.FAILED -> download
            else -> download.copy(status = DownloadState.Status.FAILED)
        }
    }
}
