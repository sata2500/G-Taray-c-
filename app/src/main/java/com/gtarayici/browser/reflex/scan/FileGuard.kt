package com.gtarayici.browser.reflex.scan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.gtarayici.browser.BuildConfig
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.DownloadCompletionTracker
import com.gtarayici.browser.downloads.DownloadedFiles
import com.gtarayici.browser.reflex.ApkFacts
import com.gtarayici.browser.reflex.ApkInspector
import com.gtarayici.browser.reflex.ApkVerdict
import com.gtarayici.browser.update.Apks
import com.gtarayici.browser.vault.Vault
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.lib.state.ext.flow

/** Bir dosyanın tarama sonucu. */
data class ScanReport(
    val name: String,
    val sha256: String,
    /** İmza listesindeki adı; listede değilse null. */
    val threat: String?,
    /** Zararlı, arşivin içindeki bu dosyada bulundu. */
    val inside: String?,
    val app: ApkFacts?,
    val verdict: ApkVerdict?,
    val deep: DeepVerdict,
    val addresses: List<String>,
    val packer: String?,
    val partial: Boolean,
    /** Karşılaştırılan imza sayısı; liste henüz inmediyse 0. */
    val signatures: Int,
) {
    enum class Level { CLEAN, CAREFUL, SUSPICIOUS, MALWARE }

    val level: Level
        get() = when {
            threat != null -> Level.MALWARE
            deep.malicious || verdict?.level == ApkVerdict.Level.DANGER -> Level.SUSPICIOUS
            deep.suspicious || verdict?.level == ApkVerdict.Level.CAREFUL || partial -> Level.CAREFUL
            else -> Level.CLEAN
        }

    /**
     * Kendiliğinden karantinaya alınacak kadar kesin mi? Güçlü izinleri olan dürüst uygulamalar (ör. otomasyon) da yüksek
     * puan alabilir; bu yüzden puanın yanında kendini gizlediği de görülmelidir. Gerisi yerinde kalır, kurulurken uyarılır.
     */
    val quarantine: Boolean get() = threat != null || (deep.score >= 100 && deep.behaviours.any { it in HIDING })
}

private val HIDING = setOf(Behaviour.PACKED, Behaviour.TAMPERED, Behaviour.TEST_KEY, Behaviour.DROPPER)

/**
 * Reflex'in dosya taraması. İnen dosyalar açılmadan taranır, zararlı çıkan uygulamanın kendi alanındaki karantinaya alınır.
 * Tarama bütünüyle telefondadır: ne dosya ne de adı bir yere gönderilir; yalnızca imza listesi indirilir.
 */
