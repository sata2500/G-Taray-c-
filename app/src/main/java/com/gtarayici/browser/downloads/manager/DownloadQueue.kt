package com.gtarayici.browser.downloads.manager

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gtarayici.browser.diagnostics.Diagnostics
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Response

/** Kuyruğa eklenecek indirme. */
data class NewDownload(
    val url: String,
    val suggestedName: String? = null,
    val mime: String? = null,
    val kind: MediaKind = DownloadNames.kind(url, mime),
    val context: RequestContext = RequestContext(),
    /** Mozilla indiricisinin hazır verdiği yanıt (ör. blob:, data: veya POST ile gelen dosya); tek akışla yazılır. */
    val response: Response? = null,
    /** Mozilla indirme kaydının kimliği (varsa aynı kayıt güncellenir). */
    val id: String = UUID.randomUUID().toString(),
    /** Yayında (HLS) seçilen kalitenin adresi; yoksa en yüksek kalite. */
    val variant: String? = null,
)

/** [WAITING]: bağlantı kesildi veya yalnızca Wi-Fi seçiliyken mobil veride; bağlantı gelince kendiliğinden sürer. */
enum class TaskStatus { QUEUED, RUNNING, PAUSED, WAITING, COMPLETED, FAILED }

/** Arayüzün gördüğü indirme durumu. */
data class DownloadTask(
    val id: String,
    val name: String,
    val url: String,
    val kind: MediaKind,
    val status: TaskStatus,
    val total: Long = -1,
    val done: Long = 0,
    /** Bayt/saniye */
    val speed: Long = 0,
    val connections: Int = 1,
    /** HLS gibi boyutu bilinmeyen indirmelerde parça bazlı ilerleme (0..1). */
    val fraction: Float? = null,
    val error: String? = null,
    val private: Boolean = false,
    /** Bekliyorsa neyi beklediği. */
    val waitingFor: WaitReason? = null,
    /** İndirilenler içindeki kategori (dosya adına göre). */
    val category: DownloadCategory = DownloadCategory.OTHER,
    /** Bağlı görünüyor ama bir süredir hiç veri gelmiyor. */
    val stalled: Boolean = false,
) {
    val progress: Float? get() = fraction ?: if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    val remainingMs: Long? get() = if (speed > 0 && total > 0) (total - done) * 1000 / speed else null
}

/**
 * G-Tarayıcı'nın indirme yöneticisi: çok bağlantılı ([SegmentedDownloader]) ve HLS ([HlsDownloader]) indirmeler,
 * aynı anda en fazla [MAX_RUNNING] indirme, duraklat/sürdür/iptal, hız ve kalan süre. Her indirme Mozilla'nın
 * indirme kayıtlarına da yazılır; böylece İndirilenler ekranında görünür ve tamamlanınca duyurulur.
 */
