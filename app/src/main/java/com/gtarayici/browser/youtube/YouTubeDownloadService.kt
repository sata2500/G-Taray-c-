package com.gtarayici.browser.youtube

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.edit
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.manager.DownloadSink
import com.gtarayici.browser.downloads.manager.ProxiedClient
import com.gtarayici.browser.downloads.manager.PublicFile
import com.gtarayici.browser.downloads.manager.RequestContext
import com.gtarayici.browser.downloads.manager.Segment
import com.gtarayici.browser.downloads.manager.SegmentPlanner
import com.gtarayici.browser.downloads.manager.SegmentProgress
import com.gtarayici.browser.downloads.manager.SegmentedDownloader
import com.gtarayici.browser.ui.feedback.ErrorArea
import com.gtarayici.browser.ui.feedback.HumanErrors
import com.gtarayici.browser.ui.feedback.ProgressEstimator
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import org.json.JSONObject

/**
 * YouTube indirmelerini bildirimle arka planda yürütür.
 *
 * - Aynı anda [YouTubeTransfer.MAX_PARALLEL_JOBS] indirme sürer, fazlası sırada bekler; her birinin kendi bildirimi vardır.
 * - Görüntü ve ses aynı anda, her biri birkaç bağlantıdan kısa parçalar halinde indirilir (YouTube tek ve uzun bir
 *   bağlantıyı yaklaşık oynatma hızına kadar yavaşlatır).
 * - Kopan bağlantı kaldığı bayttan sürer; internet giderse gelmesi beklenir; süresi dolan akış adresi yenilenir.
 * - Görüntü ve ses (yeniden kodlamadan) önce uygulamanın kendi alanında birleştirilir, sonra büyük parçalarla
 *   İndirilenler'e kopyalanır (bkz. [merge]); birleştirme ve kaydetme kendi yüzdesini gösterir.
 */
class YouTubeDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(YouTubeTransfer.MAX_PARALLEL_JOBS)
    private val notifications by lazy { NotificationManagerCompat.from(this) }

    /** Süren ve sırada bekleyen işler. */
    private val active = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** Android'in arka plan indirme süresi (Android 15+: günde 6 saat) doldu; işler "başarısız" kaydedilir. */
    @Volatile private var timedOut = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, getString(R.string.yt_channel_name), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                intent.getStringExtra(EXTRA_ID)?.let { id -> active[id]?.cancel() }
                stopIfIdle()
                return START_NOT_STICKY
            }
            ACTION_RETRY -> {
                val job = intent.getStringExtra(EXTRA_ID)?.let { YouTubeDownloads.savedJob(this, it) }
                if (job == null || active.containsKey(job.id)) {
                    // startForegroundService ile başlatıldık: kısa da olsa ön plana geçilmeli.
                    if (enterForeground()) stopIfIdle() else stopSelf()
                    return START_NOT_STICKY
                }
                // Eski adresler büyük olasılıkla geçersiz; iş başlarken yenilenir. Liste öğeleri baştan çözülür
                // (YouTube dışındaki servislerde kalite numarası yoktur).
                val again = if (job.quality != null) job.copy(videoUrl = null, audioUrl = null) else job
                launchJob(again.copy(notificationId = NEXT_ID.incrementAndGet()), refreshFirst = job.quality == null)
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_ENQUEUE) {
            val jobs = YouTubeDownloads.drain()
            if (jobs.isEmpty()) {
                if (enterForeground()) stopIfIdle() else stopSelf()
                return START_NOT_STICKY
            }
            jobs.groupBy { it.batch }.forEach { (batch, list) -> if (batch != null) batches.getOrPut(batch) { BatchCount() }.total.addAndGet(list.size) }
            jobs.forEach { job ->
                val numbered = job.copy(notificationId = NEXT_ID.incrementAndGet())
                YouTubeDownloads.saveJob(this, numbered)
                launchJob(numbered, refreshFirst = false)
            }
            Diagnostics.log("oynatma listesi sıraya alındı: ${jobs.size} öğe", "video")
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE)
        if (title == null) {
            if (enterForeground()) stopIfIdle() else stopSelf()
            return START_NOT_STICKY
        }
        val job = YouTubeJob(
            id = YouTubeDownloads.PREFIX + UUID.randomUUID(),
            private = intent.getBooleanExtra(EXTRA_PRIVATE, false),
            pageUrl = intent.getStringExtra(EXTRA_PAGE_URL) ?: "https://www.youtube.com/",
            title = title,
            videoUrl = intent.getStringExtra(EXTRA_VIDEO_URL),
            audioUrl = intent.getStringExtra(EXTRA_AUDIO_URL),
            extension = intent.getStringExtra(EXTRA_EXTENSION) ?: "mp4",
            mime = intent.getStringExtra(EXTRA_MIME) ?: "video/mp4",
            notificationId = NEXT_ID.incrementAndGet(),
        )
        YouTubeDownloads.saveJob(this, job)
        launchJob(job, refreshFirst = false)
        return START_NOT_STICKY
    }

    private fun launchJob(job: YouTubeJob, refreshFirst: Boolean) {
        if (!enterForeground()) {
            // Android arka planda başlatmaya izin vermedi (ör. günlük süre doldu): kullanıcı daha sonra yeniden deneyebilir.
            scope.launch {
                record(job, DownloadState.Status.FAILED)
                done(job, success = false, message = getString(R.string.yt_not_allowed))
                withContext(Dispatchers.Main) { stopIfIdle() }
            }
            return
        }
        YouTubeDownloads.setLive(job.id, YouTubeLive(YouTubePhase.QUEUED))
        // İndirilenler ekranında hemen görünür; ilerleme orada da izlenir.
        scope.launch { record(job, DownloadState.Status.DOWNLOADING) }
        progress(job, YouTubeLive(YouTubePhase.QUEUED))
        // Önce kaydedilir, sonra başlatılır: çok çabuk biten bir iş kendini listeden silmeden önce listeye girmiş olsun.
        val worker = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                slots.withPermit { runJob(job, refreshFirst) }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (timedOut) {
                        record(job, DownloadState.Status.FAILED)
                        done(job, success = false, message = getString(R.string.yt_time_limit))
                    } else {
                        withContext(Dispatchers.Main) { components.store.dispatch(DownloadAction.RemoveDownloadAction(job.id)) }
                        YouTubeDownloads.forgetJob(this@YouTubeDownloadService, job.id)
                        forget(job)
                        runCatching { notifications.cancel(job.notificationId) }
                    }
                }
            } finally {
                active.remove(job.id)
                YouTubeDownloads.setLive(job.id, null)
                withContext(NonCancellable + Dispatchers.Main) {
                    summary()
                    stopIfIdle()
                }
            }
        }
        active[job.id] = worker
        worker.start()
        summary()
    }

    private fun enterForeground(): Boolean = runCatching {
        ServiceCompat.startForeground(
            this,
            FOREGROUND_ID,
            summaryNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }.onFailure { Diagnostics.log("indirme hizmeti başlatılamadı: ${it.javaClass.simpleName}", "video") }.isSuccess

    private fun stopIfIdle() {
        if (active.isNotEmpty()) return
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15+: veri aktarımı hizmetinin günlük süresi doldu. Birkaç saniye içinde durmazsak uygulama kapatılır. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Diagnostics.log("Android indirme süresi sınırı doldu; YouTube indirmeleri durduruldu", "video")
        timedOut = true
        active.values.forEach { it.cancel() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Bir akışın (görüntü ya da ses) indirme durumu; parçalar kopmalarda ve adres yenilemede korunur. */
    private class Stream(@Volatile var url: String, val sink: DownloadSink) {
        @Volatile var connections = 1
        @Volatile var total = -1L
        @Volatile var parts: List<SegmentProgress>? = null
        val done: Long get() = parts?.sumOf { it.done.get() } ?: 0
        val complete: Boolean get() = parts?.all { it.complete } == true
    }

    private class ConnectionsChanged : Exception()

    /** Toplu indirmelerin sayacı (bitince tek bir bildirim gösterilir). */
    private class BatchCount {
        val total = java.util.concurrent.atomic.AtomicInteger()
        val done = java.util.concurrent.atomic.AtomicInteger()
        val failed = java.util.concurrent.atomic.AtomicInteger()
    }

    private val batches = ConcurrentHashMap<String, BatchCount>()

    /** Toplu indirme öğesi bitti: hepsi bitince "liste indirildi" bildirimi. */
    @SuppressLint("MissingPermission")
    private fun batchFinished(job: YouTubeJob, success: Boolean) {
        val name = job.batch ?: return
        val count = batches[name] ?: return
        if (success) count.done.incrementAndGet() else count.failed.incrementAndGet()
        if (count.done.get() + count.failed.get() < count.total.get()) return
        batches.remove(name)
        val text = if (count.failed.get() == 0) {
            getString(R.string.pl_done, count.done.get())
        } else {
            getString(R.string.pl_done_with_errors, count.done.get(), count.failed.get())
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(name)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()
        runCatching { notifications.notify(NEXT_ID.incrementAndGet(), notification) }
    }

    /** Toplu indirme öğesinin adreslerini çözer: sayfa okunur, istenen kaliteye en yakın biçim seçilir. */
    private suspend fun resolve(job: YouTubeJob): YouTubeJob = withContext(Dispatchers.IO) {
        YouTubeDownloader.init { components.vpn.javaProxy(private = job.private) }
        val video = YouTubeDownloader.extract(job.pageUrl)
        val quality = runCatching { BatchQuality.valueOf(job.quality!!) }.getOrDefault(BatchQuality.BEST)
        val option = quality.pick(video.options) ?: error("Bu öğe için indirilebilir bir biçim bulunamadı")
        job.copy(
            title = video.title.ifBlank { job.title },
            videoUrl = option.videoUrl,
            audioUrl = option.audioUrl,
            extension = option.extension,
            mime = option.mimeType,
        )
    }

    private suspend fun runJob(job: YouTubeJob, refreshFirst: Boolean) {
        if (job.unresolved) {
            progress(job, YouTubeLive(YouTubePhase.REFRESHING))
            val resolved = try {
                resolve(job)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Öğe açılamadı (ör. gizli/silinmiş video, bölge kısıtı): liste diğer öğelerle sürer.
                val detail = HumanErrors.detail(e)
                Diagnostics.log("liste öğesi çözülemedi: $detail", "video")
                record(job, DownloadState.Status.FAILED)
                done(job, success = false, message = detail)
                return
            }
            YouTubeDownloads.saveJob(this, resolved)
            return runJob(resolved, refreshFirst = false)
        }
        val work = File(cacheDir, "yt-${job.notificationId}").apply { mkdirs() }
        val encrypt = job.private && components.settings.encryptPrivateDownloads.value
        val target = if (encrypt) {
            PublicFile.createLocal(this, components.vault.incomingFile(), job.fileName)
        } else {
            // Kategoriler açıksa İndirilenler/G-Tarayıcı/Videolar (ya da Müzik), oynatma listesi onun altında.
            PublicFile.create(this, job.fileName, job.mime, job.folder, base = components.downloadPrefs.folderFor(job.fileName, job.mime))
        }
        val temporary = mutableListOf<RandomAccessFile>()
        var committed = false
        try {
            var urls = job.videoUrl to job.audioUrl
            if (refreshFirst) {
                progress(job, YouTubeLive(YouTubePhase.REFRESHING))
                urls = refreshUrls(job)
            }
            val merge = urls.first != null && urls.second != null
            val videoFile = File(work, "video.mp4")
            val audioFile = File(work, "audio.m4a")
            val streams = if (merge) {
                val video = RandomAccessFile(videoFile, "rw").also { temporary += it }
                val audio = RandomAccessFile(audioFile, "rw").also { temporary += it }
                listOf(
                    Stream(urls.first!!, sinkOf(video)),
                    Stream(urls.second!!, sinkOf(audio)),
                )
            } else {
                // Tek dosya (yalnız ses ya da sesli video) doğrudan İndirilenler'e yazılır.
                listOf(Stream(urls.first ?: urls.second ?: error("Adres yok"), target.sink))
            }

            download(job, streams, merge)
            val total = streams.sumOf { it.total.coerceAtLeast(0) }

            if (merge) {
                temporary.forEach { runCatching { it.close() } }
                temporary.clear()
                merge(job, target, work, videoFile, audioFile, total)
            } else {
                progress(job, YouTubeLive(YouTubePhase.SAVING, 0.99f, total, total))
            }
            var (directory, savedName) = target.commit()
            committed = true
            val size = target.localFile?.length()?.takeIf { it > 0 } ?: total
            if (encrypt) {
                val item = components.vault.import(target.localFile!!, job.fileName, job.mime)
                directory = com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX + item.id
                savedName = item.name
            }
            record(job, DownloadState.Status.COMPLETED, savedName, size, directory)
            YouTubeDownloads.forgetJob(this, job.id)
            done(job, success = true, fileName = savedName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = HumanErrors.detail(e)
            Diagnostics.log("indirme başarısız: $detail", "video")
            record(job, DownloadState.Status.FAILED)
            done(job, success = false, message = detail)
        } finally {
            temporary.forEach { runCatching { it.close() } }
            if (!committed) target.discard()
            work.deleteRecursively()
        }
    }

    /**
     * Görüntü ve sesi (yeniden kodlamadan) tek dosyada birleştirir.
     *
     * İndirilenler, Android 10'dan beri sistemin dosya hizmeti (FUSE) üzerinden yazılır; birleştirici ise her görüntü
     * karesini ve ses parçasını ayrı ayrı yazar. Yarım GB'lık bir bölümde bu yüz binlerce küçük yazma demek ve dakikalar
     * sürer. Bu yüzden önce uygulamanın kendi alanında (doğrudan diske) birleştirilir, sonra dosya büyük parçalarla
     * İndirilenler'e kopyalanır. Kendi alanında yer yetmezse eskisi gibi doğrudan İndirilenler'e yazılır.
     */
    private fun merge(job: YouTubeJob, target: PublicFile, work: File, videoFile: File, audioFile: File, total: Long) {
        val isActive = { active[job.id]?.isActive != false }
        fun step(phase: YouTubePhase, fraction: Float) {
            val overall = if (phase == YouTubePhase.MERGING) YouTubeTransfer.overall(total, total, true, fraction) else 0.99f
            progress(job, YouTubeLive(phase, overall, total, total, stepFraction = fraction))
        }
        val inputs = videoFile.length() + audioFile.length()
        val local = target.isMediaStore && YouTubeTransfer.canMergeLocally(inputs, work.usableSpace)
        step(YouTubePhase.MERGING, 0f)
        val started = System.currentTimeMillis()
        if (!local) {
            // Kasaya gidecek dosya ve Android 9'daki dosya zaten doğrudan diskte; ya da kendi alanında yer yok.
            if (target.isMediaStore) Diagnostics.log("birleştirme için yer az; doğrudan İndirilenler'e yazılıyor", "video")
            com.gtarayici.browser.media.TrackMuxer.mux(videoFile, audioFile, target.fileDescriptor, { step(YouTubePhase.MERGING, it) }, isActive)
            videoFile.delete()
            audioFile.delete()
            Diagnostics.log("birleştirme ${System.currentTimeMillis() - started} ms (doğrudan)", "video")
            step(YouTubePhase.SAVING, 1f)
            return
        }
        val merged = File(work, "merged.mp4")
        com.gtarayici.browser.media.TrackMuxer.mux(videoFile, audioFile, merged, { step(YouTubePhase.MERGING, it) }, isActive)
        val muxedAt = System.currentTimeMillis()
        // Ara dosyalar hemen silinir: kopyalama sırasında telefonda yalnızca iki kopya (birleşen ve hedef) bulunsun.
        videoFile.delete()
        audioFile.delete()
        step(YouTubePhase.SAVING, 0f)
        target.copyFrom(merged, { step(YouTubePhase.SAVING, it) }, isActive)
        merged.delete()
        Diagnostics.log("birleştirme ${muxedAt - started} ms, İndirilenler'e kopyalama ${System.currentTimeMillis() - muxedAt} ms", "video")
    }

    private fun sinkOf(file: RandomAccessFile): DownloadSink {
        val channel = file.channel
        return object : DownloadSink {
            override fun write(position: Long, buffer: ByteArray, length: Int) {
                val data = ByteBuffer.wrap(buffer, 0, length)
                var at = position
                while (data.hasRemaining()) at += channel.write(data, at)
            }
        }
    }

    /**
     * Akışları eşzamanlı indirir. Bağlantı koparsa kaldığı yerden sürer, internet yoksa gelmesi beklenir, adresin süresi
     * dolduysa (403) aynı kalitenin yeni adresi alınır. Parçaların ilerlemesi bu denemeler boyunca korunur.
     */
    private suspend fun download(job: YouTubeJob, streams: List<Stream>, merge: Boolean) = coroutineScope {
        val chosen = components.downloadPrefs.connections
        val client = ProxiedClient { components.vpn.javaProxy(private = job.private) }
        val downloader = SegmentedDownloader(client, retries = 6)
        val context = RequestContext(userAgent = YouTubeDownloader.USER_AGENT, private = job.private)
        val meter = YouTubeTransfer.SpeedMeter()
        var phase = YouTubePhase.DOWNLOADING
        val ticker = launch {
            while (isActive) {
                val done = streams.sumOf { it.done }
                val total = streams.sumOf { it.total.coerceAtLeast(0) }
                val downloading = phase == YouTubePhase.DOWNLOADING
                val speed = if (downloading) meter.update(done, System.currentTimeMillis()) else 0
                progress(
                    job,
                    YouTubeLive(
                        phase = phase,
                        fraction = YouTubeTransfer.overall(done, total, merge),
                        doneBytes = done,
                        totalBytes = total,
                        speed = speed,
                        remainingMs = YouTubeTransfer.remainingMs(done, total, speed),
                        connections = if (downloading) streams.filterNot { it.complete }.sumOf { it.connections }.coerceAtMost(chosen.value) else 0,
                    ),
                )
                delay(1_000)
            }
        }
        var refreshes = 0
        // Adres yenilendiği halde yine 403 gelirse istemci kimliği yerine tarayıcı kimliğiyle denenir.
        var browserIdentity = false
        var waits = 0
        suspend fun pause(e: Exception) {
            // İnternet yoksa gelmesi beklenir; varsa kısa bir aradan sonra yeniden denenir (toplam ~20 tur).
            if (waits++ >= 20) throw e
            phase = YouTubePhase.WAITING_NETWORK
            meter.reset()
            Diagnostics.log("indirme bekliyor: ${HumanErrors.detail(e)}", "video")
            waitForNetwork(maxMs = 30 * 60_000L)
            delay(if (e is SegmentedDownloader.HttpStatusException) 20_000 else 3_000)
            phase = YouTubePhase.DOWNLOADING
        }
        try {
            while (true) {
                ensureActive()
                try {
                    // Ayrı kapsam: bir akışın hatası yalnızca bu turu bitirir; dış kapsam (yenileme, bekleme) sürer.
                    coroutineScope {
                        val count = chosen.value
                        YouTubeTransfer.share(count, streams.size).forEachIndexed { i, n -> streams[i].connections = n }
                        // Bağlantı sayısı indirme sürerken değiştirildi: inen parçalar durur, yeni sayıyla sürülür.
                        val watcher = launch { chosen.first { it != count }; throw ConnectionsChanged() }
                        val left = streams.filterNot { it.complete }
                        if (YouTubeTransfer.oneByOne(count)) {
                            left.forEach { downloadStream(downloader, context, it, browserIdentity) }
                        } else {
                            left.map { stream -> async { downloadStream(downloader, context, stream, browserIdentity) } }.awaitAll()
                        }
                        watcher.cancel()
                    }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ConnectionsChanged) {
                    continue
                } catch (e: SegmentedDownloader.HttpStatusException) {
                    when {
                        // 403/410: akış adresinin süresi doldu; aynı kalitenin yeni adresiyle kaldığı yerden sürer.
                        e.status == 403 || e.status == 410 -> {
                            if (refreshes++ >= 3) throw e
                            if (refreshes >= 2) browserIdentity = true
                            phase = YouTubePhase.REFRESHING
                            Diagnostics.log("akış adresi yenileniyor (HTTP ${e.status})", "video")
                            val fresh = refreshUrls(job)
                            if (merge) {
                                streams[0].url = fresh.first ?: throw e
                                streams[1].url = fresh.second ?: throw e
                            } else {
                                streams[0].url = fresh.first ?: fresh.second ?: throw e
                            }
                            phase = YouTubePhase.DOWNLOADING
                        }
                        e.status == 429 || e.status >= 500 -> pause(e)
                        else -> throw e
                    }
                } catch (e: IOException) {
                    pause(e)
                }
            }
        } finally {
            ticker.cancel()
        }
    }

    private suspend fun downloadStream(downloader: SegmentedDownloader, context: RequestContext, stream: Stream, browserIdentity: Boolean) {
        fun identity(url: String) = if (browserIdentity) YouTubeDownloader.USER_AGENT else YouTubeDownloader.userAgentFor(url)
        if (stream.parts == null) {
            // YouTube adresleri boyutu (clen) taşır; yoksa sunucuya sorulur.
            val known = YouTubeTransfer.lengthOf(stream.url)
            val probe = if (known == null) downloader.probe(stream.url, context.copy(userAgent = identity(stream.url))) else null
            val total = known ?: probe!!.total
            stream.total = total
            stream.parts = if (total > 0 && (probe == null || probe.rangesSupported)) {
                SegmentPlanner.bySize(total, YouTubeTransfer.PIECE_BYTES).map(::SegmentProgress)
            } else {
                // Boyutu bilinmiyorsa uç -1: sunucu ne gönderirse tek bağlantıyla alınır.
                listOf(SegmentProgress(Segment(0, 0, if (total > 0) total - 1 else -1)))
            }
        }
        // Adres yenilenince istemci değişebilir; kimlik her seferinde adrese göre seçilir.
        val ctx = context.copy(userAgent = identity(stream.url))
        downloader.download(stream.url, ctx, stream.parts!!, stream.sink, parallel = stream.connections, onBytes = {})
    }

    /** Aynı kalitenin güncel akış adresleri (yalnız ses indirmesinde görüntü adresi yoktur, ve tersi). */
    private suspend fun refreshUrls(job: YouTubeJob): Pair<String?, String?> = withContext(Dispatchers.IO) {
        YouTubeDownloader.init { components.vpn.javaProxy(private = job.private) }
        YouTubeDownloader.freshUrls(job.pageUrl, YouTubeTransfer.itagOf(job.videoUrl), YouTubeTransfer.itagOf(job.audioUrl))
    }

    private suspend fun waitForNetwork(maxMs: Long) {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) return
            delay(3_000)
        }
    }

    /**
     * İndirme kaydı (İndirilenler ekranı). Mozilla'nın indirme ara katmanı "yeni indirme" görünce kendi hizmetiyle
     * dosyayı yeniden indirmesin diye kayıt önce "başarısız" eklenir, hemen ardından gerçek durumuyla güncellenir.
     */
    private suspend fun record(
        job: YouTubeJob,
        status: DownloadState.Status,
        fileName: String = job.fileName,
        size: Long? = null,
        directory: String? = null,
    ) = withContext(Dispatchers.Main + NonCancellable) {
        val store = components.store
        val existing = store.state.downloads[job.id]
        val state = (existing ?: DownloadState(
            id = job.id,
            url = job.pageUrl,
            private = job.private,
            skipConfirmation = true,
        )).copy(
            fileName = fileName,
            contentType = job.mime,
            contentLength = size,
            currentBytesCopied = size ?: 0,
            status = status,
            directoryPath = directory ?: existing?.directoryPath ?: "",
        )
        if (existing == null) {
            store.dispatch(DownloadAction.AddDownloadAction(state.copy(status = DownloadState.Status.FAILED)))
            if (status != DownloadState.Status.FAILED) store.dispatch(DownloadAction.UpdateDownloadAction(state))
        } else {
            store.dispatch(DownloadAction.UpdateDownloadAction(state))
        }
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_DOWNLOADS),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(job: YouTubeJob): PendingIntent = PendingIntent.getService(
        this,
        job.notificationId,
        Intent(this, YouTubeDownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, job.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Hizmetin kalıcı bildirimi: kaç indirmenin sürdüğü ve beklediği (her indirmenin kendi bildirimi ayrıca vardır). */
    private fun summaryNotification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(getString(R.string.yt_channel_name))
        .setContentText(summaryText())
        .setGroup(GROUP)
        .setGroupSummary(true)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(contentIntent())
        .build()

    private fun summaryText(): String {
        val live = YouTubeDownloads.live.value
        val queued = active.keys.count { live[it]?.phase == YouTubePhase.QUEUED }
        val running = (active.size - queued).coerceAtLeast(0)
        return listOfNotNull(
            resources.getQuantityString(R.plurals.yt_summary_running, running, running).takeIf { running > 0 },
            resources.getQuantityString(R.plurals.yt_summary_queued, queued, queued).takeIf { queued > 0 },
        ).joinToString(" · ").ifEmpty { getString(R.string.yt_waiting) }
    }

    @SuppressLint("MissingPermission")
    private fun summary() {
        if (active.isEmpty()) return
        runCatching { notifications.notify(FOREGROUND_ID, summaryNotification()) }
    }

    private val lastPhase = ConcurrentHashMap<String, YouTubePhase>()
    private val lastNotified = ConcurrentHashMap<String, Long>()

    private fun forget(job: YouTubeJob) {
        lastPhase.remove(job.id)
        lastNotified.remove(job.id)
    }

    /** İlerlemeyi İndirilenler ekranına ve indirmenin kendi bildirimine yansıtır (bildirim en sık 1,5 sn'de bir). */
    @SuppressLint("MissingPermission")
    private fun progress(job: YouTubeJob, live: YouTubeLive) {
        if (active[job.id]?.isCancelled == true) return
        YouTubeDownloads.setLive(job.id, live)
        val now = System.currentTimeMillis()
        val phaseChanged = lastPhase.put(job.id, live.phase) != live.phase
        if (phaseChanged) summary()
        if (!phaseChanged && now - (lastNotified[job.id] ?: 0) < 1_500) return
        // Sırada bekleyenler ayrı bildirim almaz (oynatma listesinde yüzlerce bildirim olurdu); özet bildirim sayıyı verir.
        if (live.phase == YouTubePhase.QUEUED) return
        lastNotified[job.id] = now
        val percent = (live.shownFraction * 100).toInt()
        val text = listOfNotNull(
            getString(phaseText(live.phase)),
            "%$percent".takeIf { live.phase != YouTubePhase.QUEUED },
            live.speed.takeIf { it > 0 }?.let { getString(R.string.dm_speed, android.text.format.Formatter.formatShortFileSize(this, it)) },
            live.remainingMs?.let { ProgressEstimator.remainingText(it).resolve(this) },
        ).joinToString(" · ")
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(job.title)
            .setContentText(text)
            .setProgress(100, percent, live.phase == YouTubePhase.QUEUED || live.phase == YouTubePhase.REFRESHING)
            .setGroup(GROUP)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .addAction(0, getString(R.string.dm_cancel), cancelIntent(job))
            .build()
        runCatching { notifications.notify(job.notificationId, notification) }
    }

    @SuppressLint("MissingPermission")
    private fun done(job: YouTubeJob, success: Boolean, message: String? = null, fileName: String = job.fileName) {
        forget(job)
        batchFinished(job, success)
        // Oynatma listesinde başarılı her öğe için ayrı bildirim gösterilmez; liste bitince tek bildirim gelir.
        if (success && job.batch != null) {
            runCatching { notifications.cancel(job.notificationId) }
            return
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(job.title)
            .setContentText(
                if (success) getString(R.string.yt_done, fileName) else HumanErrors.message(ErrorArea.VideoDownload, message).resolve(this),
            )
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()
        runCatching { notifications.notify(job.notificationId, notification) }
    }

    companion object {
        const val ACTION_CANCEL = "com.gtarayici.browser.YT_CANCEL"
        const val ACTION_RETRY = "com.gtarayici.browser.YT_RETRY"
        const val ACTION_ENQUEUE = "com.gtarayici.browser.YT_ENQUEUE"
        const val EXTRA_ID = "id"
        const val EXTRA_PRIVATE = "private"
        const val EXTRA_PAGE_URL = "page_url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_VIDEO_URL = "video_url"
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_EXTENSION = "extension"
        const val EXTRA_MIME = "mime"
        private const val CHANNEL = "youtube_downloads"
        private const val GROUP = "youtube_downloads"
        private const val FOREGROUND_ID = 7300
        private val NEXT_ID = AtomicInteger(7300)

        @androidx.annotation.StringRes
        fun phaseText(phase: YouTubePhase): Int = when (phase) {
            YouTubePhase.QUEUED -> R.string.yt_waiting
            YouTubePhase.DOWNLOADING -> R.string.yt_downloading
            YouTubePhase.WAITING_NETWORK -> R.string.yt_waiting_network
            YouTubePhase.REFRESHING -> R.string.yt_refreshing
            YouTubePhase.MERGING -> R.string.yt_merging
            YouTubePhase.SAVING -> R.string.yt_saving
        }

        fun safeFileName(title: String): String =
            title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(120).ifBlank { "video" }
    }
}

/** Bir YouTube indirmesinin yeniden başlatılabilmesi için gereken her şey (yeniden denemede adresler yenilenir). */
data class YouTubeJob(
    val id: String,
    val private: Boolean,
    val pageUrl: String,
    val title: String,
    val videoUrl: String?,
    val audioUrl: String?,
    val extension: String,
    val mime: String,
    val notificationId: Int,
    /** Toplu indirmede istenen kalite ([BatchQuality] adı); adresler henüz çözülmediyse sırası gelince çözülür. */
    val quality: String? = null,
    /** İndirilenler içindeki alt klasör (oynatma listesinin adı). */
    val folder: String? = null,
    /** Bu işin ait olduğu toplu indirme (oynatma listesinin adı). */
    val batch: String? = null,
) {
    val fileName: String get() = YouTubeDownloadService.safeFileName(title) + "." + extension

    /** Adresleri henüz çözülmemiş (sırası gelince çözülecek) toplu indirme öğesi. */
    val unresolved: Boolean get() = quality != null && videoUrl == null && audioUrl == null

    fun toJson(): String = JSONObject()
        .put("id", id).put("private", private).put("page", pageUrl).put("title", title)
        .put("video", videoUrl ?: "").put("audio", audioUrl ?: "").put("ext", extension).put("mime", mime)
        .put("quality", quality ?: "").put("folder", folder ?: "").put("batch", batch ?: "")
        .toString()

    companion object {
        fun fromJson(text: String): YouTubeJob? = runCatching {
            val o = JSONObject(text)
            YouTubeJob(
                id = o.getString("id"),
                private = o.optBoolean("private"),
                pageUrl = o.getString("page"),
                title = o.getString("title"),
                videoUrl = o.optString("video").ifEmpty { null },
                audioUrl = o.optString("audio").ifEmpty { null },
                extension = o.optString("ext", "mp4"),
                mime = o.optString("mime", "video/mp4"),
                notificationId = 0,
                quality = o.optString("quality").ifEmpty { null },
                folder = o.optString("folder").ifEmpty { null },
                batch = o.optString("batch").ifEmpty { null },
            )
        }.getOrNull()
    }
}

/** YouTube indirmelerinin anlık durumu (İndirilenler ekranı bunu gösterir), iptali ve yeniden denenmesi. */
object YouTubeDownloads {
    const val PREFIX = "yt-"
    private const val PREFS = "youtube_jobs"
    private const val MAX_SAVED = 600

    /** Hizmete devredilmeyi bekleyen toplu indirme işleri (oynatma listeleri). */
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<YouTubeJob>()

    internal fun enqueue(jobs: List<YouTubeJob>) {
        queue.addAll(jobs)
    }

    internal fun drain(): List<YouTubeJob> = generateSequence { queue.poll() }.toList()

    private val _live = MutableStateFlow<Map<String, YouTubeLive>>(emptyMap())

    /** İndirme kimliği → anlık durum. */
    val live: StateFlow<Map<String, YouTubeLive>> = _live.asStateFlow()

    internal fun setLive(id: String, state: YouTubeLive?) {
        _live.update { if (state == null) it - id else it + (id to state) }
    }

    fun owns(id: String): Boolean = id.startsWith(PREFIX)

    /** Yeniden denenebilir mi (iş bilgisi kayıtlı mı). */
    fun canRetry(context: Context, id: String): Boolean = savedJob(context, id) != null

    fun cancel(context: Context, id: String) {
        runCatching {
            context.startService(
                Intent(context, YouTubeDownloadService::class.java).setAction(YouTubeDownloadService.ACTION_CANCEL)
                    .putExtra(YouTubeDownloadService.EXTRA_ID, id),
            )
        }
    }

    /** Başarısız indirmeyi aynı kalitede, güncel adreslerle yeniden başlatır. */
    fun retry(context: Context, id: String) {
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                Intent(context, YouTubeDownloadService::class.java).setAction(YouTubeDownloadService.ACTION_RETRY)
                    .putExtra(YouTubeDownloadService.EXTRA_ID, id),
            )
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Gizli sekmeden başlatılan işler diske yazılmaz; yalnızca uygulama açıkken (yeniden deneme için) bellekte durur. */
    private val privateJobs = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal fun saveJob(context: Context, job: YouTubeJob) {
        if (job.private) {
            privateJobs[job.id] = job.toJson()
            return
        }
        val prefs = prefs(context)
        val saved = JSONObject(job.toJson()).put("saved", System.currentTimeMillis()).toString()
        val others = prefs.all.filterKeys { it != job.id }
        // Eski sürümlerin diske yazdığı gizli işler silinir; liste sınırsız büyümesin diye en eskiler atılır.
        val leftovers = others.filterValues { (it as? String)?.let(::isPrivateJson) == true }.keys
        val oldest = (others.keys - leftovers)
            .sortedBy { key -> (others[key] as? String)?.let { runCatching { JSONObject(it).optLong("saved") }.getOrNull() } ?: 0L }
        val overflow = oldest.take((oldest.size + 1 - MAX_SAVED).coerceAtLeast(0))
        prefs.edit {
            putString(job.id, saved)
            (leftovers + overflow).forEach { remove(it) }
        }
    }

    private fun isPrivateJson(text: String): Boolean = runCatching { JSONObject(text).optBoolean("private") }.getOrDefault(false)

    internal fun savedJob(context: Context, id: String): YouTubeJob? =
        (privateJobs[id] ?: prefs(context).getString(id, null))?.let(YouTubeJob::fromJson)

    internal fun forgetJob(context: Context, id: String) {
        privateJobs.remove(id)
        prefs(context).edit { remove(id) }
    }
}
