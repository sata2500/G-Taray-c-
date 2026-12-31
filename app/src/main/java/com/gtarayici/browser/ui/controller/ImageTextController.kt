package com.gtarayici.browser.ui.controller

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.ocr.ImageText
import com.gtarayici.browser.ocr.ImageTextState
import com.gtarayici.browser.translate.Translation
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.HitResult
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import mozilla.components.lib.state.ext.flow

/** Resme basılı tutunca çıkan "Resimdeki yazı": okuma penceresi ve metnin çevrilmesi. */
class ImageTextController(
    private val components: Components,
    private val activity: FragmentActivity,
    /** Metni yeni sekmede arar. */
    private val search: (String) -> Unit,
    /** Dil anlaşılamazsa kullanıcı dili kendisi seçer. */
    private val chooseLanguage: () -> Unit,
) {
    var state by mutableStateOf<ImageTextState?>(null)
        private set
    private var job: Job? = null
    private var private = false

    /** Resmin olduğu sekme: çeviriden geri dönülünce oraya gelinir. */
    private var source: String? = null

    fun menuItem() = ContextMenuCandidate(
        id = "com.gtarayici.browser.image_text",
        label = activity.getString(R.string.image_text_menu),
        showFor = { _, hit -> imageOf(hit) != null },
        action = { tab, hit -> imageOf(hit)?.let { read(it, tab) } },
    )

    private fun imageOf(hit: HitResult): String? = when (hit) {
        is HitResult.IMAGE -> hit.src
        is HitResult.IMAGE_SRC -> hit.src
        else -> null
    }?.takeIf { it.startsWith("http") || it.startsWith("data:image/") }

    private fun read(url: String, tab: SessionState) {
        private = tab.content.private
        source = tab.id
        state = ImageTextState.Working
        job = activity.lifecycleScope.launch { state = components.imageText.read(url, tab.content.url, private) }
    }

    fun close() {
        job?.cancel()
        state = null
    }

    fun copy(text: String) {
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
        close()
        components.messenger.info(UiText.res(R.string.image_text_copied))
    }

    /** Arama kutusuna sığacak kadarı aranır. */
    fun searchFor(text: String) {
        close()
        search(text.replace(Regex("\\s+"), " ").take(200))
    }

    fun translate(text: String) {
        close()
        // Sekmeye bağlı iş: pencere kapansa da çeviri başlar.
        activity.lifecycleScope.launch {
            components.imageText.writePage(text, activity.getString(R.string.image_text_title))
            val id = components.tabsUseCases.addTab(ImageText.ADDRESS, selectTab = true, parentId = source?.takeIf { components.store.state.findTab(it) != null }, private = private, contextId = components.profiles.active.value.contextId)
            val store = components.store
            val detected = withTimeoutOrNull(DETECT_MS) {
                store.flow().map { it.findTab(id)?.translationsState?.translationEngineState?.detectedLanguages }.first { it?.documentLangTag != null }
            }
            val from = detected?.documentLangTag
            val to = Translation.defaultTarget(detected?.userPreferredLangTag)
            when {
                from == null -> if (store.state.selectedTabId == id) chooseLanguage()
                from.substringBefore('-') == to.substringBefore('-') -> components.messenger.info(UiText.res(R.string.image_text_same_language))
                else -> Translation.translate(store, id, from, to)
            }
        }
    }

    private companion object {
        const val DETECT_MS = 12_000L
    }
}