class DownloadQueue(
    private val context: Context,
    private val client: Client,
    private val store: BrowserStore,
    private val scope: CoroutineScope,
    private val connections: () -> Int = { DEFAULT_CONNECTIONS },
    /** Gizli sekme indirmeleri isteğe bağlı olarak buraya şifreli kaydedilir. */
    private val vault: com.gtarayici.browser.vault.Vault? = null,
    private val encryptPrivate: () -> Boolean = { false },
    /** VPN yalnızca gizli sekmelerdeyse VPN'in yerel portu: gizli sekme indirmeleri bu porttan geçer. */
    private val privateProxy: () -> Int? = { null },
    /** Kategori klasörleri, yalnızca Wi-Fi, kendiliğinden sürdürme ayarları; yoksa eski davranış. */
    private val prefs: DownloadPrefs? = null,
    /** Yarım indirmelerin kaydı (uygulama kapanınca kaldığı yerden sürmek için); yoksa kaydedilmez. */
    private val journal: DownloadJournal? = null,
    /** Bağlantı durumu; yoksa her zaman bağlı sayılır. */
    private val network: StateFlow<NetworkState>? = null,
) {
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    /**
     * İsteğin geçeceği ağ yolu. Normalde tarayıcı motoru (site çerezleri, tarayıcı VPN'i). VPN yalnızca gizli
     * sekmelerdeyse motorun bağlantısı VPN'siz olduğundan gizli sekme indirmeleri doğrudan VPN'in yerel vekilinden
     * gider; normal sekme indirmeleri hız için doğrudan bağlanır.
     */
    fun clientFor(private: Boolean): Client {
        val port = privateProxy()
        return if (private && port != null) ProxiedClient(port) else client
    }

    private fun segmentedFor(ctx: RequestContext) = SegmentedDownloader(clientFor(ctx.private))
    private fun hlsFor(ctx: RequestContext) = HlsDownloader(clientFor(ctx.private))

    /**
     * Şifresiz dosya: kasaya gidecekse uygulamanın kendi alanında geçici, değilse telefonun İndirilenler klasöründe
     * (kategoriler açıksa İndirilenler/G-Tarayıcı/<kategori> altında).
     */
    private fun createFile(runtime: Runtime, name: String, mime: String?): PublicFile =
        if (runtime.encrypt && vault != null) {
            PublicFile.createLocal(context, vault.incomingFile(), name)
        } else {
            PublicFile.create(context, name, mime, base = prefs?.folderFor(name, mime, runtime.request.kind))
        }

    /** Çalışma zamanı bilgisi: kayıt, dosya, parçalar (duraklatınca korunur). */
    private class Runtime(val request: NewDownload, val encrypt: Boolean = false) {
        var job: Job? = null
        var file: PublicFile? = null
        /** Dinamik bölmeyle indirme sırasında yeni parça eklenebilir; bu yüzden eşzamanlı güvenli liste. */
        var parts: MutableList<SegmentProgress>? = null
        var probe: Probe? = null
        var name: String? = null
        var mime: String? = request.mime
        val bytes = AtomicLong(0)
        /** Önceki oturumdan kalan kayıt: dosya ve parçalar ilk başlatmada bundan yeniden açılır. */
        var restored: JournalEntry? = null
        /** Kullanıcı duraklattı (uygulama yeniden açılınca kendiliğinden başlamasın). */
        var userPaused = false
        /** Bağlantı hatasından sonra kendiliğinden yeniden deneme sayısı. */
        var autoRetries = 0
        /** Son hata geçiciydi (bağlantı/sunucu): "Yeniden dene" baştan değil kaldığı yerden sürer. */
        var resumableFailure = false
        /** Motorun verdiği hazır bağlantı okundu; ikinci kez okunamaz, sonraki deneme adresten yapılır. */
        var responseUsed = false
        val createdAt = System.currentTimeMillis()
    }

    private val runtimes = ConcurrentHashMap<String, Runtime>()

    /** Kaydı silinmiş (biten, iptal edilen, kalıcı hatayla biten) indirmeler. */
    private val forgotten: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        // Bağlantı gidince/gelince ya da "yalnızca Wi-Fi" değişince bekleyenler sürer, sürenler bekler.
        if (network != null || prefs != null) {
            scope.launch {
                kotlinx.coroutines.flow.combine(
                    network ?: MutableStateFlow(NetworkState.ONLINE),
                    prefs?.wifiOnly ?: MutableStateFlow(false),
                ) { state, wifiOnly -> state.blocker(wifiOnly) }
                    .distinctUntilChanged()
                    .collect { onConditionsChanged() }
            }
        }
    }

    fun enqueue(request: NewDownload): String {
        // Aynı indirme ikinci kez bildirilirse (ör. etkinlik yeniden oluşturulunca) süren iş bozulmasın.
        if (runtimes[request.id]?.job?.isActive == true) return request.id
        val name = DownloadNames.finalName(
            DownloadNames.preferReadable(request.suggestedName, null, request.url),
            request.url,
            request.mime,
            request.kind,
        )
        val encrypt = request.context.private && vault != null && encryptPrivate()
        runtimes[request.id] = Runtime(request, encrypt).also { it.name = name }
        _tasks.update { list ->
            list.filterNot { it.id == request.id } +
                DownloadTask(
                    request.id, name, request.url, request.kind, TaskStatus.QUEUED,
                    private = request.context.private,
                    category = DownloadCategories.of(name, request.mime).orKind(request.kind),
                )
        }
        report(request.id)
        schedule()
        return request.id
    }

    fun pause(id: String) {
        val runtime = runtimes[id] ?: return
        // İş burada boşa çıkarılmaz: sürdürülünce yeni iş, eskisinin tamamen bitmesini bekler (start).
        runtime.job?.cancel()
        runtime.userPaused = true
        edit(id) { it.copy(status = TaskStatus.PAUSED, speed = 0, waitingFor = null) }
        report(id)
        persistLater(id)
        schedule()
    }

    fun resume(id: String) {
        val runtime = runtimes[id] ?: return
        runtime.userPaused = false
        runtime.autoRetries = 0
        edit(id) { it.copy(status = TaskStatus.QUEUED, error = null, waitingFor = null) }
        report(id)
        persistLater(id)
        schedule()
    }

    /** Sürenleri ve sıradakileri duraklatır (İndirilenler ve bildirimdeki "Tümünü duraklat"). */
    fun pauseAll() {
        _tasks.value.filter { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED || it.status == TaskStatus.WAITING }
            .forEach { pause(it.id) }
    }

    /** Duraklatılanları sürdürür; başarısız olanlara dokunmaz. */
    fun resumeAll() {
        _tasks.value.filter { it.status == TaskStatus.PAUSED }.forEach { resume(it.id) }
    }

    /** Hatalı indirmeyi baştan dener. */
    fun retry(id: String) {
        val runtime = runtimes[id] ?: return
        if (runtime.resumableFailure && canResume(runtime)) {
            runtime.resumableFailure = false
            resume(id)
            return
        }
        if (runtime.file == null) runtime.restored?.let { discardRestored(it) }
        runtime.file?.discard()
        runtime.file = null
        runtime.parts = null
        runtime.probe = null
        runtime.bytes.set(0)
        runtime.restored = null
        runtime.userPaused = false
        runtime.autoRetries = 0
        forget(id)
        forgotten.remove(id)
        edit(id) { it.copy(status = TaskStatus.QUEUED, done = 0, error = null, fraction = null, waitingFor = null) }
        schedule()
    }

    fun cancel(id: String) {
        val runtime = runtimes.remove(id) ?: return
        runtime.job?.cancel()
        if (runtime.file == null) runtime.restored?.let { discardRestored(it) }
        runtime.file?.discard()
        forget(id)
        _tasks.update { list -> list.filterNot { it.id == id } }
        store.dispatch(DownloadAction.RemoveDownloadAction(id))
        schedule()
    }

    /** Bu indirme bu yöneticiye mi ait (duraklat/sürdür düğmeleri için)? */
    fun owns(id: String): Boolean = runtimes.containsKey(id)

    fun task(id: String): DownloadTask? = _tasks.value.firstOrNull { it.id == id }

    /** İndirmeyi şu anki bağlantı engelliyor mu (bağlantı yok, ya da yalnızca Wi-Fi seçili ve mobil veride)? */
    private fun blocker(): WaitReason? =
        (network?.value ?: NetworkState.ONLINE).blocker(prefs?.wifiOnly?.value ?: false)

    /**
     * Bağlantı veya "yalnızca Wi-Fi" ayarı değişince çağrılır: engel kalktıysa bekleyenler sıraya girer, engel
     * geldiyse sürenler beklemeye alınır (parçaları korunur, engel kalkınca kaldığı yerden sürer).
     */
    fun onConditionsChanged() {
        val reason = blocker()
        if (reason == null) {
            _tasks.value.filter { it.status == TaskStatus.WAITING }.forEach { task ->
                edit(task.id) { it.copy(status = TaskStatus.QUEUED, waitingFor = null) }
                report(task.id)
            }
        } else {
            _tasks.value.filter { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }.forEach { task ->
                runtimes[task.id]?.job?.cancel()
                edit(task.id) { it.copy(status = TaskStatus.WAITING, waitingFor = reason, speed = 0) }
                report(task.id)
                persistLater(task.id)
            }
        }
        schedule()
    }

    @Synchronized
    private fun schedule() {
        val reason = blocker()
        if (reason != null) {
            _tasks.value.filter { it.status == TaskStatus.QUEUED }.forEach { task ->
                edit(task.id) { it.copy(status = TaskStatus.WAITING, waitingFor = reason) }
                report(task.id)
            }
        }
        val running = _tasks.value.count { it.status == TaskStatus.RUNNING }
        val waiting = _tasks.value.filter { it.status == TaskStatus.QUEUED }
        waiting.take((MAX_RUNNING - running).coerceAtLeast(0)).forEach { start(it.id) }
        val active = _tasks.value.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }
        if (active) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ManagedDownloadService::class.java)) }
        }
    }

    private fun start(id: String) {
        val runtime = runtimes[id] ?: return
        // Aynı iş iki kez başlatılırsa iki iş parçacığı aynı dosyaya yazar ve dosya bozulur.
        if (runtime.job?.isActive == true) return
        // Duraklatılan önceki iş iptal edildi ama son okumasını henüz bitirmemiş olabilir; aynı parçalara iki iş
        // yazmasın diye önce o beklenir.
        val previous = runtime.job
        edit(id) { it.copy(status = TaskStatus.RUNNING, error = null, waitingFor = null) }
        runtime.job = scope.launch(Dispatchers.IO) {
            previous?.join()
            edit(id) { it.copy(stalled = false) }
            val meter = launch { measure(id, runtime) }
            try {
                run(id, runtime)
                // Ölçer o anda kaydı yazıyor olabilir; bitmesi beklenir ki tamamlanan indirmenin kaydı geri yazılmasın.
                meter.cancelAndJoin()
                val file = runtime.file!!
                var (directory, savedName) = file.commit()
                runtime.file = null
                // Gizli kasaya: şifrelenir, şifresiz geçici dosya silinir.
                if (runtime.encrypt && vault != null) {
                    val item = vault.import(file.localFile!!, runtime.name ?: savedName, runtime.mime)
                    directory = com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX + item.id
                    savedName = item.name
                }
                runtimes.remove(id)
                forget(id)
                edit(id) {
                    it.copy(
                        status = TaskStatus.COMPLETED, name = savedName, speed = 0, done = runtime.bytes.get(), fraction = null,
                        category = DownloadCategories.of(savedName, runtime.mime).orKind(runtime.request.kind),
                    )
                }
                complete(id, runtime, directory, savedName)
            } catch (e: CancellationException) {
                meter.cancel()
                throw e
            } catch (e: Exception) {
                meter.cancel()
                val reason = blocker()
                val transient = isTransient(e)
                when {
                    // Bağlantı koptu: hata sayılmaz, bağlantı gelince kaldığı yerden sürer.
                    transient && reason != null -> {
                        Diagnostics.log("bağlantı bekleniyor", "indirme")
                        edit(id) { it.copy(status = TaskStatus.WAITING, waitingFor = reason, speed = 0) }
                        report(id)
                        persist(id)
                    }
                    // Geçici ağ/sunucu sorunu: birkaç kez, giderek uzayan aralıklarla kendiliğinden yeniden denenir.
                    transient && canResume(runtime) && runtime.autoRetries < AUTO_RETRIES && (prefs?.autoResume?.value ?: true) -> {
                        runtime.autoRetries++
                        Diagnostics.log("indirme kesildi, yeniden denenecek (${runtime.autoRetries}/$AUTO_RETRIES): ${DownloadErrors.code(e)}", "indirme")
                        edit(id) { it.copy(status = TaskStatus.WAITING, waitingFor = WaitReason.RETRY, speed = 0) }
                        report(id)
                        persist(id)
                        scope.launch {
                            delay(RETRY_DELAYS_MS[(runtime.autoRetries - 1).coerceIn(0, RETRY_DELAYS_MS.lastIndex)])
                            if (task(id)?.status == TaskStatus.WAITING && blocker() == null) {
                                edit(id) { it.copy(status = TaskStatus.QUEUED, waitingFor = null) }
                                schedule()
                            }
                        }
                    }
                    else -> {
                        Diagnostics.log("indirme başarısız: ${DownloadErrors.code(e)}", "indirme")
                        edit(id) { it.copy(status = TaskStatus.FAILED, speed = 0, error = DownloadErrors.reason(context, e), waitingFor = null) }
                        report(id)
                        // Kalıcı hata (izin yok, bağlantının süresi dolmuş…): sürdürme kaydı tutulmaz.
                        runtime.resumableFailure = transient
                        if (!transient) forget(id) else persist(id)
                    }
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { schedule() }
            }
        }
    }

    private suspend fun run(id: String, runtime: Runtime) {
        val request = runtime.request
        val ctx = request.context
        val isStream = request.kind == MediaKind.STREAM || DownloadNames.extension(request.url) == "m3u8" ||
            request.mime?.contains("mpegurl", ignoreCase = true) == true
        when {
            isStream -> downloadStream(id, runtime)
            request.response != null && !runtime.responseUsed && runtime.parts == null && !worthSplitting(runtime) -> {
                runtime.responseUsed = true
                val file = runtime.file ?: createFile(runtime, runtime.name!!, runtime.mime).also { runtime.file = it }
                file.reset()
                runtime.bytes.set(0)
                Diagnostics.log("hazır bağlantıdan yazılıyor (${request.mime ?: "tür bilinmiyor"})", "indirme")
                val expectPdf = request.mime?.startsWith("application/pdf") == true
                val headers = request.response.headers
                val expected = if (headers["Content-Encoding"].isNullOrBlank()) headers["Content-Length"]?.trim()?.toLongOrNull() ?: -1 else -1
                val work = kotlin.coroutines.coroutineContext
                request.response.body.useStream { input ->
                    val buffer = ByteArray(64 * 1024)
                    var position = 0L
                    while (true) {
                        // Duraklatma ve iptal, engelleyen okumaların arasında denetlenir.
                        work.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (position == 0L && expectPdf && !looksLikePdf(buffer, read)) {
                            throw IllegalStateException("PDF yerine başka bir içerik geldi")
                        }
                        file.sink.write(position, buffer, read)
                        position += read
                        runtime.bytes.addAndGet(read.toLong())
                    }
                    // Bağlantı erken kapandıysa yarım dosya "tamamlandı" sayılmaz.
                    if (position < expected) throw java.io.IOException("Bağlantı erken kapandı")
                }
            }
            else -> {
                // Önceki oturumdan kalan indirmede de asıl adres yoklanır: yönlendirme süresi dolmuş imzalı adresi yeniler.
                val probe = runtime.probe ?: segmentedFor(ctx).probe(request.url, ctx).also { runtime.probe = it }
                runtime.restored?.let { saved ->
                    runtime.restored = null
                    reopen(runtime, saved, probe)
                }
                // Adres beklenen dosya yerine bir web sayfası döndürüyorsa (ör. süresi dolmuş bağlantı, oturum
                // gerektiren dosya, "PDF olarak kaydet") sayfanın HTML'i dosya diye kaydedilmez.
                if (servesPageInsteadOf(request.mime, probe.mime)) {
                    throw PageInsteadOfFileException()
                }
                Diagnostics.log("adresten indiriliyor (${probe.mime ?: "tür bilinmiyor"})", "indirme")
                if (runtime.file == null) {
                    // Sunucunun önerdiği ad yalnızca sayfadan anlamlı bir ad gelmediyse kullanılır (GitHub sürüm
                    // dosyalarında Gecko'nun önerdiği ad depolama anahtarı olan bir UUID olabiliyor).
                    val name = DownloadNames.finalName(
                        DownloadNames.preferReadable(request.suggestedName, probe.fileName, probe.finalUrl),
                        probe.finalUrl,
                        probe.mime ?: request.mime,
                        request.kind,
                    )
                    runtime.name = name
                    runtime.mime = probe.mime ?: request.mime
                    runtime.file = createFile(runtime, name, runtime.mime)
                }
                // Sunucu parçalı indirmeyi destekliyorsa bağlantı başına bir parçayla başlanır; parçası biten bağlantı en
                // yavaş parçanın kalanını ikiye bölüp alır (IDM'nin dinamik bölmesi). Desteklemiyorsa tek parça.
                val parallel = connections()
                val dynamic = probe.rangesSupported
                val parts = runtime.parts ?: java.util.concurrent.CopyOnWriteArrayList(
                    SegmentPlanner.plan(probe.total, parallel, probe.rangesSupported, if (dynamic) 1 else PIECES_PER_CONNECTION)
                        .map(::SegmentProgress),
                ).also { runtime.parts = it }
                runtime.bytes.set(parts.sumOf { it.done.get() })
                edit(id) {
                    it.copy(
                        name = runtime.name!!, total = probe.total, connections = if (dynamic) parallel else minOf(parts.size, parallel),
                        category = DownloadCategories.of(runtime.name, runtime.mime).orKind(request.kind),
                    )
                }
                report(id)
                persist(id)
                try {
                    segmentedFor(ctx).download(
                        probe.finalUrl, ctx, parts.toList(), runtime.file!!.sink,
                        parallel = parallel,
                        dynamic = dynamic,
                        onNewPart = { parts.add(it) },
                        onBytes = { runtime.bytes.addAndGet(it) },
                    )
                } catch (e: SegmentedDownloader.RangeNotHonoredException) {
                    // Sunucu parça isteğine uymadı: tek bağlantıyla baştan.
                    val single = java.util.concurrent.CopyOnWriteArrayList(listOf(SegmentProgress(Segment(0, 0, probe.total - 1))))
                    runtime.parts = single
                    runtime.bytes.set(0)
                    edit(id) { it.copy(connections = 1) }
                    segmentedFor(ctx).download(probe.finalUrl, ctx, single, runtime.file!!.sink, onBytes = { runtime.bytes.addAndGet(it) })
                }
            }
        }
    }

    /**
     * HLS akışı: parçalar sırayla tek dosyaya yazılır. Ses ayrı bir listedeyse (birçok sitede kaliteler sessiz gelir,
     * ses ayrı akar) ikisi de indirilip yeniden kodlamadan tek bir MP4'te birleştirilir.
     */
    private suspend fun downloadStream(id: String, runtime: Runtime) {
        val request = runtime.request
        val ctx = request.context
        val hls = hlsFor(ctx)
        val resolved = hls.resolve(request.url, ctx, request.variant)
        val media = resolved.media
        val parallel = connections().coerceIn(4, 12)
        val baseName = runtime.name?.substringBeforeLast('.')
        fun nameFor(ext: String) = DownloadNames.finalName(baseName?.let { "$it.$ext" }, request.url, null, MediaKind.VIDEO)
        val videoExt = if (media.initUrl != null) "mp4" else "ts"
        // HLS kaldığı yerden sürdürülemez; her başlangıçta dosya baştan yazılır.
        runtime.file?.discard()
        runtime.file = null
        runtime.bytes.set(0)
        edit(id) { it.copy(connections = parallel, fraction = 0f) }
        val audio = resolved.audio
        if (audio == null) {
            val name = nameFor(videoExt)
            runtime.name = name
            runtime.mime = if (media.initUrl != null) "video/mp4" else "video/mp2t"
            val file = createFile(runtime, name, runtime.mime).also { runtime.file = it }
            edit(id) { it.copy(name = name) }
            val count = media.segments.size
            hls.download(media, ctx, file.outputStream(), parallel = parallel) { done, bytes ->
                runtime.bytes.set(bytes)
                edit(id) { it.copy(fraction = done.toFloat() / count) }
            }
            return
        }
        val work = java.io.File(context.cacheDir, "hls-$id").apply { deleteRecursively(); mkdirs() }
        try {
            val videoFile = java.io.File(work, "video.$videoExt")
            val audioFile = java.io.File(work, "audio.${if (audio.initUrl != null) "mp4" else "ts"}")
            val count = media.segments.size + audio.segments.size
            var videoBytes = 0L
            videoFile.outputStream().buffered().use { out ->
                hls.download(media, ctx, out, parallel = parallel) { done, bytes ->
                    videoBytes = bytes
                    runtime.bytes.set(bytes)
                    edit(id) { it.copy(fraction = done.toFloat() / count) }
                }
            }
            audioFile.outputStream().buffered().use { out ->
                hls.download(audio, ctx, out, parallel = parallel) { done, bytes ->
                    runtime.bytes.set(videoBytes + bytes)
                    edit(id) { it.copy(fraction = (media.segments.size + done).toFloat() / count) }
                }
            }
            val merged = java.io.File(work, "out.mp4")
            val (source, ext) = runCatching {
                com.gtarayici.browser.media.TrackMuxer.mux(videoFile, audioFile, merged)
                merged to "mp4"
            }.getOrElse {
                // Birleştirilemedi: en azından görüntü kaydedilir.
                Diagnostics.log("ses ve görüntü birleştirilemedi; yalnızca görüntü kaydedildi", "indirme")
                videoFile to videoExt
            }
            val name = nameFor(ext)
            runtime.name = name
            runtime.mime = if (ext == "mp4") "video/mp4" else "video/mp2t"
            val file = createFile(runtime, name, runtime.mime).also { runtime.file = it }
            edit(id) { it.copy(name = name) }
            // Akış kapatılmaz: dosya kanalı tamamlama (commit) için açık kalmalı.
            val out = file.outputStream()
            source.inputStream().use { it.copyTo(out, 256 * 1024) }
            out.flush()
            runtime.bytes.set(source.length())
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Motor dosyayı hazır bir bağlantıyla verdiyse: sunucu parçalı indirmeyi destekliyor ve dosya büyükse hazır
     * bağlantı kapatılıp çok bağlantılı indirmeye geçilir. Aksi halde (tek seferlik adres, POST, blob: vb.)
     * hazır bağlantı kullanılır.
     */
    private suspend fun worthSplitting(runtime: Runtime): Boolean {
        val request = runtime.request
        if (!request.url.startsWith("http")) return false
        val probe = runtime.probe ?: runCatching { segmentedFor(request.context).probe(request.url, request.context) }.getOrNull() ?: return false
        if (!shouldSplit(request.mime, probe, connections())) return false
        runtime.probe = probe
        runCatching { request.response?.close() }
        return true
    }

    /** Her saniye hız ve ilerlemeyi günceller (hız son 3 sn'nin ortalaması). */
    private suspend fun measure(id: String, runtime: Runtime) {
        val samples = ArrayDeque<Long>()
        var ticks = 0
        var last = -1L
        var silent = 0
        while (coroutineScopeActive()) {
            delay(1_000)
            // Konumlar birkaç saniyede bir kaydedilir: uygulama kapanırsa en fazla birkaç saniyelik iş kaybolur.
            if (++ticks % 3 == 0) persist(id)
            val now = runtime.bytes.get()
            samples.addLast(now)
            if (samples.size > 4) samples.removeFirst()
            val speed = if (samples.size >= 2) (samples.last() - samples.first()) / (samples.size - 1) else 0
            silent = if (now == last) silent + 1 else 0
            last = now
            edit(id) { it.copy(done = now, speed = speed.coerceAtLeast(0), stalled = silent >= STALLED_SECONDS) }
            report(id)
        }
    }

    private suspend fun coroutineScopeActive(): Boolean = kotlin.coroutines.coroutineContext.isActive

    private fun complete(id: String, runtime: Runtime, directory: String, savedName: String) {
        val size = runtime.bytes.get()
        scope.launch(Dispatchers.Main) {
            store.dispatch(
                DownloadAction.UpdateDownloadAction(
                    base(id).copy(
                        fileName = savedName,
                        contentType = runtime.mime,
                        contentLength = size,
                        currentBytesCopied = size,
                        status = DownloadState.Status.COMPLETED,
                        directoryPath = directory,
                    ),
                ),
            )
        }
    }

    /** İlerlemeyi Mozilla indirme kaydına yansıtır (İndirilenler ekranı bunu gösterir). */
    private fun report(id: String) {
        val task = task(id) ?: return
        val status = when (task.status) {
            TaskStatus.QUEUED, TaskStatus.RUNNING -> DownloadState.Status.DOWNLOADING
            TaskStatus.PAUSED, TaskStatus.WAITING -> DownloadState.Status.PAUSED
            TaskStatus.COMPLETED -> DownloadState.Status.COMPLETED
            TaskStatus.FAILED -> DownloadState.Status.FAILED
        }
        scope.launch(Dispatchers.Main) {
            val existing = store.state.downloads[id]
            val state = (existing ?: base(id)).copy(
                fileName = task.name,
                contentLength = task.total.takeIf { it > 0 },
                currentBytesCopied = task.done,
                status = status,
            )
            if (existing == null) {
                // Mozilla'nın indirme ara katmanı "yeni indirme" eklenince kendi indirme hizmetini başlatıp aynı dosyayı
                // ikinci kez indiriyordu (her indirme iki kopya). Hizmet bitmiş/başarısız kayıtlar için başlatılmadığından
                // kayıt önce bu durumla eklenir, hemen ardından gerçek durumuyla güncellenir.
                store.dispatch(DownloadAction.AddDownloadAction(state.copy(status = DownloadState.Status.FAILED)))
                if (status != DownloadState.Status.FAILED) store.dispatch(DownloadAction.UpdateDownloadAction(state))
            } else {
                store.dispatch(DownloadAction.UpdateDownloadAction(state))
            }
        }
    }

    private fun base(id: String): DownloadState {
        val runtime = runtimes[id]
        val existing = store.state.downloads[id]
        return existing ?: DownloadState(
            id = id,
            url = runtime?.request?.url ?: task(id)?.url ?: "",
            fileName = runtime?.name,
            contentType = runtime?.mime,
            private = runtime?.request?.context?.private ?: false,
            referrerUrl = runtime?.request?.context?.referer,
            userAgent = runtime?.request?.context?.userAgent,
            skipConfirmation = true,
        )
    }

    private fun edit(id: String, change: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    /**
     * Önceki oturumdan yarım kalan indirmeleri kayıttan geri yükler. Kullanıcının duraklattıkları duraklatılmış kalır;
     * diğerleri "kendiliğinden sürdür" açıksa sıraya girer. Dosya ve parçalar indirme başlayınca yeniden açılır;
     * sunucudaki dosya değiştiyse indirme baştan başlar. [markInterrupted]'dan önce çağrılmalı.
     */
    fun restore() {
        try {
            restoreFromJournal()
        } finally {
            _restored.value = true
        }
    }

    private val _restored = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Yarım kalan indirmeler kayıttan yüklendi mi? Yüklenene kadar kayıttaki "başarısız" durumu kesin değildir. */
    val restored: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _restored

    private fun restoreFromJournal() {
        val journal = journal ?: return
        val entries = journal.load()
        val autoResume = prefs?.autoResume?.value ?: true
        entries.filterNot { runtimes.containsKey(it.id) }.forEach { saved ->
            val request = NewDownload(
                url = saved.url,
                suggestedName = saved.name,
                mime = saved.mime,
                kind = saved.kind,
                context = RequestContext(userAgent = saved.userAgent, referer = saved.referer, contextId = saved.contextId),
                id = saved.id,
            )
            val runtime = Runtime(request).also {
                it.name = saved.name
                it.mime = saved.mime
                it.restored = saved
                it.userPaused = saved.paused
                it.bytes.set(saved.doneBytes)
            }
            runtimes[saved.id] = runtime
            val status = if (saved.paused || !autoResume) TaskStatus.PAUSED else TaskStatus.QUEUED
            _tasks.update { list ->
                list.filterNot { it.id == saved.id } + DownloadTask(
                    saved.id, saved.name, saved.url, saved.kind, status,
                    total = saved.total, done = saved.doneBytes,
                    connections = saved.parts.size.coerceAtLeast(1),
                    category = DownloadCategories.of(saved.name, saved.mime).orKind(saved.kind),
                )
            }
            report(saved.id)
        }
        if (entries.isNotEmpty()) {
            Diagnostics.log("yarım kalan ${entries.size} indirme geri yüklendi", "indirme")
            schedule()
        }
    }

    /** Kayıttaki dosyayı yeniden açar; dosya kayıpsa veya sunucudaki dosya değiştiyse baştan başlanır. */
    private fun reopen(runtime: Runtime, saved: JournalEntry, probe: Probe) {
        val same = probe.rangesSupported && probe.sameFileAs(saved.total, saved.etag, saved.lastModified)
        val file = if (same) {
            PublicFile.reopen(context, saved.uri?.let(android.net.Uri::parse), saved.path, saved.name, saved.folder)
        } else {
            null
        }
        if (file == null) {
            Diagnostics.log("yarım indirme sürdürülemedi, baştan başlıyor", "indirme")
            discardRestored(saved)
            runtime.parts = null
            runtime.bytes.set(0)
            return
        }
        runtime.file = file
        runtime.name = saved.name
        runtime.mime = saved.mime ?: runtime.mime
        runtime.parts = java.util.concurrent.CopyOnWriteArrayList(
            saved.parts.map { p -> SegmentProgress(Segment(p.index, p.start, p.end)).also { it.done.set(p.done.coerceAtMost(p.end - p.start + 1)) } },
        )
    }

    private fun discardRestored(saved: JournalEntry) {
        PublicFile.reopen(context, saved.uri?.let(android.net.Uri::parse), saved.path, saved.name, saved.folder)?.discard()
    }

    /** Kaldığı yerden sürdürülebilir mi (parçalı, kayıtlı dosya)? */
    private fun canResume(runtime: Runtime): Boolean =
        runtime.parts != null && runtime.probe?.rangesSupported == true && runtime.file != null

    /** Sürdürme kaydını yazar (gizli sekme, kasaya giden ve sürdürülemeyen indirmeler yazılmaz). */
    private fun persist(id: String) {
        val journal = journal ?: return
        val runtime = runtimes[id] ?: return
        val request = runtime.request
        if (request.context.private || runtime.encrypt || !canResume(runtime)) return
        val file = runtime.file ?: return
        val probe = runtime.probe ?: return
        val parts = runtime.parts ?: return
        journal.put(
            entry = JournalEntry(
                id = id,
                url = request.url,
                name = runtime.name ?: file.displayName,
                mime = runtime.mime,
                kind = request.kind,
                userAgent = request.context.userAgent,
                referer = request.context.referer,
                contextId = request.context.contextId,
                uri = file.uri?.toString(),
                path = file.localFile?.absolutePath,
                folder = file.relativeFolder,
                total = probe.total,
                etag = probe.etag,
                lastModified = probe.lastModified,
                finalUrl = probe.finalUrl,
                parts = parts.sortedBy { it.start }.map { JournalEntry.SavedPart(it.index, it.start, it.end, it.done.get()) },
                paused = runtime.userPaused,
                createdAt = runtime.createdAt,
            ),
            // İptal edilen veya biten indirmenin kaydı, o sırada süren bir yazmayla geri gelmesin.
            onlyIf = { id !in forgotten },
        )
    }


    private fun persistLater(id: String) {
        if (journal == null) return
        scope.launch(Dispatchers.IO) { persist(id) }
    }

    private fun forget(id: String) {
        val journal = journal ?: return
        forgotten += id
        journal.remove(id)
    }

    /** Uygulama yeniden açıldığında yarım kalmış eski kayıtlar "başarısız" sayılır; "Yeniden dene" ile baştan alınır. */
    fun markInterrupted() {
        store.state.downloads.values
            .filter { (it.status == DownloadState.Status.DOWNLOADING || it.status == DownloadState.Status.PAUSED) && !owns(it.id) }
            .forEach { store.dispatch(DownloadAction.UpdateDownloadAction(it.copy(status = DownloadState.Status.FAILED))) }
    }

    /** Mozilla kaydından yeniden başlatır (İndirilenler → "Yeniden dene"). */
    fun retryFromState(state: DownloadState) {
        if (owns(state.id)) {
            retry(state.id)
            return
        }
        enqueue(
            NewDownload(
                url = state.url,
                suggestedName = state.fileName,
                mime = state.contentType,
                context = RequestContext(
                    userAgent = state.userAgent,
                    referer = state.referrerUrl,
                    private = state.private,
                    contextId = state.sessionId?.let { store.state.findTabOrCustomTab(it) }?.contextId,
                ),
                id = state.id,
            ),
        )
    }

    companion object {
        /** Ada göre kategori "Diğer" çıktıysa indirmenin türüne göre (ör. uzantısız video adresi). */
        internal fun DownloadCategory.orKind(kind: MediaKind): DownloadCategory =
            if (this == DownloadCategory.OTHER) DownloadCategories.of(kind) else this

        /** Bağlantı kopması veya sunucunun geçici sorunu mu (yeniden denenebilir)? */
        internal fun isTransient(error: Throwable): Boolean {
            val (kind, _) = DownloadErrors.classify(error)
            return kind == DownloadErrors.Kind.NETWORK || kind == DownloadErrors.Kind.SERVER || kind == DownloadErrors.Kind.RATE_LIMITED
        }

        /** Kendiliğinden yeniden denemeler arasındaki bekleme. */
        private val RETRY_DELAYS_MS = longArrayOf(5_000, 20_000, 60_000)
        const val AUTO_RETRIES = 3

        /**
         * Hazır bağlantı bırakılıp adresten yeniden (çok parçalı) indirilsin mi? Adresin verdiği dosya, motorun verdiği
         * dosyayla aynı türde olmalı: "PDF olarak kaydet"te adres sayfanın kendisidir ve HTML döner; o zaman yeniden
         * indirmek PDF yerine sayfanın HTML'ini kaydeder (0.14–0.15'te PDF'ler bu yüzden bozuk açılıyordu).
         */
        internal fun looksLikePdf(buffer: ByteArray, length: Int): Boolean =
            length >= 5 && String(buffer, 0, 5, Charsets.US_ASCII) == "%PDF-"

        /** İstenen dosya HTML değilken adres HTML döndürüyor mu? */
        internal fun servesPageInsteadOf(requestMime: String?, servedMime: String?): Boolean {
            val wanted = requestMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            val served = servedMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (wanted.isEmpty() || wanted == "application/octet-stream" || wanted.contains("html")) return false
            return served == "text/html" || served == "application/xhtml+xml"
        }

        internal fun shouldSplit(requestMime: String?, probe: Probe, connections: Int): Boolean {
            if (!probe.rangesSupported || probe.total < SegmentPlanner.MIN_SPLIT_BYTES || connections <= 1) return false
            if (requestMime.isNullOrBlank() || requestMime == "application/octet-stream") return true
            val wanted = requestMime.substringBefore(';').trim().lowercase()
            val served = probe.mime?.substringBefore(';')?.trim()?.lowercase() ?: return false
            return wanted == served
        }
        /** Bu kadar saniye hiç bayt gelmezse "Sunucu yanıt vermiyor" gösterilir. */
        const val STALLED_SECONDS = 12
        const val MAX_RUNNING = 3
        const val PIECES_PER_CONNECTION = 3
        const val DEFAULT_CONNECTIONS = 8
    }
}
