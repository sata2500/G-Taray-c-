package com.gtarayici.browser.passwords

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
import mozilla.components.concept.storage.LoginEntry
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/** Kullanıcıya sorulacak kayıt: [update] aynı hesabın parolası değişmişse doğrudur. */
data class PendingLogin(val entry: LoginEntry, val update: Boolean) {
    val host: String get() = LoginMatching.displayHost(entry.origin)
}

/**
 * "Parola kaydedilsin mi?" sorusu. Motorun isteği Mozilla'nın penceresine bırakılmaz: giriş gönderilince sayfa hemen
 * değişir ve o pencere hiç görünmeden kapanıyordu. İstek burada yakalanıp hemen yanıtlanır, girilen bilgi bellekte
 * tutulur ve kullanıcı onaylarsa doğrudan [PasswordStore]'a yazılır; sayfanın değişmesi soruyu etkilemez.
 */
class LoginSavePrompts(
    private val store: PasswordStore,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    private val _pending = MutableStateFlow<PendingLogin?>(null)
    val pending: StateFlow<PendingLogin?> = _pending.asStateFlow()

    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
            val request = (action as? ContentAction.UpdatePromptRequestAction)?.promptRequest as? PromptRequest.SaveLoginPrompt
            // Yüklü web uygulaması pencerelerinin kendi soru penceresi vardır.
            val tab = request?.let { store.state.tabs.firstOrNull { it.id == action.sessionId } }
            if (tab == null) return next(action)
            request.onDismiss()
            // Gizli sekmede girilen bilgi iz bırakmamalı: kaydetmek önerilmez.
            if (!tab.content.private) request.logins.firstOrNull()?.let(::offer)
        }
    }

    private fun offer(entry: LoginEntry) {
        if (!settings.savePasswords.value || entry.password.isEmpty() || store.isNeverSave(entry.origin)) return
        scope.launch {
            val existing = store.findLoginToUpdate(entry)
            // Kayıtlı hesapla, aynı parolayla girildi: sorulacak bir şey yok.
            if (existing?.password == entry.password) return@launch
            _pending.value = PendingLogin(entry, update = existing != null)
        }
    }

    fun save(username: String, password: String) {
        val pending = _pending.value ?: return
        _pending.value = null
        scope.launch { store.save(pending.entry.copy(username = username, password = password)) }
    }

    fun never() {
        _pending.value?.let { store.addNeverSave(it.entry.origin) }
        _pending.value = null
    }

    fun dismiss() {
        _pending.value = null
    }
}
