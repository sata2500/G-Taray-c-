package com.gtarayici.browser.ui.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.search.ExternalUrls
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.watch.Reading
import com.gtarayici.browser.watch.WatchMode
import com.gtarayici.browser.watch.WatchRules
import com.gtarayici.browser.watch.WatchedPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.state.TabSessionState
import org.jsoup.nodes.Document

/** "Sayfayı izle" penceresinin durumu. */
data class WatchDraft(
    val url: String,
    val title: String,
    val profileId: String,
    /** Sayfa arka planda nasıl görünüyor diye bir kez indiriliyor. */
    val loading: Boolean = true,
    val failed: Boolean = false,
    val price: Reading? = null,
    val part: Reading? = null,
    /** Seçilen bölüm sunucunun gönderdiği sayfada yok (betikle sonradan ekleniyor). */
    val partMissing: Boolean = false,
    val mode: WatchMode = WatchMode.PAGE,
    val selector: String = "",
    val hours: Int = 6,
    val onlyDrop: Boolean = true,
)

class WatchController(
    private val components: Components,
    private val tab: () -> TabSessionState?,
    private val onStart: () -> Unit,
    private val picker: PickerController,
) {
    var sheet by mutableStateOf<WatchDraft?>(null)
        private set
    private var document: Document? = null

    /** Bildirim izni yoksa ister; etkinlik bağlar. */
    var askNotifications: () -> Unit = {}

    fun openSheet() {
        onStart()
        val current = tab() ?: return
        val url = current.content.url
        if (current.content.private || !ExternalUrls.isAllowed(url)) return
        document = null
        sheet = WatchDraft(url, current.content.title.ifBlank { url }, components.profiles.activeProfile.id)
        components.applicationScope.launch {
            val page = components.pageWatcher.probe(url)
            val price = page?.let { withContext(Dispatchers.Default) { WatchRules.price(it) } }
            val now = sheet?.takeIf { it.url == url && it.loading } ?: return@launch
            document = page
            sheet = now.copy(loading = false, failed = page == null, price = price, mode = if (price != null) WatchMode.PRICE else WatchMode.PAGE)
        }
    }

    fun edit(change: (WatchDraft) -> WatchDraft) {
        sheet = sheet?.let(change)
    }

    fun close() {
        sheet = null
        document = null
    }

    /** Pencereyi kapatıp sayfada bölüm seçtirir, sonra geri gelir. */
    fun pickPart() {
        val draft = sheet ?: return
        sheet = null
        picker.start { selector ->
            val reading = document?.let { WatchRules.read(it, WatchMode.PART, selector) }
            sheet = draft.copy(mode = WatchMode.PART, selector = selector, part = reading, partMissing = reading == null)
        }
    }

    fun save() {
        val draft = sheet ?: return
        val page = document ?: return
        val reading = WatchRules.read(page, draft.mode, draft.selector)
        if (reading == null) {
            components.messenger.warning(UiText.res(R.string.watch_unreadable))
            return
        }
        close()
        components.applicationScope.launch {
            components.pageWatcher.add(
                WatchedPage("", draft.profileId, draft.url, draft.title, draft.mode, draft.selector.takeIf { draft.mode == WatchMode.PART }.orEmpty(), draft.hours, draft.onlyDrop),
                reading,
            )
            components.messenger.success(UiText.res(R.string.watch_added))
        }
        askNotifications()
    }
}
