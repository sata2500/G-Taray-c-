package com.gtarayici.browser.reading

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics

/**
 * Sesli kitap okumasını ön planda tutar: ekran kapalıyken ve uygulama arka plandayken okuma sürer.
 *
 * Bildirimde ve kilit ekranında önceki/sonraki paragraf, oynat-duraklat ve kapat düğmeleri bulunur. Medya oturumu
 * sayesinde kulaklık ve Bluetooth tuşları da çalışır. Kulaklık çıkarılınca okuma duraklar.
 */
class NarrationService : Service() {
    private val narrator by lazy { components.narrator }
    private lateinit var session: MediaSession
    private var foreground = false
    private var noisyRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) narrator.pause()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.narration_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        session = MediaSession(this, "G-Tarayici-SesliKitap").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = narrator.play()
                override fun onPause() = narrator.pause()
                override fun onStop() = narrator.close()
                override fun onSkipToNext() = narrator.skip(1)
                override fun onSkipToPrevious() = narrator.skip(-1)
                override fun onFastForward() = narrator.skipChapter(1)
                override fun onRewind() = narrator.skipChapter(-1)
            })
            isActive = true
        }
        narrator.onChanged = { refresh() }
        // startForegroundService'ten sonra kısa süre içinde ön plana geçilmesi zorunludur.
        updateSession()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        runCatching { ServiceCompat.startForeground(this, ID, buildNotification(), type) }
            .onSuccess { foreground = true }
            .onFailure { Diagnostics.log("sesli okuma hizmeti ön plana alınamadı: ${it.javaClass.simpleName}", "sesli okuma") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> narrator.toggle()
            ACTION_NEXT -> narrator.skip(1)
            ACTION_PREVIOUS -> narrator.skip(-1)
            ACTION_CLOSE -> narrator.close()
        }
        refresh()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        narrator.onChanged = {}
        stopped()
        if (noisyRegistered) runCatching { unregisterReceiver(noisyReceiver) }
        session.release()
        super.onDestroy()
    }

    private fun refresh() {
        if (!narrator.active) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foreground = false
            stopSelf()
            return
        }
        updateSession()
        val notification = buildNotification()
        if (narrator.playing) {
            if (!noisyRegistered) {
                ContextCompat.registerReceiver(this, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
                noisyRegistered = true
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
            runCatching { ServiceCompat.startForeground(this, ID, notification, type) }
                .onSuccess { foreground = true }
                .onFailure { Diagnostics.log("sesli okuma hizmeti ön plana alınamadı: ${it.javaClass.simpleName}", "sesli okuma") }
        } else {
            if (noisyRegistered) {
                runCatching { unregisterReceiver(noisyReceiver) }
                noisyRegistered = false
            }
            // Duraklatılınca bildirim kalır ama kaydırılarak kapatılabilir.
            if (foreground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                foreground = false
            }
            runCatching { getSystemService(NotificationManager::class.java)?.notify(ID, notification) }
        }
    }

    private fun updateSession() {
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(if (narrator.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, narrator.rate)
                .build(),
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, narrator.chapterTitle ?: narrator.title)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, narrator.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, narrator.author ?: narrator.title)
                .apply { narrator.cover?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                .build(),
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val playing = narrator.playing
        val percent = (narrator.progress * 100).toInt()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pip_play)
            .setContentTitle(narrator.title)
            .setContentText(listOfNotNull(narrator.chapterTitle, "%$percent").joinToString(" · "))
            .setLargeIcon(narrator.cover)
            .setContentIntent(open)
            .setDeleteIntent(command(ACTION_CLOSE))
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(action(R.drawable.ic_pip_previous, R.string.narration_previous, ACTION_PREVIOUS))
            .addAction(
                if (playing) action(R.drawable.ic_pip_pause, R.string.pip_pause, ACTION_TOGGLE)
                else action(R.drawable.ic_pip_play, R.string.pip_play, ACTION_TOGGLE),
            )
            .addAction(action(R.drawable.ic_pip_next, R.string.narration_next, ACTION_NEXT))
            .addAction(action(R.drawable.ic_close, R.string.narration_close, ACTION_CLOSE))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun command(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(), Intent(this, NarrationService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(icon: Int, title: Int, action: String): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(this, icon), getString(title), command(action)).build()

    companion object {
        private const val CHANNEL = "narration"
        private const val ID = 9300
        private const val ACTION_TOGGLE = "com.gtarayici.browser.narration.TOGGLE"
        private const val ACTION_NEXT = "com.gtarayici.browser.narration.NEXT"
        private const val ACTION_PREVIOUS = "com.gtarayici.browser.narration.PREVIOUS"
        private const val ACTION_CLOSE = "com.gtarayici.browser.narration.CLOSE"

        @Volatile private var running = false

        /** Anlatıcının durumu değişti: hizmet gerekirse başlatılır, açıksa bildirimi güncellenir. */
        internal fun update(context: Context) {
            val narrator = context.components.narrator
            val intent = Intent(context, NarrationService::class.java)
            if (narrator.playing && !running) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
                    .onSuccess { running = true }
                    .onFailure { Diagnostics.log("sesli okuma hizmeti başlatılamadı: ${it.javaClass.simpleName}", "sesli okuma") }
            }
        }

        internal fun stopped() {
            running = false
        }
    }
}
