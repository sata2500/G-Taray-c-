package com.gtarayici.browser.passkeys

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import androidx.credentials.provider.PendingIntentHandler
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.phone.PhoneVault
import com.gtarayici.browser.autofill.phone.TargetRules
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.screens.UnlockDialog
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Kimlik doğrulanınca geçiş anahtarını oluşturur ya da onunla imzalar ve yanıtı Android'e verir. Ekran görüntüsü alınamaz. */
@RequiresApi(34)
class PasskeyActivity : AppCompatActivity() {
    private val vault by lazy { PhoneVault(this) }
    private val creating get() = intent.action == CREATE || intent.action == SAVE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val theme by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = theme) { UnlockDialog() }
        }
        val lock = components.appLock
        lock.lock(LOCK_KEY)
        lock.authenticate(this, LOCK_KEY, getString(title())) { ok ->
            lock.lock(LOCK_KEY)
            if (!ok) {
                if (creating) fail(CreateCredentialCancellationException()) else fail(GetCredentialCancellationException())
                return@authenticate
            }
            // Telefonda hiç kilit yoksa doğrulama yapılmış sayılmaz; siteye böyle bildirilir.
            val verified = lock.canLock(this)
            lifecycleScope.launch { when (intent.action) { CREATE -> create(verified); SAVE -> save(); PASSWORD -> password(); else -> get(verified) } }
        }
    }

    private fun title() = when (intent.action) {
        CREATE -> R.string.passkey_create
        SAVE -> R.string.credential_save
        PASSWORD -> R.string.fill_auth_title
        else -> R.string.passkey_use
    }

    /** Uygulamanın ya da sitenin yeni parolası. */
    private suspend fun save() {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
                val asked = request?.callingRequest as? CreatePasswordRequest
                if (request == null || asked == null || !vault.open()) throw CreateCredentialUnknownException()
                val target = Callers(this@PasskeyActivity).target(request.callingAppInfo, vault) ?: throw CreateCredentialUnknownException()
                vault.save(target, asked.id, asked.password)
                CreatePasswordResponse()
            }
        }
        result.fold({ done(Intent().also { data -> PendingIntentHandler.setCreateCredentialResponse(data, it) }) }, { fail(it as? CreateCredentialException ?: CreateCredentialUnknownException()) })
    }

    private suspend fun password() {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
                if (request == null || !vault.open()) throw GetCredentialUnknownException()
                // Seçilen kayıt gerçekten isteyene mi ait: pencere açılana dek geçen sürede değişmiş olabilir.
                val target = Callers(this@PasskeyActivity).target(request.callingAppInfo, vault) ?: throw GetCredentialUnknownException()
                val login = TargetRules.matches(target, vault.passwords.ready(), vault.linked(target)).firstOrNull { it.guid == intent.getStringExtra(GUID) }
                    ?: throw GetCredentialUnknownException()
                vault.passwords.touch(login.guid)
                GetCredentialResponse(PasswordCredential(login.username, login.password))
            }
        }
        result.fold({ done(Intent().also { data -> PendingIntentHandler.setGetCredentialResponse(data, it) }) }, { fail(it as? GetCredentialException ?: GetCredentialUnknownException()) })
    }

    private suspend fun create(verified: Boolean) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
                val asked = request?.callingRequest as? CreatePublicKeyCredentialRequest
                if (request == null || asked == null || !vault.open()) throw CreateCredentialUnknownException()
                val options = CreateOptions(asked.requestJson)
                val client = Callers(this@PasskeyActivity).client(request.callingAppInfo, options.rpId, asked.clientDataHash)
                    ?: throw CreatePublicKeyCredentialDomException(SecurityError())
                if (vault.forms.passkeys().any { it.rpId == options.rpId && it.credentialId in options.excluded }) throw CreatePublicKeyCredentialDomException(InvalidStateError())
                val (key, json) = WebAuthn.create(options, client, verified)
                vault.forms.save(key)
                CreatePublicKeyCredentialResponse(json)
            }
        }
        result.fold({ done(Intent().also { data -> PendingIntentHandler.setCreateCredentialResponse(data, it) }) }, { fail(it as? CreateCredentialException ?: CreateCredentialUnknownException()) })
    }

    private suspend fun get(verified: Boolean) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
                val guid = intent.getStringExtra(GUID)
                if (request == null || !vault.open()) throw GetCredentialUnknownException()
                // Seçilen anahtar, istenen sitenin anahtarı mı? Aynı pencerede birden çok istek olabilir.
                val all = vault.forms.passkeys()
                val (asked, key) = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>()
                    .firstNotNullOfOrNull { option -> GetOptions(option.requestJson).matches(all).firstOrNull { it.guid == guid }?.let { option to it } }
                    ?: throw GetCredentialUnknownException()
                val client = Callers(this@PasskeyActivity).client(request.callingAppInfo, key.rpId, asked.clientDataHash)
                    ?: throw GetPublicKeyCredentialDomException(SecurityError())
                val json = WebAuthn.get(key, GetOptions(asked.requestJson), client, verified)
                vault.forms.used(key.guid)
                GetCredentialResponse(PublicKeyCredential(json))
            }
        }
        result.fold({ done(Intent().also { data -> PendingIntentHandler.setGetCredentialResponse(data, it) }) }, { fail(it as? GetCredentialException ?: GetCredentialUnknownException()) })
    }

    private fun fail(error: CreateCredentialException) = done(Intent().also { PendingIntentHandler.setCreateCredentialException(it, error) })

    private fun fail(error: GetCredentialException) = done(Intent().also { PendingIntentHandler.setGetCredentialException(it, error) })

    private fun done(data: Intent) {
        setResult(RESULT_OK, data)
        finish()
    }

    companion object {
        const val CREATE = "olustur"
        const val GET = "kullan"
        const val SAVE = "parola_kaydet"
        const val PASSWORD = "parola"
        const val GUID = "kayit"
        private const val LOCK_KEY = "passkey"
    }
}
