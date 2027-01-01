package com.gtarayici.browser.engine

import com.gtarayici.browser.R
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.MediaSessionAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/**
 * Sayfanın verdiği metinlere sınır. Milyonlarca karakterlik bir başlık geçmişe yazılınca Android satırı okuyamıyor ve
 * uygulama her açılışta çöküyordu; aynı metin bildirime ya da pencereye konunca da sistem uygulamayı kapatır.
 */
object PageLimits {
    const val TITLE = 300
    const val MESSAGE = 4_000

    /** Geçmişe ve listelere yazılan en uzun adres; daha uzunu (sayfa içine gömülü veri) kaydedilmez. */
    const val URL = 8_000

    /** Site bildiriminin bütün metinleri (sayfa içine gömülü simge dahil). */
    const val NOTIFICATION = 100_000

    /** Başka uygulamaya ya da panoya verilen en uzun metin; Android daha büyüğünde uygulamayı kapatır. */
    const val SHARE = 100_000

    fun cut(text: String, limit: Int): String {
        if (text.length <= limit) return text
        // Emoji gibi iki parçalı karakter ortadan bölünmez.
        val end = if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
        return text.substring(0, end) + "…"
    }

    /** Motorun İngilizce "The page at … says:" başlığındaki adres; başka bir başlıksa null. */
    fun promptOrigin(title: String): String? = PROMPT.matchEntire(title)?.groupValues?.get(1)

    private val PROMPT = Regex("The page at (.+) says:")
}

class PageLimitsMiddleware(private val text: (Int, String) -> String) : Middleware<BrowserState, BrowserAction> {
    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) = next(
        when (action) {
            is ContentAction.UpdateTitleAction -> if (action.title.length > PageLimits.TITLE) action.copy(title = title(action.title)) else action
            is ContentAction.UpdatePromptRequestAction -> prompt(action.promptRequest)?.let { action.copy(promptRequest = it) } ?: action
            is MediaSessionAction.UpdateMediaMetadataAction -> {
                val data = action.metadata
                action.copy(metadata = data.copy(title = data.title?.let(::title), artist = data.artist?.let(::title), album = data.album?.let(::title)))
            }
            else -> action
        },
    )

    private fun title(value: String) = PageLimits.cut(value, PageLimits.TITLE)
    private fun body(value: String) = PageLimits.cut(value, PageLimits.MESSAGE)
    private fun heading(value: String) = PageLimits.promptOrigin(value)?.let { text(R.string.prompt_page_says, it) } ?: title(value)

    private fun prompt(request: PromptRequest): PromptRequest? = when (request) {
        is PromptRequest.Alert -> request.copy(title = heading(request.title), message = body(request.message))
        is PromptRequest.Confirm -> request.copy(title = heading(request.title), message = body(request.message))
        is PromptRequest.TextPrompt -> request.copy(title = heading(request.title), inputLabel = body(request.inputLabel), inputValue = body(request.inputValue))
        is PromptRequest.Share -> request.copy(
            data = request.data.copy(
                title = request.data.title?.let(::title),
                text = request.data.text?.let { PageLimits.cut(it, PageLimits.SHARE) },
                url = request.data.url?.takeIf { it.length <= PageLimits.SHARE },
            ),
        )
        else -> null
    }
}
