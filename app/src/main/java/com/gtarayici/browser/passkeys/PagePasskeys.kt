package com.gtarayici.browser.passkeys

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.settings.AppSettings
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mozilla.components.lib.publicsuffixlist.PublicSuffixList
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime

/**
 * Tarayıcıda açılan sitelerin geçiş anahtarı istekleri (bkz. helper/passkeys.js). Anahtar kendi kaydımızda durur; telefonda
 * sağlayıcı seçmeye gerek yoktur. Karşılanmayan istek motora döner: Android'in seçili hizmetleri ve güvenlik anahtarları.
 */
class PagePasskeys(
    context: Context,
    private val settings: AppSettings,
    private val lock: AppLock,
    private val forms: () -> FormStore,
    private val scope: CoroutineScope,
) : Application.ActivityLifecycleCallbacks, GeckoRuntime.ActivityDelegate {
    /** Kullanıcıya sorulan istek. [keys] yalnızca girişte doludur. */
    class Request(
        val id: String,
        val origin: String,
        val create: CreateOptions?,
        val get: GetOptions?,
        val keys: List<Passkey>,
        private val reply: (JSONObject) -> Unit,
    ) {
        private var answered = false
        val site get() = origin.removePrefix("https://")

        fun done(json: String) = answer("json", json)

        /** [error]: sitenin göreceği standart hata adı. */
        fun fail(error: String) = answer("error", error)

        /** İstek motora geçer. */
        fun pass() = answer(null, null)

        private fun answer(key: String?, value: String?) {
            if (answered) return
            answered = true
            reply(JSONObject().put("type", "passkey").put("id", id).apply { if (key != null) put(key, value) })
        }
    }

    private val app = context.applicationContext
    private val suffixes by lazy { PublicSuffixList(app) }
    private var front = WeakReference<Activity>(null)
    private var counter = 0

    /** Açık pencere; yeni istek eskisini geri çevirir. */
    var current: Request? = null
        private set
    private var window = WeakReference<Activity>(null)

    fun start(application: Application) = application.registerActivityLifecycleCallbacks(this)

    fun ready(): Boolean = settings.pagePasskeys.value && lock.canLock(app)

    /** Yardımcı eklentiden gelen ileti. */
    fun onMessage(message: JSONObject, reply: (JSONObject) -> Unit) {
        val id = message.optString("id")
        scope.launch {
            if (message.optString("type") == "passkey-cancel") {
                if (current?.id == id) close()
                return@launch
            }
            val create = message.optBoolean("create")
            val asked = runCatching {
                val options = message.getString("options")
                Request(
                    id, message.getString("origin"),
                    if (create) CreateOptions(options) else null,
                    if (create) null else GetOptions(options),
                    if (create) emptyList() else GetOptions(options).matches(forms().passkeys()),
                    reply,
                )
            }.getOrNull()
            val activity = front.get()
            if (asked == null || activity == null || !ready()) return@launch reply(JSONObject().put("type", "passkey").put("id", id))
            val rpId = asked.create?.rpId ?: asked.get!!.rpId
            // Site yalnızca kendi adına anahtar ister; "com.tr" gibi ortak bir sonek adına isteyemez.
            if (!RpId.allowed(asked.site, rpId) { suffixes.isPublicSuffix(it).await() }) return@launch asked.fail("SecurityError")
            if (asked.create?.supported == false || (!create && asked.keys.isEmpty())) return@launch asked.pass()
            close()
            current = asked
            activity.startActivity(Intent(activity, PagePasskeyActivity::class.java))
        }
    }

    fun attach(activity: Activity) { window = WeakReference(activity) }

    fun finished(request: Request) {
        request.fail("NotAllowedError")
        if (current === request) current = null
    }

    private fun close() {
        current?.let(::finished)
        window.get()?.finish()
        window.clear()
    }

    suspend fun create(request: Request, verified: Boolean) {
        val options = requireNotNull(request.create)
        if (forms().passkeys().any { it.rpId == options.rpId && it.credentialId in options.excluded }) return request.fail("InvalidStateError")
        val (key, json) = WebAuthn.create(options, WebAuthn.Client(request.origin, null, null), verified)
        // Kaydedilemeyen anahtar (hata fırlatır) siteye bildirilmez: kullanıcı elinde olmayan bir anahtarla kalmasın.
        forms().save(key)
        request.done(json)
    }

    suspend fun use(request: Request, key: Passkey, verified: Boolean) {
        val json = WebAuthn.get(key, requireNotNull(request.get), WebAuthn.Client(request.origin, null, null), verified)
        forms().used(key.guid)
        request.done(json)
    }

    /** Motorun Google hizmetleri üzerinden açmak istediği pencere (güvenlik anahtarı, başka cihaz). */
    override fun onStartActivityForResult(intent: PendingIntent): GeckoResult<Intent>? {
        val activity = front.get() as? ComponentActivity ?: return null
        val result = GeckoResult<Intent>()
        var launcher: ActivityResultLauncher<IntentSenderRequest>? = null
        launcher = activity.activityResultRegistry.register("motor-${counter++}", ActivityResultContracts.StartIntentSenderForResult()) { answer ->
            launcher?.unregister()
            val data = answer.data
            if (answer.resultCode == Activity.RESULT_OK && data != null) result.complete(data) else result.completeExceptionally(IllegalStateException("iptal"))
        }
        launcher.launch(IntentSenderRequest.Builder(intent).build())
        return result
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity !is PagePasskeyActivity) front = WeakReference(activity)
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (front.get() === activity) front.clear()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
}

/** Anahtarın ait olabileceği ad: sitenin kendisi ya da kayıtlı alan adına kadar bir üstü. */
internal object RpId {
    suspend fun allowed(host: String, rpId: String, publicSuffix: suspend (String) -> Boolean): Boolean {
        val site = host.substringBefore(':').lowercase(java.util.Locale.ROOT)
        if (rpId.isEmpty() || rpId != rpId.lowercase(java.util.Locale.ROOT)) return false
        if (rpId == site) return true
        return '.' in rpId && site.endsWith(".$rpId") && site.last().isLetter() && !publicSuffix(rpId)
    }
}
