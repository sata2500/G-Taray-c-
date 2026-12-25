@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import android.content.Context
import android.content.Intent
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics

/**
 * G Oynatıcı'nın bildirimi ve arka planda oynatması: ekran kapanınca ses sürer; bildirimden, kilit ekranından ve
 * kulaklıktan yönetilir. Yalnızca "Arka planda oynatma" ayarı açıkken çalışır.
 */
class PlayerService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_pip_play) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = session
        if (current == null) stopSelf() else if (!isSessionAdded(current)) addSession(current)
        super.onStartCommand(intent, flags, startId)
        // Video bilgisi yalnızca bellektedir; uygulama kapatılırsa servis kendiliğinden yeniden başlatılmaz.
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    companion object {
        /** Açık oynatıcının oturumu. */
        var session: MediaSession? = null
            private set

        fun start(context: Context, opened: MediaSession) {
            session = opened
            runCatching { context.startService(Intent(context, PlayerService::class.java)) }
                .onFailure { Diagnostics.log("oynatıcı bildirimi başlatılamadı: ${it.javaClass.simpleName}", "oynatıcı") }
        }

        fun stop(context: Context, closed: MediaSession) {
            if (session !== closed) return
            session = null
            context.stopService(Intent(context, PlayerService::class.java))
        }
    }
}