class FileGuard(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: () -> BrowserStore,
    private val unmetered: () -> Boolean,
    private val enabled: () -> Boolean,
) {
    data class ListState(val count: Int = 0, val date: Long = 0, val updating: Boolean = false, val failed: Boolean = false)

    private val dir = File(context.filesDir, "tarama").apply { mkdirs() }
    private val listFile = File(dir, "liste.bin")
    private val prefs = context.getSharedPreferences("gtarayici_scan", Context.MODE_PRIVATE)
    private val updating = Mutex()
    private val scanning = Mutex()
    private val tracker = DownloadCompletionTracker()
    val quarantine = Quarantine(context)

    private val _list = MutableStateFlow(ListState())
    val list: StateFlow<ListState> = _list.asStateFlow()

    fun start() {
        scope.launch {
            store().flow().map { it.downloads }.distinctUntilChanged().collect { downloads ->
                tracker.newlyCompleted(downloads.values).filter(::worth).forEach { scope.launch(Dispatchers.IO) { check(it) } }
            }
        }
        scope.launch(Dispatchers.IO) {
            describe()
            // Kurulum için çözülmüş bir zararlı, yükleyici kapandıktan sonra önbellekte kalmasın.
            quarantine.clearInstall()
            quarantine.load()
            while (true) {
                val age = System.currentTimeMillis() - prefs.getLong(CHECKED, 0)
                // Yarım düzine megabayt: ilki hemen, yenilemeler mobil veride daha seyrek iner.
                if (enabled() && (_list.value.count == 0 || age !in 0..(if (unmetered()) FRESH else OLD))) update()
                delay(CHECK_EVERY)
            }
        }
    }

    /** Video, ses ve resimler taranmaz: çalıştırılamazlar ve çok büyüktürler. Kasadaki dosya şifrelidir. */
    private fun worth(download: DownloadState): Boolean {
        if (!enabled() || download.directoryPath.startsWith(Vault.DOWNLOAD_PREFIX) || (download.contentLength ?: 0) > MAX_FILE) return false
        val type = download.contentType.orEmpty().lowercase(java.util.Locale.ROOT)
        val name = download.fileName.orEmpty().lowercase(java.util.Locale.ROOT)
        return name.endsWith(".apk") || (listOf("video/", "audio/", "image/").none(type::startsWith) && name.substringAfterLast('.') !in MEDIA)
    }

    private suspend fun check(download: DownloadState) {
        val uri = DownloadedFiles.uri(context, download.fileName, download.directoryPath) ?: return
        val name = download.fileName ?: return
        try {
            val started = SystemClock.elapsedRealtime()
            val report = scan(uri, name) ?: return
            Diagnostics.log("dosya tarandı: ${report.level}, ${report.signatures} imza, ${SystemClock.elapsedRealtime() - started} ms", "tarama")
            if (!report.quarantine) return
            val id = quarantine.put(uri, report, download.contentType, download.url.takeUnless { download.private }.orEmpty()) ?: return
            if (DownloadedFiles.delete(context, name, download.directoryPath)) store().dispatch(DownloadAction.RemoveDownloadAction(download.id))
            withContext(Dispatchers.Main) { announce(id, name) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.log("dosya taranamadı (${e.javaClass.simpleName})", "tarama")
        }
    }

    /** Dosya uygulamanın önbelleğine alınıp okunur; aynı anda tek tarama yapılır. Okunamazsa null. */
    suspend fun scan(uri: Uri, name: String): ScanReport? = withContext(Dispatchers.IO) {
        scanning.withLock {
            val copy = File(context.cacheDir, if (name.endsWith(".apk", true)) "tarama.apk" else "tarama.dosya")
            try {
                val size = context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it, 256 * 1024) } } ?: return@withLock null
                if (size == 0L) return@withLock null
                inspect(copy, name) { !isActive }
            } finally {
                copy.delete()
            }
        }
    }

    private val apps by lazy { AppScan(context) }

    /** Yüklü uygulamaları tarar (bkz. [AppScan]); yalnızca kullanıcı isteyince. */
    suspend fun scanApps(progress: (Int, Int) -> Unit): AppScanResult = withContext(Dispatchers.IO) {
        if (_list.value.count == 0) update()
        scanning.withLock {
            openList().use { list -> apps.run(list, { file, name -> inspect(file, name, installed = true) { !isActive } }, progress) { !isActive } }
        }
    }

    /** [installed]: dosya telefonda kurulu uygulamanın kendisidir; "aynı geliştirici zaten yüklü" sayılmaz. */
    private fun inspect(file: File, name: String, installed: Boolean = false, cancelled: () -> Boolean): ScanReport {
        val signatures = openList()
        return signatures.use { list ->
            val facts = FileScanner(list).scan(file, cancelled)
            val app = if (facts.code != null || file.name.endsWith(".apk")) ApkInspector.read(context, file)?.let { if (installed) it.copy(sameOwner = null) else it } else null
            val owner = app?.let { info -> info.certificates.firstNotNullOfOrNull { list?.certificate(it) } ?: list?.packageName(info.packageName) }
            val code = facts.code?.copy(testKey = app?.testKey == true)
            // Mağazadan gelen uygulamanın güncellemesi: aynı geliştirici telefonda zaten var, yapısına puan verilmez.
            val deep = if (app == null || code == null) DeepVerdict(0, emptyList()) else DeepRules.verdict(code, app.permissions, app.powers, known = app.sameOwner == true)
            ScanReport(
                name = name,
                sha256 = facts.sha256,
                threat = facts.threat ?: owner?.let { "Stalkerware.$it" },
                inside = facts.inside,
                app = app,
                verdict = if (facts.code != null || name.endsWith(".apk", true)) ApkVerdict.of(app) else null,
                deep = deep,
                addresses = code?.addresses.orEmpty(),
                packer = code?.packer,
                partial = facts.partial,
                signatures = list?.size ?: 0,
            )
        }
    }

    private fun openList(): SignatureList? = if (!listFile.exists()) null else runCatching { SignatureList.open(listFile) }.getOrElse { listFile.delete(); null }

    private fun describe(failed: Boolean = false) {
        _list.value = openList()?.use { ListState(it.size, it.date, failed = failed) } ?: ListState(failed = failed)
    }

    /** İmza listesini yeniler; değişmediyse yalnızca sürümüne bakılır. */
    suspend fun update(): Boolean = withContext(Dispatchers.IO) {
        updating.withLock {
            _list.value = _list.value.copy(updating = true, failed = false)
            val fresh = File(dir, "yeni.bin")
            val done = runCatching {
                val version = fetch("surum.txt") { it.readText().trim() }
                if (version != prefs.getString(VERSION, null) || !listFile.exists()) {
                    fetch("liste.bin.gz") { packed -> java.util.zip.GZIPInputStream(packed.inputStream()).use { zip -> fresh.outputStream().use { copyLimited(zip, it) } } }
                    SignatureList.open(fresh).use { check(it.size > MIN_SIGNATURES) { "liste eksik" } }
                    scanning.withLock { check(fresh.renameTo(listFile)) { "dosya değiştirilemedi" } }
                    prefs.edit { putString(VERSION, version) }
                }
                prefs.edit { putLong(CHECKED, System.currentTimeMillis()) }
            }.onFailure {
                if (it is CancellationException) throw it
                Diagnostics.log("imza listesi yenilenemedi (${Diagnostics.describe(it)})", "tarama")
            }.isSuccess
            fresh.delete()
            describe(failed = !done)
            done
        }
    }

    private fun copyLimited(input: java.io.InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            total += count
            check(total <= MAX_LIST) { "liste çok büyük" }
            output.write(buffer, 0, count)
        }
    }

    /** Uygulama güncellemeleriyle aynı indirici: motorun ağ bileşeni GitHub'ın dosya yönlendirmesinde hata veriyor. */
    private fun <T> fetch(name: String, read: (File) -> T): T {
        val target = File(dir, "inen")
        return try {
            Apks.download("https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/$TAG/$name", target)
            read(target)
        } finally {
            target.delete()
        }
    }

    private fun announce(id: String, name: String) {
        val intent = PendingIntent.getActivity(
            context, id.hashCode(), FileReportActivity.quarantined(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.scan_channel), NotificationManager.IMPORTANCE_HIGH))
        runCatching {
            manager.notify(
                id.hashCode(),
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_site)
                    .setContentTitle(context.getString(R.string.scan_caught_title))
                    .setContentText(context.getString(R.string.scan_caught_text, name))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.scan_caught_text, name)))
                    .setContentIntent(intent)
                    .setAutoCancel(true)
                    .build(),
            )
        }
        // Tarayıcı öndeyse sonuç hemen gösterilir; arka plandaysa bildirim yeter (Android arkadan pencere açtırmaz).
        runCatching { context.startActivity(FileReportActivity.quarantined(context, id)) }
    }

    private companion object {
        const val TAG = "zararli-listesi"
        const val CHANNEL = "zararli_dosya"
        const val VERSION = "version"
        const val CHECKED = "checked"
        const val MAX_FILE = 2_000_000_000L
        const val MIN_SIGNATURES = 300_000
        const val MAX_LIST = 64L * 1024 * 1024
        val FRESH = TimeUnit.DAYS.toMillis(3)
        val OLD = TimeUnit.DAYS.toMillis(7)
        val CHECK_EVERY = TimeUnit.HOURS.toMillis(3)
        val MEDIA = setOf("mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "srt", "vtt")
    }
}
