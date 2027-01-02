package com.gtarayici.browser.passkeys

import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.phone.PhoneVault
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 14+ geçiş anahtarı sağlayıcısı: tarayıcıda ve uygulamalarda "geçiş anahtarı oluştur / ile giriş yap" istenince Android
 * buraya sorar. Burada yalnızca hangi kayıtların uyduğu söylenir; anahtar, kimlik doğrulanınca [PasskeyActivity]'de kullanılır.
 */
@RequiresApi(34)
class PasskeyService : CredentialProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault by lazy { PhoneVault(this) }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        scope.launch {
            val entries = runCatching {
                if (request !is BeginCreatePublicKeyCredentialRequest || !vault.open() || !CreateOptions(request.requestJson).supported) return@runCatching emptyList()
                listOf(CreateEntry(getString(R.string.app_name), open(PasskeyActivity.CREATE, null), description = getString(R.string.passkey_create_note)))
            }
            entries.fold({ callback.onResult(BeginCreateCredentialResponse(it)) }, { callback.onError(CreateCredentialUnknownException()) })
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        scope.launch {
            val entries = runCatching {
                val options = request.beginGetCredentialOptions.filterIsInstance<BeginGetPublicKeyCredentialOption>()
                if (options.isEmpty() || !vault.open()) return@runCatching emptyList()
                val all = vault.forms.passkeys()
                options.flatMap { option ->
                    GetOptions(option.requestJson).matches(all).map { key ->
                        PublicKeyCredentialEntry(this@PasskeyService, key.title, open(PasskeyActivity.GET, key.guid), option, displayName = key.displayName.takeIf { it.isNotEmpty() && it != key.title })
                    }
                }
            }
            entries.fold({ callback.onResult(BeginGetCredentialResponse(it)) }, { callback.onError(GetCredentialUnknownException()) })
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) = callback.onResult(null)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Android isteğin kendisini ekleyebilsin diye değiştirilebilir; hedefi sabit ve dışarıya kapalı bir ekrandır. */
    private fun open(action: String, guid: String?): PendingIntent = PendingIntent.getActivity(
        this, next.incrementAndGet(), Intent(this, PasskeyActivity::class.java).setAction(action).putExtra(PasskeyActivity.GUID, guid),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        val next = AtomicInteger(System.nanoTime().toInt())
    }
}
