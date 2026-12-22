package com.gtarayici.browser.profiles

import androidx.credentials.exceptions.NoCredentialException
import androidx.core.content.edit
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.gtarayici.browser.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Bir tarayıcı profiline bağlanan Google hesabı: yalnızca ad, e-posta ve profil fotoğrafı tutulur. */
data class GoogleAccount(
    val name: String,
    val email: String,
    val photoUrl: String?,
    val photo: Bitmap? = null,
)

/** Oturum açma sonucu. */
sealed interface SignInResult {
    data class Success(val account: GoogleAccount) : SignInResult
    data object Cancelled : SignInResult
    /** Telefonda oturum açmış Google hesabı yok. */
    data object NoAccount : SignInResult
    data class Failed(val message: String?) : SignInResult
}

/**
 * Tarayıcı profillerine bağlanan Google hesapları (Android'in Credential Manager'ı ile "Google ile oturum aç").
 *
 * Google'dan yalnızca kimlik bilgisi (ad, e-posta, fotoğraf adresi) alınır; erişim izni ya da parola istenmez,
 * kimlik jetonu saklanmaz ve hiçbir sunucuya gönderilmez. Bilgiler bu telefonda, profil başına tutulur; profil
 * fotoğrafı bir kez indirilip saklanır. Oturum kapatılınca hepsi silinir.
 */
class GoogleAccounts(
    private val context: Context,
    private val client: Client,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("gtarayici_accounts", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "accounts")

    private val _accounts = MutableStateFlow<Map<String, GoogleAccount>>(emptyMap())

    /** Profil kimliği → bağlı Google hesabı. */
    val accounts: StateFlow<Map<String, GoogleAccount>> = _accounts.asStateFlow()

    /** Uygulama bir OAuth istemci kimliğiyle derlendiyse Google ile oturum açılabilir. */
    val available: Boolean get() = BuildConfig.GOOGLE_CLIENT_ID.isNotBlank()

    init {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                prefs.all.mapNotNull { (profileId, value) ->
                    val json = runCatching { JSONObject(value as String) }.getOrNull() ?: return@mapNotNull null
                    profileId to GoogleAccount(
                        name = json.optString("name"),
                        email = json.optString("email"),
                        photoUrl = json.optString("photo").ifEmpty { null },
                        photo = runCatching { BitmapFactory.decodeFile(photoFile(profileId).path) }.getOrNull(),
                    )
                }.toMap()
            }
            _accounts.update { loaded + it }
        }
    }

    /** Google hesap seçicisini açar ve seçilen hesabı [profileId] profiline bağlar. */
    suspend fun signIn(activity: Activity, profileId: String): SignInResult {
        if (!available) return SignInResult.Failed(null)
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (_: GetCredentialCancellationException) {
            return SignInResult.Cancelled
        } catch (_: NoCredentialException) {
            // Telefonda Google hesabı yok ya da Play Hizmetleri kullanılamıyor.
            return SignInResult.NoAccount
        } catch (e: Exception) {
            return SignInResult.Failed(e.message)
        }
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return SignInResult.Failed(null)
        }
        val google = runCatching { GoogleIdTokenCredential.createFrom(credential.data) }.getOrElse {
            return SignInResult.Failed(it.message)
        }
        val photoUrl = google.profilePictureUri?.toString()?.let(::largerPhoto)
        val account = GoogleAccount(
            name = google.displayName ?: google.givenName ?: google.id,
            email = google.id,
            photoUrl = photoUrl,
        )
        val photo = photoUrl?.let { withContext(Dispatchers.IO) { downloadPhoto(profileId, it) } }
        val saved = account.copy(photo = photo)
        prefs.edit().putString(
            profileId,
            JSONObject().put("name", saved.name).put("email", saved.email).put("photo", saved.photoUrl ?: "").toString(),
        ).apply()
        _accounts.update { it + (profileId to saved) }
        return SignInResult.Success(saved)
    }

    /** Profildeki Google oturumunu kapatır ve kayıtlı bilgileri siler. */
    fun signOut(profileId: String) {
        prefs.edit { remove(profileId) }
        _accounts.update { it - profileId }
        scope.launch {
            withContext(Dispatchers.IO) { photoFile(profileId).delete() }
            // Bir sonraki girişte hesap seçici yeniden gösterilsin (otomatik seçim olmasın).
            runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
        }
    }

    private fun photoFile(profileId: String) = File(dir, "${profileId.filter { it.isLetterOrDigit() || it == '-' }}.jpg")

    private fun downloadPhoto(profileId: String, url: String): Bitmap? = runCatching {
        val request = Request(
            url = url,
            connectTimeout = 10L to TimeUnit.SECONDS,
            readTimeout = 15L to TimeUnit.SECONDS,
            cookiePolicy = Request.CookiePolicy.OMIT,
        )
        client.fetch(request).use { response ->
            if (response.status !in 200..299) return@runCatching null
            val bytes = response.body.useStream { it.readBytes() }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            dir.mkdirs()
            photoFile(profileId).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap
        }
    }.getOrNull()

    /** Google fotoğraf adresleri boyut içerir ("=s96-c"); avatar için biraz daha büyüğü istenir. */
    private fun largerPhoto(url: String): String =
        if (Regex("=s\\d+-c$").containsMatchIn(url)) url.replace(Regex("=s\\d+-c$"), "=s192-c") else url
}
