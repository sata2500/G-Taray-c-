package com.gtarayici.browser.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Köprü çalışırken uygulamayı ayakta tutar ve durumu sürekli bildirimde gösterir: eşleme kodu buraya yazılır, izin
 * isteği buradan görülür, "Durdur" her an buradadır.
 */
class BridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        val manager = applicationContext.components.bridge
        // startForegroundService'ten sonra, hemen kapanacak olsa bile önce ön plana geçmek zorunludur.
        if (!show(manager.status.value)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!watching) {
            watching = true
            scope.launch {
                combine(manager.status, manager.watching) { status, _ -> status }.collect { status ->
                    if (status is BridgeStatus.Off) {
                        ServiceCompat.stopForeground(this@BridgeService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        // Kullanıcı bu sırada ayarlarda ya da başka bir uygulamadadır; sonucu bildirimden öğrenir.
                        when {
                            status.justPaired -> notifyResult(R.string.bridge_notification_paired)
                            status.ended == BridgeSession.End.LOW_BATTERY -> notifyResult(R.string.bridge_notification_battery, urgent = true)
                            status.ended != null && status.ended != BridgeSession.End.STOPPED -> notifyResult(R.string.bridge_notification_ended)
                        }
                    } else {
                        show(status)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(status: BridgeStatus): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        return runCatching { ServiceCompat.startForeground(this, ID, build(status), type) }
            .onFailure { Diagnostics.log("bildirim gösterilemedi: ${it.javaClass.simpleName}", "köprü") }
            .isSuccess
    }

    private fun build(status: BridgeStatus): Notification {
        // Kod yazma ve izin isteği dikkat ister; açık oturumun bildirimi sessizdir.
        val urgent = status is BridgeStatus.Pairing || status is BridgeStatus.Asking
        val (title, text) = when (status) {
            is BridgeStatus.Pairing -> R.string.bridge_pair_title to getString(
                when (status.message) {
                    PairingStep.WAITING -> R.string.bridge_pair_waiting
                    PairingStep.WORKING -> R.string.bridge_pair_working
                    PairingStep.WRONG_CODE -> R.string.bridge_pair_wrong
                    PairingStep.NOT_FOUND -> R.string.bridge_pair_not_found
                },
            )
            is BridgeStatus.Waiting -> R.string.bridge_notification_waiting to getString(R.string.bridge_notification_waiting_text)
            is BridgeStatus.Asking -> R.string.bridge_notification_ask to getString(R.string.bridge_notification_ask_text, status.code)
            is BridgeStatus.Active -> R.string.bridge_notification_active to getString(
                if (status.online) R.string.bridge_notification_active_text else R.string.bridge_notification_offline,
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.until)),
            )
            else -> R.string.bridge_title to getString(R.string.bridge_preparing)
        }
        val builder = NotificationCompat.Builder(this, if (urgent) CHANNEL_URGENT else CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(status !is BridgeStatus.Asking)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent())
        if (status is BridgeStatus.Pairing && status.message != PairingStep.WORKING) {
            val input = RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.bridge_pair_hint)).build()
            // Yanıtın eklenebilmesi için değiştirilebilir olmalı; hedefi açıkça bu uygulamanın alıcısıdır.
            val reply = PendingIntent.getBroadcast(this, 1, action(ACTION_CODE), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(NotificationCompat.Action.Builder(0, getString(R.string.bridge_pair_write), reply).addRemoteInput(input).build())
        }
        val stop = PendingIntent.getBroadcast(this, 2, action(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder.addAction(0, getString(if (status is BridgeStatus.Asking) R.string.bridge_deny else R.string.bridge_stop), stop)
        val bridge = applicationContext.components.bridge
        if (status is BridgeStatus.Active) {
            val name = if (status.ownScreen) ACTION_MAIN_SCREEN else ACTION_OWN_SCREEN
            val change = PendingIntent.getBroadcast(this, 4, action(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(0, getString(if (status.ownScreen) R.string.bridge_to_main else R.string.bridge_to_own), change)
        }
        if (status is BridgeStatus.Active && status.ownScreen && bridge.options.value.marks && !bridge.watching.value) {
            val show = PendingIntent.getBroadcast(this, 3, action(ACTION_WATCH), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(0, getString(R.string.bridge_watch_show), show)
        }
        return builder.build()
    }

    private fun notifyResult(text: Int, urgent: Boolean = false) {
        val notification = NotificationCompat.Builder(this, if (urgent) CHANNEL_URGENT else CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.bridge_title))
            .setContentText(getString(text))
            .setAutoCancel(true)
            .setContentIntent(openIntent())
            .build()
        runCatching { getSystemService(NotificationManager::class.java)?.notify(ID + 1, notification) }
    }

    private fun openIntent() = PendingIntent.getActivity(
        this,
        0,
        Intent(this, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_BRIDGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(name: String) = Intent(this, BridgeActionReceiver::class.java).setAction(name)

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.bridge_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        manager.createNotificationChannel(NotificationChannel(CHANNEL_URGENT, getString(R.string.bridge_channel_urgent), NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        private const val CHANNEL = "kopru"
        private const val CHANNEL_URGENT = "kopru_istek"
        private const val ID = 4231
        const val KEY_CODE = "kod"
        const val ACTION_CODE = "com.gtarayici.browser.bridge.CODE"
        const val ACTION_WATCH = "com.gtarayici.browser.bridge.WATCH"
        const val ACTION_OWN_SCREEN = "com.gtarayici.browser.bridge.OWN_SCREEN"
        const val ACTION_MAIN_SCREEN = "com.gtarayici.browser.bridge.MAIN_SCREEN"
        const val ACTION_STOP = "com.gtarayici.browser.bridge.STOP"
    }
}

/** Bildirimdeki "Kodu yaz" ve "Durdur". */
class BridgeActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val bridge = context.components.bridge
        when (intent.action) {
            BridgeService.ACTION_CODE -> bridge.pair(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(BridgeService.KEY_CODE)?.toString().orEmpty())
            BridgeMessages.ACTION_ANSWER -> {
                val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(BridgeMessages.KEY_ANSWER)?.toString()
                bridge.messages.answer(intent.getIntExtra(BridgeMessages.EXTRA_ID, 0), typed ?: intent.getStringExtra(BridgeMessages.KEY_ANSWER).orEmpty())
            }
            BridgeService.ACTION_WATCH -> bridge.showWatcher()
            BridgeService.ACTION_OWN_SCREEN -> bridge.useOwnScreen(true)
            BridgeService.ACTION_MAIN_SCREEN -> bridge.useOwnScreen(false)
            BridgeService.ACTION_STOP -> bridge.stop()
        }
    }
}
