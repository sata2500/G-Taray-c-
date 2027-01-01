package com.gtarayici.browser.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.reading.SavedPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.Engine.BrowsingData

/** Site adlarından "asıl alan adı" ve silinecekler (saf, test edilebilir). */
object WipePlan {
    private val SECOND_LEVEL = setOf(
        "com", "co", "org", "net", "gov", "gob", "edu", "ac", "mil", "bel", "k12", "av", "dr", "gen", "web", "biz", "info", "name", "tel", "tv", "pol", "or", "ne", "go",
    )

    /** "m.haber.ornek.com.tr" → "ornek.com.tr"; IP adresi olduğu gibi kalır. */
    fun domain(host: String): String {
        val name = host.trim().trim('.').lowercase()
        if (name.isEmpty() || ':' in name || name.all { it.isDigit() || it == '.' }) return name
        val parts = name.split('.')
        val keep = if (parts.size > 2 && parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    /** Kullanıcının yazdığı "https://www.ornek.com/yol" ya da "ornek.com" → korunacak alan adı; geçersizse null. */
    fun protect(input: String): String? {
        val host = SavedPages.siteOf(input.trim().let { if ("://" in it) it else "https://$it" })
        return domain(host).takeIf { '.' in it && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
    }

    /** Korunan siteler varken tek tek silinecek alan adları. */
    fun targets(hosts: Collection<String>, keep: Set<String>): List<String> =
        hosts.asSequence().map(::domain).filter { it.isNotEmpty() && it !in keep }.distinct().toList()
}

/**
 * Tarama verilerini tek seferde siler: sekmeler, geçmiş, çerezler, site verileri, önbellek. Korunan sitelerin çerezleri
 * ve verileri kalır (oturumlar kapanmaz). Yer imleri, parolalar, indirilenler ve saklanan sayfalar silinmez.
 */
class Wiper(
    private val context: Context,
    private val engine: Engine,
    /** Geçmişi ve son kapatılan sekmeleri siler. */
    private val clearHistory: suspend () -> Unit,
    /** Geçmişteki adresler. */
    private val visited: suspend () -> List<String>,
    /** Açık sekmelerin adresleri. */
    private val openUrls: () -> List<String>,
    private val closeTabs: () -> Unit,
    /** Çerezi olan bütün siteler (yardımcı eklentiden). */
    private val cookieHosts: suspend () -> List<String>,
    /** Sitelerin kapalıyken bildirim aboneliklerini iptal eder. */
    private val forgetPush: () -> Unit,
) {
    private val prefs = context.getSharedPreferences("gtarayici_wipe", Context.MODE_PRIVATE)
    private val _protected = MutableStateFlow(prefs.getStringSet(PROTECTED, null).orEmpty().toSet())
    val protected: StateFlow<Set<String>> = _protected.asStateFlow()

    fun setProtected(domains: Set<String>) {
        _protected.value = domains
        prefs.edit { putStringSet(PROTECTED, domains) }
    }

    suspend fun wipe() {
        val keep = _protected.value
        val hosts = if (keep.isEmpty()) {
            emptyList()
        } else {
            val seen = withContext(Dispatchers.IO) { visited().map(SavedPages::siteOf) }
            WipePlan.targets(seen + openUrls().map(SavedPages::siteOf) + cookieHosts(), keep)
        }
        closeTabs()
        withContext(Dispatchers.IO) { clearHistory() }
        forgetPush()
        if (keep.isEmpty()) {
            clear(BrowsingData.all(), null)
        } else {
            clear(BrowsingData.allCaches(), null)
            hosts.forEach { clear(BrowsingData.allSiteData(), it) }
        }
        Diagnostics.log("tarama verileri silindi (${if (keep.isEmpty()) "tümü" else "${hosts.size} site; ${keep.size} site korundu"})", "gizlilik")
    }

    private suspend fun clear(data: BrowsingData, host: String?) = withContext(Dispatchers.Main) {
        withTimeoutOrNull(CLEAR_TIMEOUT_MS) {
            suspendCancellableCoroutine { done ->
                val finish = { if (done.isActive) done.resumeWith(Result.success(Unit)) }
                runCatching { engine.clearData(data, host, onSuccess = finish, onError = { finish() }) }.onFailure { finish() }
            }
        }
    }

    /**
     * Uygulama en son kullanıcı tarafından mı kapatıldı (son uygulamalardan atma, "durmaya zorla")? Sistemin bellek için
     * kapatması, çökme ya da güncelleme sayılmaz: kullanıcı hiçbir şey kapatmadan verisini yitirmesin.
     */
    fun closedByUser(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val last = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, EXITS)
                .firstOrNull { it.processName == context.packageName }
        }.getOrNull() ?: return false
        return last.reason !in NOT_BY_USER
    }

    private companion object {
        const val PROTECTED = "protected"
        const val CLEAR_TIMEOUT_MS = 8_000L
        const val EXITS = 24
        val NOT_BY_USER = setOf(
            // Bazı telefonlarda bellek için kapatma da "sinyal" diye bildirilir.
            ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_DEPENDENCY_DIED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
            ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
        )
    }
}
