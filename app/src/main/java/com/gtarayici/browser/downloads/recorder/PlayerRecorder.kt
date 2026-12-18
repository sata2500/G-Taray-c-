package com.gtarayici.browser.downloads.recorder

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.manager.DownloadNames
import com.gtarayici.browser.downloads.manager.PublicFile
import com.gtarayici.browser.media.TrackMuxer
import com.gtarayici.browser.ui.feedback.UiText
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/**
 * Oynatıcıdan kayıt: sayfanın kendi oynatıcısının parça parça aldığı görüntü ve ses (Media Source Extensions)
 * yardımcı eklentinin `recorder.js` betiğiyle kopyalanır, burada izlere göre dosyaya yazılır ve kayıt bitince
 * yeniden kodlamadan tek bir video dosyasında birleştirilir.
 *
 * Adresleri dışarıdan çözmeye (ör. YouTube'un değişen akış yöntemi) bağlı değildir; oynatıcı videoyu oynatabildiği
 * sürece çalışır. Video, kayıt sırasında sessiz ve hızlandırılmış oynatılır.
 */
class PlayerRecorder(private val context: Context, private val store: BrowserStore, private val scope: CoroutineScope) {
    private var extension: WebExtension? = null
    private val ports = ConcurrentHashMap<EngineSession, MutableSet<Port>>()

    private class Track(val id: Int, val source: Int, val mime: String, val file: File) {
        val out = FileOutputStream(file)
        var bytes = 0L
    }

    private class Recording(
        val id: String,
        val tabId: String,
        val private: Boolean,
        val dir: File,
        val notificationId: Int,
    ) {
        val tracks = ConcurrentHashMap<Int, Track>()
        val writer = Executors.newSingleThreadExecutor()
        @Volatile var started = false
        @Volatile var finished = false
        @Volatile var progress = 0f
        @Volatile var lastNotified = 0L
        @Volatile var stopRequested = false
    }

    /** Oturum → süren kayıt. */
    private val recordings = ConcurrentHashMap<EngineSession, Recording>()

    private val handler = object : MessageHandler {
        override fun onPortConnected(port: Port) {
            val session = port.engineSession ?: return
            ports.getOrPut(session) { java.util.Collections.newSetFromMap(ConcurrentHashMap()) }.add(port)
        }

        override fun onPortDisconnected(port: Port) {
            val session = port.engineSession ?: return
            ports[session]?.remove(port)
        }

        override fun onPortMessage(message: Any, port: Port) {
            val json = message as? JSONObject ?: return
            val session = port.engineSession ?: return
            val recording = recordings[session] ?: return
            when (json.optString("type")) {
                "rec-hello" -> if (json.optBoolean("armed") && !recording.started) {
                    recording.started = true
                    Diagnostics.log("oynatıcıdan kayıt başladı", "indirme")
                    notify(recording, context.getString(R.string.rec_running), 0f)
                }
                "rec-data" -> {
                    val data = json.optString("data")
                    val trackId = json.optInt("track")
                    val source = json.optInt("source")
                    val mime = json.optString("mime")
                    recording.writer.execute {
                        runCatching {
                            val track = recording.tracks.getOrPut(trackId) {
                                Track(trackId, source, mime, File(recording.dir, "track$trackId.${extensionOf(mime)}"))
                            }
                            val bytes = Base64.decode(data, Base64.DEFAULT)
                            // Telefonda yer azalırsa ya da kayıt çok büyürse o ana kadarki kısım kaydedilip durulur.
                            val total = recording.tracks.values.sumOf { it.bytes }
                            if (recording.dir.usableSpace < MIN_FREE_BYTES || total > MAX_RECORDING_BYTES) {
                                if (!recording.stopRequested) {
                                    recording.stopRequested = true
                                    ports[session].orEmpty().forEach { p -> runCatching { p.postMessage(JSONObject().put("type", "rec-stop")) } }
                                }
                                return@runCatching
                            }
                            track.out.write(bytes)
                            track.bytes += bytes.size
                        }.onFailure { Diagnostics.log("kayıt parçası yazılamadı: ${it.javaClass.simpleName}", "indirme") }
                    }
                }
                "rec-progress" -> {
                    val duration = json.optDouble("d")
                    if (duration > 0) {
                        recording.progress = (json.optDouble("t") / duration).toFloat().coerceIn(0f, 1f)
                        val now = System.currentTimeMillis()
                        if (now - recording.lastNotified > 1_500) {
                            recording.lastNotified = now
                            notify(recording, context.getString(R.string.rec_running), recording.progress)
                        }
                    }
                }
                "rec-end" -> finish(session, recording, json.optString("title"), json.optString("reason"))
                "rec-error" -> fail(session, recording, context.getString(R.string.rec_drm))
            }
        }
    }

