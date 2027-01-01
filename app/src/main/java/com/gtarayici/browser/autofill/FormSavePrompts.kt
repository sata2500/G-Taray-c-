package com.gtarayici.browser.autofill

import com.gtarayici.browser.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/** Kullanıcıya sorulacak kayıt: gönderilen formdaki yeni (ya da tarihi değişmiş) kart veya adres. */
sealed interface PendingForm {
    data class Card(val card: SavedCard) : PendingForm
    data class Address(val address: SavedAddress) : PendingForm
}

/**
 * "Adres / kart kaydedilsin mi?" sorusu. Parolalardaki gibi (bkz. LoginSavePrompts) motorun isteği hemen yanıtlanır ve
 * bilgi bellekte tutulur: ödeme gönderilince sayfa değişir, motorun kendi penceresi görünmeden kapanırdı.
 */
class FormSavePrompts(private val store: FormStore, private val settings: AppSettings, private val scope: CoroutineScope) {
    private val _pending = MutableStateFlow<PendingForm?>(null)
    val pending: StateFlow<PendingForm?> = _pending.asStateFlow()

    /** Sayfada en son yazılan il ve zamanı; adres sorusuna kısa süre içinde gelmediyse kullanılmaz. */
    @Volatile private var typedRegion = "" to 0L

    fun onRegion(value: String) {
        typedRegion = value to System.currentTimeMillis()
    }

    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
            val request = (action as? ContentAction.UpdatePromptRequestAction)?.promptRequest
            if (request !is PromptRequest.SaveCreditCard && request !is PromptRequest.SaveAddress) return next(action)
            val sessionId = (action as ContentAction.UpdatePromptRequestAction).sessionId
            // Gizli sekmede girilen bilgi iz bırakmamalı: kaydetmek önerilmez.
            val private = (store.state.tabs + store.state.customTabs).firstOrNull { it.id == sessionId }?.content?.private ?: true
            when (request) {
                is PromptRequest.SaveCreditCard -> {
                    request.onDismiss()
                    if (!private) FormMapping.card(request.creditCard)?.let(::offer)
                }
                is PromptRequest.SaveAddress -> {
                    request.onDismiss()
                    if (!private) offer(FormMapping.address(request.address))
                }
                else -> Unit
            }
        }
    }

    private fun offer(card: SavedCard) {
        if (!settings.autofillCards.value || !CardNumbers.valid(card.number)) return
        scope.launch {
            val known = store.knownCard(card.number)
            val updated = card.copy(guid = known?.guid.orEmpty(), holder = card.holder.ifBlank { known?.holder.orEmpty() })
            if (updated != known) _pending.value = PendingForm.Card(updated)
        }
    }

    private fun offer(found: SavedAddress) {
        val (region, at) = typedRegion
        typedRegion = "" to 0L
        val address = Provinces.complete(found, region.takeIf { System.currentTimeMillis() - at < REGION_MS }.orEmpty())
        // Yalnızca ad ya da yalnızca e-posta içeren formlar (üyelik, bülten) adres sayılmaz.
        if (!settings.autofillAddresses.value || address.street.isBlank()) return
        scope.launch { if (store.knownAddress(address) == null) _pending.value = PendingForm.Address(address) }
    }

    fun save() {
        val pending = _pending.value ?: return
        _pending.value = null
        scope.launch {
            when (pending) {
                is PendingForm.Card -> store.save(pending.card)
                is PendingForm.Address -> store.save(pending.address)
            }
        }
    }

    fun dismiss() {
        _pending.value = null
    }

    private companion object {
        const val REGION_MS = 10 * 60_000L
    }
}
