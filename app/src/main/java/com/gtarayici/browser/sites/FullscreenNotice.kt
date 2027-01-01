package com.gtarayici.browser.sites

import com.gtarayici.browser.R
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText

/**
 * Tam ekrana geçen sitenin adı söylenir: adres çubuğu kaybolunca bir sayfa kendini banka uygulaması ya da başka bir site
 * gibi gösterebilirdi. Aynı site için uygulama açık kaldıkça bir kez yeter.
 */
class FullscreenNotice(private val messenger: Messenger) {
    private val told = HashSet<String>()

    fun show(url: String) {
        val host = UrlInput.host(url)
        if (host.isNotEmpty() && told.add(host)) messenger.info(UiText.res(R.string.fullscreen_notice, host))
    }
}