    /** Yardımcı eklenti kurulunca çağrılır. */
    fun attach(helper: WebExtension) {
        extension = helper
        scope.launch {
            store.flow()
                .map { state -> (state.tabs + state.customTabs).mapNotNull { it.engineState.engineSession } }
                .distinctUntilChanged()
                .collect { sessions -> sessions.forEach(::register) }
        }
    }

    private fun register(session: EngineSession) {
        val helper = extension ?: return
        if (!helper.hasContentMessageHandler(session, APP)) helper.registerContentMessageHandler(session, APP, handler)
    }

    /** Bu sekmede oynatıcıdan kayıt yapılabilir mi (sayfada parça parça akan bir video var mı)? */
    fun canRecord(tab: TabSessionState?): Boolean {
        val session = tab?.engineState?.engineSession ?: return false
        return ports[session].orEmpty().isNotEmpty()
    }

    fun isRecording(tab: TabSessionState?): Boolean = tab?.engineState?.engineSession?.let { recordings.containsKey(it) } == true

    /**
     * Kaydı başlatır: oynatıcının bulunduğu çerçeve yeniden yüklenir ve kayıt videonun başından itibaren alınır.
     * Sayfada parça parça akan video yoksa false.
     */
    fun start(tab: TabSessionState): Boolean {
        val session = tab.engineState.engineSession ?: return false
        val targets = ports[session].orEmpty().toList()
        if (targets.isEmpty() || recordings.containsKey(session)) return false
        val id = UUID.randomUUID().toString()
        val dir = File(context.cacheDir, "rec-$id").apply { mkdirs() }
        val recording = Recording(id, tab.id, tab.content.private, dir, NOTIFICATION_BASE + (id.hashCode() and 0xFFF))
        recordings[session] = recording
        targets.forEach { runCatching { it.postMessage(JSONObject().put("type", "rec-arm")) } }
        notify(recording, context.getString(R.string.rec_preparing), 0f)
        // Sayfa yeniden yüklenip kayıt başlamazsa vazgeçilir.
        scope.launch {
            delay(START_TIMEOUT_MS)
            if (!recording.started && recordings[session] === recording) fail(session, recording, context.getString(R.string.rec_not_started))
        }
        return true
    }

    /** Süren kaydı durdurur; o ana kadar kaydedilen kısım kaydedilir. */
    fun stop(tab: TabSessionState) {
        val session = tab.engineState.engineSession ?: return
        ports[session].orEmpty().forEach { runCatching { it.postMessage(JSONObject().put("type", "rec-stop")) } }
    }

