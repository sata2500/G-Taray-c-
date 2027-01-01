package com.gtarayici.browser.watch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Sırası gelen sayfaları arka planda denetler. Kendi küçük sürecinde (":izle") çalışır: tarayıcı motoru başlatılmaz, iş
 * bitince süreç kapanır. Ağ yokken ve pil azken sistem işi bekletir.
 */
class WatchJob : JobService() {
    private var stopped: AtomicBoolean? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val stop = AtomicBoolean(false).also { stopped = it }
        thread(name = "gt-izle") {
            runCatching { WatchChecker.run(applicationContext, onlyDue = true) { stop.get() } }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped?.set(true)
        // Kalanlar sıradaki turda denetlenir.
        return false
    }

    companion object {
        private const val JOB_ID = 0x475401
        private const val HOUR = 3_600_000L

        /** İzlenen sayfalara göre işi kurar, hiç sayfa kalmadıysa kaldırır. */
        fun schedule(context: Context, pages: List<WatchedPage>) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (pages.isEmpty()) return scheduler.cancel(JOB_ID)
            val period = pages.minOf { it.hours } * HOUR
            // Aynı aralıkla yeniden kurmak sayacı başa alırdı.
            if (scheduler.getPendingJob(JOB_ID)?.intervalMillis == period) return
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, WatchJob::class.java))
                    .setPeriodic(period)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

object WatchChecker {
    private const val CHANNEL = "izlenen_sayfalar"
    private const val GROUP = "izleme"

    /** Denetler, sonucu yazar, değişenler için bildirim gösterir. Denetlenen sayfa sayısını döner. */
    fun run(context: Context, onlyDue: Boolean, ids: Set<String>? = null, stopped: () -> Boolean = { false }): Int {
        val store = WatchedPages(context)
        // Yol hiç yazılmadıysa (ya da okunamıyorsa) nereden çıkılacağı bilinmiyordur; denetlenmez.
        val route = store.route() ?: return 0
        val now = System.currentTimeMillis()
        val due = store.reload().filter { (ids == null || it.id in ids) && (!onlyDue || it.due(now)) && route.allows(it) }
        var done = 0
        for (page in due) {
            if (stopped()) break
            val reading = runCatching { WatchRules.read(WatchFetcher.document(page.url, route.port), page.mode, page.selector) }.getOrNull()
            // İndirilirken yol değiştiyse (VPN açıldı) ya da kullanıcı izlemeyi sildiyse sonuç yine güvenle yazılır: kayıt yeniden okunur.
            var told: Pair<WatchedPage, Change>? = null
            store.update { list ->
                list.map { current ->
                    if (current.id != page.id) return@map current
                    val (next, change) = current.after(reading, System.currentTimeMillis())
                    if (change != null) told = next to change
                    next
                }
            }
            told?.let { (next, change) -> notify(context, next, change, hidden = next.profileId in route.locked) }
            done++
        }
        return done
    }

    private fun notify(context: Context, page: WatchedPage, change: Change, hidden: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.watch_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val title = when {
            page.mode == WatchMode.PRICE && change.drop -> R.string.watch_price_dropped
            page.mode == WatchMode.PRICE -> R.string.watch_price_rose
            else -> R.string.watch_changed
        }
        val intent = Intent(context, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_WATCHED)
            .putExtra(BrowserActivity.EXTRA_WATCH_ID, page.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_site)
            .setContentTitle(context.getString(title))
            .setContentText(if (hidden) context.getString(R.string.watch_hidden) else "${page.title}: ${change.text}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (hidden) context.getString(R.string.watch_hidden) else "${page.title}\n${change.text}"))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(context, page.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setGroup(GROUP)
            .build()
        runCatching { manager.notify(page.id, page.id.hashCode(), notification) }
    }

    fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id, id.hashCode())
    }
}
