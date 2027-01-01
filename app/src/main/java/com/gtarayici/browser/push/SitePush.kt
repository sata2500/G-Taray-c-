package com.gtarayici.browser.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.content.edit
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebPushDelegate
import org.mozilla.geckoview.WebPushSubscription

/** Bir sitenin ileti aboneliği. [scope] motorun verdiği kapsamdır (site adresi ve profil). */
internal class PushSubscription(val id: String, val scope: String, val vapid: String, val endpoint: String, val keys: PushKeys) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("scope", scope).put("vapid", vapid).put("endpoint", endpoint)
        .put("private", text(keys.privateKey)).put("public", text(keys.publicKey)).put("auth", text(keys.auth))

    fun engine() = WebPushSubscription(scope, endpoint, bytes(vapid), keys.publicKey, keys.auth)

    companion object {
        const val ENDPOINT = "https://fcm.googleapis.com/fcm/send/"
        fun text(value: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
        fun bytes(value: String): ByteArray = Base64.getUrlDecoder().decode(value)
        fun of(json: JSONObject) = PushSubscription(
            json.getString("id"), json.getString("scope"), json.getString("vapid"), json.getString("endpoint"),
            PushKeys(bytes(json.getString("private")), bytes(json.getString("public")), bytes(json.getString("auth"))),
        )
    }
}

/**
 * Tarayıcı kapalıyken gelen site bildirimleri (web push). Site abone olmak isteyince Google Play Hizmetleri'nden yalnızca
 * o sitenin kullanabileceği bir adres alınır. İletiler uçtan uca şifrelidir: Google yalnızca hangi adrese ne zaman ileti
 * gittiğini görür. Hiçbir siteye bildirim izni verilmediyse Google ile hiç konuşulmaz.
 */
class SitePush(
    private val context: Context,
    private val runtime: () -> GeckoRuntime,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
) {
    private val prefs by lazy { context.getSharedPreferences("gtarayici_push", Context.MODE_PRIVATE) }
    private val gms by lazy { GmsPush(context) }

    fun start() {
        runtime().webPushController.setDelegate(object : WebPushDelegate {
            override fun onSubscribe(scope: String, appServerKey: ByteArray?): GeckoResult<WebPushSubscription> = subscribe(scope, appServerKey)
            override fun onGetSubscription(scope: String): GeckoResult<WebPushSubscription> = GeckoResult.fromValue(byScope(scope)?.engine())
            override fun onUnsubscribe(scope: String): GeckoResult<Void> {
                byScope(scope)?.let(::drop)
                return GeckoResult.fromValue(null)
            }
        })
    }

    private fun subscribe(site: String, appServerKey: ByteArray?): GeckoResult<WebPushSubscription> {
        if (!enabled()) return GeckoResult.fromException(IllegalStateException("kapalıyken bildirim ayarı kapalı"))
        // Sitenin anahtarı olmadan ileti taşıyan sunucu adres vermez; günümüzde siteler anahtarı gönderir.
        if (appServerKey == null || appServerKey.size != 65) return GeckoResult.fromException(IllegalArgumentException("sitenin anahtarı yok"))
        val vapid = PushSubscription.text(appServerKey)
        byScope(site)?.let { known -> if (known.vapid == vapid) return GeckoResult.fromValue(known.engine()) else drop(known) }
        val result = GeckoResult<WebPushSubscription>()
        scope.launch {
            runCatching {
                val id = UUID.randomUUID().toString()
                val token = gms.register(id, vapid)
                PushSubscription(id, site, vapid, PushSubscription.ENDPOINT + token, WebPushCrypto.generate()).also(::save)
            }.onSuccess { result.complete(it.engine()) }.onFailure {
                Diagnostics.log("abone olunamadı (${it.javaClass.simpleName})", "site bildirimi")
                result.completeExceptionally(it)
            }
        }
        return result
    }

    /** Google'dan gelen ileti: çözülür ve sitenin arka plan betiğine verilir; bildirimi site oluşturur. */
    internal fun onMessage(id: String, message: Bundle) {
        val subscription = byId(id)
        if (subscription == null || !enabled()) return
        scope.launch { runCatching { gms.acknowledge(message) } }
        val data = message.getByteArray("rawData")
        val plain = runCatching {
            val encryption = message.getString("encryption")
            val cryptoKey = message.getString("crypto-key")
            when {
                data == null || data.isEmpty() -> null
                encryption != null && cryptoKey != null -> WebPushCrypto.decryptOld(data, encryption, cryptoKey, subscription.keys)
                else -> WebPushCrypto.decrypt(data, subscription.keys)
            }
        }.getOrElse {
            Diagnostics.log("ileti çözülemedi (${it.javaClass.simpleName})", "site bildirimi")
            return
        }
        Diagnostics.log("ileti geldi (${plain?.size ?: 0} bayt)", "site bildirimi")
        if (plain == null) runtime().webPushController.onPushEvent(subscription.scope)
        else runtime().webPushController.onPushEvent(subscription.scope, plain)
    }

    /** Play Hizmetleri belirteci yeniledi: site yeni adresi öğrensin. */
    internal fun onToken(registration: String) {
        val id = registration.split(':', limit = 3).getOrNull(1) ?: return
        val token = GmsPush.token(registration) ?: return
        val old = byId(id) ?: return
        if (token == context.packageName) remove(old)
        else if (old.endpoint == PushSubscription.ENDPOINT + token) return
        else save(PushSubscription(old.id, old.scope, old.vapid, PushSubscription.ENDPOINT + token, old.keys))
        runtime().webPushController.onSubscriptionChanged(old.scope)
    }

    /** Ayar kapatıldı ya da gezinme verileri silindi: bütün adresler iptal edilir. */
    fun clear() = all().forEach(::drop)

    private fun drop(subscription: PushSubscription) {
        remove(subscription)
        scope.launch { withTimeoutOrNull(20_000) { runCatching { gms.unregister(subscription.id, subscription.vapid) } } }
    }

    private fun all(): List<PushSubscription> =
        prefs.all.values.mapNotNull { value -> runCatching { PushSubscription.of(JSONObject(value as String)) }.getOrNull() }

    private fun byScope(scope: String) = all().firstOrNull { it.scope == scope }
    private fun byId(id: String) = prefs.getString(id, null)?.let { runCatching { PushSubscription.of(JSONObject(it)) }.getOrNull() }
    private fun save(subscription: PushSubscription) = prefs.edit { putString(subscription.id, subscription.toJson().toString()) }
    private fun remove(subscription: PushSubscription) = prefs.edit { remove(subscription.id) }
}

/** Play Hizmetleri'nin iletisi; yayını yalnızca onun taşıdığı izinle başka uygulama gönderemez (bkz. manifest). */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val push = context.components.sitePush
        when (intent.action) {
            "com.google.android.c2dm.intent.RECEIVE" -> {
                val id = intent.getStringExtra("subtype")?.takeIf { it.startsWith(GmsPush.PREFIX) }?.removePrefix(GmsPush.PREFIX) ?: return
                // Motor yeni başlıyor olabilir: sitenin betiği bildirimi gösterene dek süreç ayakta tutulur.
                val pending = goAsync()
                context.components.applicationScope.launch {
                    runCatching { push.onMessage(id, intent.extras ?: Bundle()) }
                    delay(WORK_MS)
                    pending.finish()
                }
            }
            "com.google.android.c2dm.intent.REGISTRATION" -> intent.getStringExtra("registration_id")?.let(push::onToken)
        }
    }

    private companion object {
        const val WORK_MS = 8_500L
    }
}