    private fun finish(session: EngineSession, recording: Recording, title: String, reason: String) {
        if (recording.finished) return
        recording.finished = true
        recordings.remove(session)
        notify(recording, context.getString(R.string.rec_merging), 1f)
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                // Bekleyen yazmalar bitsin.
                withContext(recording.writer.asCoroutineDispatcher()) { recording.tracks.values.forEach { it.out.flush(); it.out.close() } }
                recording.writer.shutdown()
                // Reklamlar ayrı bir oynatıcı kaynağında akar: en çok veri gelen kaynak asıl videodur.
                val source = recording.tracks.values.groupBy { it.source }.maxByOrNull { (_, list) -> list.sumOf { it.bytes } }?.value
                    ?: error("Kaydedilecek görüntü gelmedi")
                val video = source.filter { it.mime.startsWith("video") }.maxByOrNull { it.bytes }
                val audio = source.filter { it.mime.startsWith("audio") }.maxByOrNull { it.bytes }
                val name = DownloadNames.sanitize(title.removeSuffix(" - YouTube").ifBlank { "video" })
                val (file, ext, mime) = when {
                    video != null && audio != null -> {
                        val webm = video.mime.contains("webm") || audio.mime.contains("webm")
                        val out = File(recording.dir, if (webm) "out.webm" else "out.mp4")
                        runCatching {
                            if (webm) TrackMuxer.muxWebm(video.file, audio.file, out) else TrackMuxer.mux(video.file, audio.file, out)
                            Triple(out, if (webm) "webm" else "mp4", if (webm) "video/webm" else "video/mp4")
                        }.getOrElse {
                            // Birleştirilemedi: en azından görüntü kaydedilir.
                            Diagnostics.log("kayıt birleştirilemedi: ${it.javaClass.simpleName}", "indirme")
                            Triple(video.file, extensionOf(video.mime), video.mime.substringBefore(';'))
                        }
                    }
                    video != null -> Triple(video.file, extensionOf(video.mime), video.mime.substringBefore(';'))
                    audio != null -> Triple(audio.file, if (audio.mime.contains("webm")) "webm" else "m4a", audio.mime.substringBefore(';'))
                    else -> error("Kaydedilecek görüntü gelmedi")
                }
                publish(recording, file, "$name.$ext", mime)
            }
            recording.dir.deleteRecursively()
            withContext(Dispatchers.Main) {
                result.onSuccess { saved ->
                    val partial = reason == "stopped"
                    Diagnostics.log("oynatıcıdan kayıt bitti${if (partial) " (yarıda durduruldu)" else ""}", "indirme")
                    done(recording, context.getString(if (partial) R.string.rec_saved_partial else R.string.rec_saved, saved), success = true)
                    context.components.messenger.success(UiText.res(R.string.rec_saved, saved))
                }.onFailure {
                    Diagnostics.log("oynatıcıdan kayıt kaydedilemedi: ${it.javaClass.simpleName}", "indirme")
                    done(recording, context.getString(R.string.rec_failed), success = false)
                }
            }
        }
    }

    private fun fail(session: EngineSession, recording: Recording, message: String) {
        recordings.remove(session)
        recording.finished = true
        recording.writer.shutdownNow()
        recording.tracks.values.forEach { runCatching { it.out.close() } }
        recording.dir.deleteRecursively()
        Diagnostics.log("oynatıcıdan kayıt yapılamadı: $message", "indirme")
        done(recording, message, success = false)
        context.components.messenger.error(UiText.Plain(message))
    }

    /** Dosyayı İndirilenler'e (gizli sekmede ayar açıksa kasaya) kaydeder; kaydedilen adı döndürür. */
    private suspend fun publish(recording: Recording, file: File, name: String, mime: String): String {
        val components = context.components
        val id = "rec-" + recording.id
        val size = file.length()
        val (directory, saved) = if (recording.private && components.settings.encryptPrivateDownloads.value) {
            val item = components.vault.import(file, name, mime)
            com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX + item.id to item.name
        } else {
            // Diğer indirmeler gibi türüne göre klasöre (ör. G-Tarayıcı/Videolar) kaydedilir.
            val target = PublicFile.create(context, name, mime, base = components.downloadPrefs.folderFor(name, mime))
            val out = target.outputStream()
            file.inputStream().use { it.copyTo(out, 256 * 1024) }
            out.flush()
            target.commit()
        }
        withContext(Dispatchers.Main) {
            val state = DownloadState(
                id = id,
                url = store.state.tabs.firstOrNull { it.id == recording.tabId }?.content?.url ?: "https://",
                fileName = saved,
                contentType = mime,
                contentLength = size,
                currentBytesCopied = size,
                status = DownloadState.Status.COMPLETED,
                directoryPath = directory,
                private = recording.private,
                skipConfirmation = true,
            )
            // Mozilla'nın indirme ara katmanı yeni kayıtta kendi indiricisini başlatmasın diye önce "başarısız" eklenir.
            store.dispatch(DownloadAction.AddDownloadAction(state.copy(status = DownloadState.Status.FAILED)))
            store.dispatch(DownloadAction.UpdateDownloadAction(state))
        }
        return saved
    }

    private fun channel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.rec_channel), NotificationManager.IMPORTANCE_LOW))
        }
    }

    @SuppressLint("MissingPermission")
    private fun notify(recording: Recording, text: String, progress: Float) {
        channel()
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val title = context.getString(if (recording.private) R.string.rec_title_private else R.string.rec_title)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(if (progress > 0f && progress < 1f) "$text · %${(progress * 100).toInt()}" else text)
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager.notify(recording.notificationId, notification) }
    }

    @SuppressLint("MissingPermission")
    private fun done(recording: Recording, text: String, success: Boolean) {
        channel()
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(if (recording.private) R.string.rec_title_private else R.string.rec_title))
            .setContentText(if (recording.private) context.getString(if (success) R.string.rec_saved_private else R.string.rec_failed) else text)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(recording.notificationId, notification) }
    }

    companion object {
        private const val APP = "gtRecorder"
        private const val CHANNEL = "player_recorder"
        private const val NOTIFICATION_BASE = 9100
        private const val START_TIMEOUT_MS = 25_000L
        private const val MIN_FREE_BYTES = 500L * 1024 * 1024
        private const val MAX_RECORDING_BYTES = 8L * 1024 * 1024 * 1024

        internal fun extensionOf(mime: String): String = when {
            mime.contains("webm") -> "webm"
            mime.startsWith("audio/mp4") -> "m4a"
            mime.contains("mp2t") -> "ts"
            else -> "mp4"
        }
    }
}
