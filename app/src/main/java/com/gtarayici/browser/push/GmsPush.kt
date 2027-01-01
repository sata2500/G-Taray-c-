package com.gtarayici.browser.push

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

/**
 * Google Play Hizmetleri'yle konuşma: sitenin kendi anahtarıyla (VAPID) bir ileti adresi alınır. Firebase projesi ya da
 * Google kitaplığı gerekmez; Chrome da site bildirimlerini bu yoldan alır. Yalnızca bir siteye bildirim izni verilip
 * site abone olunca kullanılır.
 *
 * İleti biçimi UnifiedPush projesinin açık kaynaklı dağıtıcısıyla aynıdır (embedded-fcm-distributor).
 */
internal class GmsPush(private val context: Context) {
    /** İleti adresinin belirteci. [vapid] sitenin açık anahtarıdır: yalnızca o site bu adrese ileti gönderebilir. */
    suspend fun register(id: String, vapid: String): String {
        val reply = send(SEND, request(id, vapid))?.getBundle("data") ?: throw IOException("yanıt yok")
        val registration = reply.getString("registration_id") ?: throw IOException(reply.getString("error") ?: "belirteç yok")
        return token(registration) ?: throw IOException("belirteç bozuk")
    }

    suspend fun unregister(id: String, vapid: String) {
        send(SEND, request(id, vapid).apply { putString("delete", "1") })
    }

    /** İletinin alındığı bildirilir; bildirilmezse hizmet yeniden göndermeyi deneyebilir. */
    suspend fun acknowledge(message: Bundle) {
        val data = Bundle()
        message.getString("google.message_id")?.let { data.putString("google.message_id", it) }
        if (message.containsKey("google.product_id")) data.putInt("google.product_id", message.getInt("google.product_id"))
        data.putBoolean("supports_message_handled", true)
        send(BROADCAST_ACK, data, oneWay = true)
    }

    private fun request(id: String, vapid: String) = Bundle().apply {
        putString("scope", "GCM")
        putString("sender", vapid)
        putString("subscription", vapid)
        putString("X-subscription", vapid)
        putString("subtype", PREFIX + id)
        putString("X-subtype", PREFIX + id)
        putString("kid", "0:$id")
    }

    private suspend fun send(what: Int, data: Bundle, oneWay: Boolean = false): Bundle? = withTimeout(TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            var connection: ServiceConnection? = null
            fun finish(result: Bundle?) {
                connection?.let { runCatching { context.unbindService(it) } }
                connection = null
                if (continuation.isActive) continuation.resume(result)
            }
            val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
                finish(message.data.takeUnless { it.getBoolean("unsupported") })
                true
            })
            val service = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    val message = Message.obtain().apply {
                        this.what = what
                        arg1 = 1
                        replyTo = replies
                        this.data = Bundle().apply {
                            putBoolean("oneWay", oneWay)
                            putString("pkg", context.packageName)
                            putBundle("data", data)
                        }
                    }
                    runCatching { Messenger(binder).send(message) }.onFailure { finish(null) }
                }

                override fun onServiceDisconnected(name: ComponentName) = finish(null)
                override fun onNullBinding(name: ComponentName) = finish(null)
            }
            connection = service
            continuation.invokeOnCancellation { connection?.let { runCatching { context.unbindService(it) } } }
            val bound = runCatching { context.bindService(Intent(REGISTER).setPackage(GMS), service, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
            if (!bound) finish(null)
        }
    }

    companion object {
        const val PREFIX = "wp:"
        private const val GMS = "com.google.android.gms"
        private const val REGISTER = "com.google.android.c2dm.intent.REGISTER"
        private const val SEND = 1
        private const val BROADCAST_ACK = 2
        private const val TIMEOUT_MS = 15_000L

        /** "0:<abonelik>:<belirteç>" → belirteç. */
        fun token(registration: String): String? = registration.split(':', limit = 3).getOrNull(2)?.takeIf { it.isNotEmpty() }
    }
}
