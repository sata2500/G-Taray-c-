package com.gtarayici.browser.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.gtarayici.browser.components
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.lib.state.ext.flow

/**
 * Sayfada indirilebilecek ya da oynatıcıda açılabilecek bir video var mı: oynatıcının yüklediği bir video ağdan
 * algılandıysa, sayfada oynatılan bir video varsa ya da YouTube video sayfasıysa. Menü ve asistan buna göre değişir.
 */
@Composable
fun rememberVideoOnPage(tabId: String?, pageUrl: String): Boolean {
    val components = LocalContext.current.components
    val detected by components.resourceScanner.detected.collectAsState()
    if (tabId == null) return false
    if (YouTubeDownloader.isVideoPage(pageUrl)) return true
    val tab by remember(tabId) {
        components.store.flow()
            .map { state -> state.findTabOrCustomTab(tabId)?.let { it.engineState.engineSession to (it.mediaSessionState != null) } }
            .distinctUntilChanged()
    }.collectAsState(initial = null)
    val (session, media) = tab ?: return false
    val found = session?.let { detected[it] }
    return media || (found != null && found.count > 0 && found.page.substringBefore('#') == pageUrl.substringBefore('#'))
}
