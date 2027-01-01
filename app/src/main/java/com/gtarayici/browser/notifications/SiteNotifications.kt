package com.gtarayici.browser.notifications

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.engine.PageLimits
import mozilla.components.concept.engine.webnotifications.WebNotificationDelegate
import com.gtarayici.browser.search.ExternalUrls
import com.gtarayici.browser.webapp.WebAppActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.serviceworker.ServiceWorkerDelegate
import mozilla.components.feature.webnotifications.WebNotificationFeature
import mozilla.components.feature.webnotifications.WebNotificationIntentProcessor
import org.mozilla.geckoview.WebNotification

/** Bildirime dokununca gösterilecek yer (saf, test edilebilir). */
internal object NotificationTarget {
    data class Tab(val id: String, val url: String, val lastAccess: Long)

    fun origin(url: String?): String? {
        val match = Regex("^(https?)://([^/?#]+)", RegexOption.IGNORE_CASE).find(url.orEmpty()) ?: return null
        return "${match.groupValues[1]}://${match.groupValues[2].substringAfterLast('@')}".lowercase()
    }

    /** Bildirimi gönderen sitenin açık sekmesi: önce aynı sayfa, sonra sitenin en son bakılan sekmesi. */
    fun tab(tabs: List<Tab>, source: String): Tab? {
        val origin = origin(source) ?: return null
        return tabs.firstOrNull { it.url == source } ?: tabs.filter { origin(it.url) == origin }.maxByOrNull { it.lastAccess }
    }
}

/**
 * Sitelerin gönderdiği bildirimler Android bildirimi olarak gösterilir; izin site başına sorulur ve site bilgisi
 * sayfasından değiştirilir. Uygulama kapalıyken gelen iletiler için bkz. push/SitePush.
 */
class SiteNotifications(private val context: Context, private val components: Components) {
    private val clicks by lazy { WebNotificationIntentProcessor(components.engine) }

    fun start() {
        val feature = WebNotificationFeature(
            context = context,
            engine = components.engine,
            browserIcons = components.icons,
            smallIcon = R.drawable.ic_stat_site,
            sitePermissionsStorage = components.permissionStorage,
            activityClass = BrowserActivity::class.java,
            notificationsDelegate = components.notificationsDelegate,
        )
        // Bildirim bütün alanlarıyla Android'e tek parça verilir; sınırı aşan bildirim uygulamayı kapattırırdı, gösterilmez.
        components.engine.registerWebNotificationDelegate(object : WebNotificationDelegate by feature {
            override fun onShowNotification(webNotification: mozilla.components.concept.engine.webnotifications.WebNotification) = with(webNotification) {
                val size = listOf(title, body, tag, sourceUrl, iconUrl).sumOf { it?.length ?: 0 }
                if (size > PageLimits.NOTIFICATION) kotlinx.coroutines.CompletableDeferred(false) else feature.onShowNotification(this)
            }
        })
        // Sitenin arka plan betiği bildirime dokununca yeni pencere isteyebilir (clients.openWindow).
        components.engine.registerServiceWorkerDelegate(object : ServiceWorkerDelegate {
            override fun addNewTab(engineSession: EngineSession): Boolean {
                components.tabsUseCases.addTab(
                    url = "",
                    selectTab = true,
                    startLoading = false,
                    engineSession = engineSession,
                    contextId = components.profiles.activeProfile.contextId,
                )
                return true
            }
        })
    }

    /**
     * Bildirime dokunuldu: önce siteye bildirilir; site kendisi bir sekme açmazsa bildirimi gönderen sekme (ya da yüklü web
     * uygulaması) öne getirilir, o da yoksa adresi açılır. Niyet bir site bildirimine ait değilse false döner.
     */
    fun onIntent(activity: Activity, intent: Intent, openTab: (String) -> Unit, openUrl: (String) -> Unit): Boolean {
        if (!intent.hasExtra(EXTRA)) return false
        // Etkinlik dışarıya açık: başka uygulamanın bozuk eki uygulamayı düşürmesin.
        val notification = runCatching { IntentCompat.getParcelableExtra(intent, EXTRA, WebNotification::class.java) }.getOrNull() ?: return true
        val store = components.store
        val before = store.state.tabs.map { it.id }.toSet()
        runCatching { clicks.process(intent) }
        val source = notification.source ?: notification.origin ?: return true
        components.applicationScope.launch {
            delay(SITE_TURN_MS)
            val state = store.state
            if (state.tabs.any { it.id !in before }) return@launch
            if (showWebApp(activity, source)) return@launch
            val contextId = components.profiles.activeProfile.contextId
            val tabs = state.tabs.filter { it.content.private == notification.privateBrowsing && (it.contextId == contextId || it.content.private) }
                .map { NotificationTarget.Tab(it.id, it.content.url, it.lastAccess) }
            val tab = NotificationTarget.tab(tabs, source)
            when {
                tab != null -> openTab(tab.id)
                !notification.privateBrowsing && ExternalUrls.isAllowed(source) -> openUrl(source)
            }
        }
        return true
    }

    /** Siteyi gösteren açık bir web uygulaması penceresi varsa öne getirir. */
    private fun showWebApp(activity: Activity, source: String): Boolean {
        val origin = NotificationTarget.origin(source)
        if (components.store.state.customTabs.none { NotificationTarget.origin(it.content.url) == origin }) return false
        val tasks = runCatching { activity.getSystemService(ActivityManager::class.java).appTasks }.getOrNull().orEmpty()
        val task = tasks.firstOrNull { task ->
            val base = runCatching { task.taskInfo?.baseIntent }.getOrNull()
            base?.component?.className == WebAppActivity::class.java.name && NotificationTarget.origin(base?.data?.toString()) == origin
        } ?: return false
        task.moveToFront()
        return true
    }

    private companion object {
        /** Mozilla bileşeninin bildirime koyduğu ek (bkz. NativeNotificationBridge). */
        const val EXTRA = "mozac.feature.webnotifications.generic.onclick"

        /** Sitenin kendi dokunma işleyicisine tanınan süre. */
        const val SITE_TURN_MS = 600L
    }
}
