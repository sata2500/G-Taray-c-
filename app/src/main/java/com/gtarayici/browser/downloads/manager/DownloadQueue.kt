package com.gtarayici.browser.downloads.manager

import com.gtarayici.browser.catching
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
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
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
    /** Seçilen kalitenin yüksekliği; akışın adresleri yenilenince aynı kalite bununla bulunur. */
    val variantHeight: Int? = null,
    /** Dosyanın bulunduğu sayfa. */
    val page: String? = null,
) {
    /** Parça parça gelen yayın (HLS veya DASH) mı? */
    val isStream: Boolean get() = kind == MediaKind.STREAM || DownloadNames.kind(url, mime) == MediaKind.STREAM
}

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
    val remainingMs: Long? get() = when {
        speed <= 0 -> null
        total > 0 -> (total - done) * 1000 / speed
        // Yayının boyutu bilinmez; şimdiye kadar inen parçalardan kestirilir.
        fraction != null && fraction > 0.02f && fraction < 1f && done > 0 -> (done / fraction * (1 - fraction) * 1000 / speed).toLong()
        else -> null
    }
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
    /** Başlıkları olduğu gibi gönderen bağlantı (bkz. [RefererClient]); yoksa yalnızca motor kullanılır. */
    direct: ((private: Boolean) -> Client)? = null,
    userAgent: () -> String? = { null },
    /** Bağlantı durumu; yoksa her zaman bağlı sayılır. */
    private val network: StateFlow<NetworkState>? = null,
    /** İndirme sürerken true: motorun sunucu başına bağlantı sınırı indirmelere yer açacak kadar yükseltilir. */
    private val onActive: (Boolean) -> Unit = {},
) {
    // Gizli ve normal sekmelerin hangi sunucuda ne gerektiğine dair bilgisi karışmasın diye ayrı.
    private val normalClient: Client = direct?.let { RefererClient(client, it(false), userAgent) } ?: client
    private val privateClient: Client = direct?.let { RefererClient(client, it(true), userAgent) } ?: client

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    /**
     * İsteğin geçeceği ağ yolu. Normalde tarayıcı motoru (site çerezleri, tarayıcı VPN'i). VPN yalnızca gizli
     * sekmelerdeyse motorun bağlantısı VPN'siz olduğundan gizli sekme indirmeleri doğrudan VPN'in yerel vekilinden
     * gider; normal sekme indirmeleri hız için doğrudan bağlanır.
     */
    fun clientFor(private: Boolean): Client {
        val port = privateProxy()
        return if (private && port != null) ProxiedClient(port) else if (private) privateClient else normalClient
    }

    private fun segmentedFor(ctx: RequestContext, stats: TransferStats = TransferStats()) = SegmentedDownloader(clientFor(ctx.private), stats = stats)
    private fun hlsFor(ctx: RequestContext, stats: TransferStats) = HlsDownloader(clientFor(ctx.private), stats)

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
    private class Runtime(@Volatile var request: NewDownload, val encrypt: Boolean = false) {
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
        /** Son yeniden denemedeki bayt: o günden beri ilerlendiyse deneme hakkı tazelenir. */
        var retryMark = 0L
        /** Bağlantı sorunlarının sayımı ve bu çalıştırmada inen bayt (tanılama kaydı için). */
        @Volatile var stats = TransferStats()
        @Volatile var startedAt = 0L
        @Volatile var startedBytes = 0L
        @Volatile var receivedAt = 0L
        /** Son hata geçiciydi (bağlantı/sunucu): "Yeniden dene" baştan değil kaldığı yerden sürer. */
        var resumableFailure = false
        /** Motorun verdiği hazır bağlantı okundu; ikinci kez okunamaz, sonraki deneme adresten yapılır. */
        var responseUsed = false
        /** Sunucu artık izin vermiyor (bağlantının süresi doldu); sayfadan alınan yeni adresle sürdürülebilir. */
        var linkExpired = false
        /** Adres yenilenmeden önceki yoklama: yeni adresteki dosyanın aynı dosya olduğu bununla denetlenir. */
        var stale: Probe? = null
        /** İndirme bitti, dosya hazırlanıyor (ses ve görüntü birleştiriliyor): veri gelmemesi olağan. */
        @Volatile var finishing = false
        val createdAt = System.currentTimeMillis()
    }

    /** Akış indirmelerinin yarım dosyaları (telefonun yedeğine girmez, diğer uygulamalara görünmez). */
    private val streamsDir = java.io.File(context.noBackupFilesDir, "akislar")

    private fun workOf(id: String) = StreamWork(java.io.File(streamsDir, id.filter { it.isLetterOrDigit() || it == '-' }))

    /** Çalışan iş durunca akışın yarım dosyalarını siler. */
    private fun discardStream(id: String, runtime: Runtime) {
        if (!runtime.request.isStream) return
        val job = runtime.job
        scope.launch(Dispatchers.IO) {
            job?.join()
            workOf(id).clear()
        }
    }

    private val runtimes = ConcurrentHashMap<String, Runtime>()

    /** Kaydı silinmiş (biten, iptal edilen, kalıcı hatayla biten) indirmeler. */
    private val forgotten: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        scope.launch {
            _tasks.map { tasks -> tasks.any { it.status == TaskStatus.RUNNING } }.distinctUntilChanged().collect(onActive)
        }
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
        // Bağlantı sayısı değişince süren indirmeler de kaldığı yerden yeni sayıyla devam eder.
        prefs?.let { prefs -> scope.launch { prefs.connections.drop(1).collect { applyConnections() } } }
    }

    /**
     * Bağlantısının süresi dolduğu için yarım kalan indirmeyi, aynı sayfadan yeni alınan adresle kaldığı yerden sürdürür
     * (IDM'deki "indirme adresini yenile"). Böyle bir indirme yoksa null.
     */
    private fun renew(request: NewDownload): String? {
        val page = request.page ?: return null
        val (id, runtime) = runtimes.entries.firstOrNull { (id, runtime) ->
            val old = runtime.request
            runtime.linkExpired && task(id)?.status == TaskStatus.FAILED && old.page == page && old.isStream == request.isStream &&
                old.kind == request.kind && plainName(old.suggestedName) == plainName(request.suggestedName) && old.context.private == request.context.private &&
                old.variantHeight == request.variantHeight
        } ?: return null
        Diagnostics.log("yarım indirme yeni adresle sürüyor", "indirme")
        runtime.request = request.copy(id = id)
        runtime.linkExpired = false
        // Yeni adres yeniden yoklanır; dosya aynı değilse (boyut, ETag) baştan başlanır.
        runtime.stale = runtime.probe ?: runtime.stale
        runtime.probe = null
        forgotten.remove(id)
        edit(id) { it.copy(url = request.url) }
        resume(id)
        return id
    }

    /** Uzantısız ad: yeniden açılan uygulamada kayıtlı ad "Başlık.mp4", sayfadan gelen "Başlık"tır. */
    private fun plainName(name: String?): String? = name?.let(DownloadNames::sanitize)?.let {
        if (DownloadNames.kindOfName(it) == MediaKind.OTHER) it else it.substringBeforeLast('.')
    }

    fun enqueue(request: NewDownload): String {
        renew(request)?.let { return it }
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

    /** Sürenleri inen kısmı koruyarak yeniden başlatır; sürdürülemeyenler (sunucu parça vermiyor) bozulmaz. */
    private fun applyConnections() {
        val wanted = connections()
        _tasks.value.filter { it.status == TaskStatus.RUNNING && it.connections != wanted }.forEach { task ->
            val runtime = runtimes[task.id] ?: return@forEach
            if (runtime.finishing || !canResume(runtime)) return@forEach
            runtime.job?.cancel()
            edit(task.id) { it.copy(status = TaskStatus.QUEUED, speed = 0) }
        }
        schedule()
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
        if ((runtime.resumableFailure || runtime.linkExpired) && canResume(runtime)) {
            runtime.resumableFailure = false
            runtime.linkExpired = false
            forgotten.remove(id)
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
        runtime.stale = null
        runtime.linkExpired = false
        runtime.userPaused = false
        runtime.autoRetries = 0
        if (runtime.request.isStream) workOf(id).clear()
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
        discardStream(id, runtime)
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
                if (runtime.request.isStream) workOf(id).clear()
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
                    transient && canResume(runtime) && (runtime.autoRetries < AUTO_RETRIES || runtime.bytes.get() - runtime.retryMark > RETRY_PROGRESS_BYTES) && (prefs?.autoResume?.value ?: true) -> {
                        val progressed = runtime.bytes.get() - runtime.retryMark > RETRY_PROGRESS_BYTES
                        if (progressed) runtime.autoRetries = 0
                        runtime.retryMark = runtime.bytes.get()
                        runtime.autoRetries++
                        Diagnostics.log("indirme kesildi, yeniden denenecek (${runtime.autoRetries}/$AUTO_RETRIES): ${DownloadErrors.code(e)}", "indirme")
                        edit(id) { it.copy(status = TaskStatus.WAITING, waitingFor = WaitReason.RETRY, speed = 0) }
                        report(id)
                        persist(id)
                        scope.launch {
                            delay(if (progressed) 1_000 else RETRY_DELAYS_MS[(runtime.autoRetries - 1).coerceIn(0, RETRY_DELAYS_MS.lastIndex)])
                            if (task(id)?.status == TaskStatus.WAITING && blocker() == null) {
                                edit(id) { it.copy(status = TaskStatus.QUEUED, waitingFor = null) }
                                schedule()
                            }
                        }
                    }
                    else -> {
                        Diagnostics.log("indirme başarısız: ${DownloadErrors.code(e)}", "indirme")
                        edit(id) { it.copy(status = TaskStatus.FAILED, speed = 0, error = reasonFor(runtime, e), waitingFor = null) }
                        report(id)
                        // Kalıcı hata (izin yok, bağlantının süresi dolmuş…): sürdürme kaydı tutulmaz.
                        // Yer kalmadıysa da inen kısım durur: yer açılıp "Yeniden dene"ye basılınca oradan sürer.
                        val full = DownloadErrors.classify(e).first == DownloadErrors.Kind.STORAGE
                        runtime.resumableFailure = transient || full
                        // Bağlantının süresi dolduysa inen kısım saklanır: sayfadan yeni adres alınınca oradan sürer.
                        runtime.linkExpired = !transient && canResume(runtime) && DownloadErrors.classify(e).first.let {
                            it == DownloadErrors.Kind.EXPIRED || it == DownloadErrors.Kind.FORBIDDEN || it == DownloadErrors.Kind.PAGE_INSTEAD
                        }
                        if (runtime.resumableFailure || runtime.linkExpired) persist(id) else forget(id)
                    }
                }
            } finally {
                logTransfer(id, runtime)
                withContext(kotlinx.coroutines.NonCancellable) { schedule() }
            }
        }
    }

    /** Aktarımın hızı ve bağlantı sorunları (adres ya da dosya adı yazılmaz). */
    private fun logTransfer(id: String, runtime: Runtime) {
        val began = runtime.startedAt.takeIf { it > 0 } ?: return
        runtime.startedAt = 0
        val bytes = runtime.bytes.get() - runtime.startedBytes
        if (bytes < 1_000_000 && runtime.stats.clean) return
        val connections = task(id)?.connections ?: return
        val until = runtime.receivedAt.takeIf { it > began } ?: System.currentTimeMillis()
        Diagnostics.log("aktarım: ${runtime.stats.summary(connections, bytes.coerceAtLeast(0), until - began)}", "indirme")
    }

    private fun beginTransfer(runtime: Runtime): TransferStats {
        runtime.startedAt = System.currentTimeMillis()
        runtime.receivedAt = 0
        runtime.startedBytes = runtime.bytes.get()
        return TransferStats().also { runtime.stats = it }
    }

    private fun reasonFor(runtime: Runtime, error: Exception): String {
        val kind = DownloadErrors.classify(error).first
        val expired = kind == DownloadErrors.Kind.EXPIRED || kind == DownloadErrors.Kind.FORBIDDEN || kind == DownloadErrors.Kind.PAGE_INSTEAD
        // Yarım kısım duruyorsa kullanıcıya kaybolmadığı ve nasıl süreceği söylenir.
        return if (expired && runtime.request.page != null && canResume(runtime) && (task(runtime.request.id)?.done ?: 0) > 0) {
            context.getString(com.gtarayici.browser.R.string.dl_err_renew)
        } else {
            DownloadErrors.reason(context, error)
        }
    }

    private suspend fun run(id: String, runtime: Runtime) {
        val request = runtime.request
        val ctx = request.context
        when {
            request.isStream -> downloadStream(id, runtime)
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
                runtime.stale?.let { old ->
                    runtime.stale = null
                    if (runtime.file != null && (!probe.rangesSupported || !probe.sameFileAs(old.total, null, null))) {
                        runtime.file?.discard()
                        runtime.file = null
                        runtime.parts = null
                        runtime.bytes.set(0)
                    }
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
                val stats = beginTransfer(runtime)
                try {
                    segmentedFor(ctx, stats).download(
                        probe.finalUrl, ctx, parts.toList(), runtime.file!!.sink,
                        parallel = parallel,
                        dynamic = dynamic,
                        onNewPart = { parts.add(it) },
                        onBytes = { runtime.bytes.addAndGet(it) },
                    )
                } catch (e: SegmentedDownloader.HttpStatusException) {
                    // Yönlendirmenin verdiği imzalı adresin süresi indirme sürerken doldu: asıl adresten yenisi alınır.
                    val progressed = runtime.bytes.get() > runtime.startedBytes
                    if (e.status !in EXPIRED || !dynamic || !progressed || probe.finalUrl == request.url) throw e
                    val fresh = segmentedFor(ctx).probe(request.url, ctx)
                    if (!fresh.rangesSupported || !probe.sameFileAs(fresh.total, fresh.etag, fresh.lastModified)) throw e
                    runtime.probe = fresh
                    logTransfer(id, runtime)
                    return run(id, runtime)
                } catch (e: SegmentedDownloader.RangeNotHonoredException) {
                    // Sunucu parça isteğine uymadı: tek bağlantıyla baştan.
                    val single = java.util.concurrent.CopyOnWriteArrayList(listOf(SegmentProgress(Segment(0, 0, probe.total - 1))))
                    runtime.parts = single
                    runtime.bytes.set(0)
                    edit(id) { it.copy(connections = 1) }
                    segmentedFor(ctx, stats).download(probe.finalUrl, ctx, single, runtime.file!!.sink, onBytes = { runtime.bytes.addAndGet(it) })
                }
            }
        }
    }

    /**
     * HLS veya DASH akışı: parçalar uygulamanın kendi alanında birikir ([StreamWork]), bitince ses ve görüntü yeniden
     * kodlanmadan tek bir MP4'te birleştirilip İndirilenler'e taşınır.
     */
    private suspend fun downloadStream(id: String, runtime: Runtime) {
        val request = runtime.request
        val ctx = request.context
        val parallel = connections()
        val work = workOf(id)
        runtime.finishing = false
        runtime.restored = null
        runtime.file?.discard()
        runtime.file = null
        runtime.bytes.set(0)
        edit(id) { it.copy(connections = parallel, fraction = it.fraction ?: 0f) }
        persist(id)
        val stats = beginTransfer(runtime)
        val live: (Long) -> Unit = { bytes ->
            // İlk bildirim önceki denemelerden kalan kısımdır; hıza sayılmaz.
            if (runtime.startedBytes < 0) runtime.startedBytes = bytes
            runtime.bytes.set(bytes)
        }
        runtime.startedBytes = -1
        val result = work.fetch(hlsFor(ctx, stats), request.url, ctx, request.variant, request.variantHeight, parallel, live) { fraction, _ ->
            edit(id) { it.copy(fraction = fraction) }
        }
        runtime.receivedAt = System.currentTimeMillis()
        runtime.finishing = true
        val job = kotlin.coroutines.coroutineContext
        val (source, ext) = assemble(work, result) { job.isActive }
        job.ensureActive()
        val baseName = runtime.name?.let { name -> if (DownloadNames.kindOfName(name) == MediaKind.OTHER) name else name.substringBeforeLast('.') }
        val name = DownloadNames.finalName(baseName?.let { "$it.$ext" }, request.url, null, MediaKind.VIDEO)
        runtime.name = name
        runtime.mime = when (ext) {
            "mp4" -> "video/mp4"
            "m4a" -> "audio/mp4"
            "webm" -> "video/webm"
            else -> "video/mp2t"
        }
        val file = createFile(runtime, name, runtime.mime).also { runtime.file = it }
        edit(id) { it.copy(name = name) }
        file.copyFrom(source, isActive = { job.isActive })
        job.ensureActive()
        runtime.bytes.set(source.length())
    }

    /** Ses ve görüntüyü birleştirir ya da tek dosyayı düzgün bir MP4'e çevirir; olmazsa inen dosya olduğu gibi kalır. */
    private fun assemble(work: StreamWork, result: StreamWork.Result, isActive: () -> Boolean): Pair<java.io.File, String> {
        val muxer = com.gtarayici.browser.media.TrackMuxer
        val (video, audio, resolved) = result
        val webm = resolved.webm
        if (audio != null) {
            val merged = java.io.File(work.dir, if (webm) "sonuc.webm" else "sonuc.mp4")
            return try {
                if (webm) muxer.muxWebm(video, audio, merged, isActive = isActive) else muxer.mux(video, audio, merged, isActive = isActive)
                merged to merged.extension
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Birleştirilemedi: en azından görüntü kaydedilir.
                Diagnostics.log("ses ve görüntü birleştirilemedi; yalnızca görüntü kaydedildi", "indirme")
                merged.delete()
                video to video.extension
            }
        }
        if (webm) return video to "webm"
        val clean = java.io.File(work.dir, "sonuc.mp4")
        return try {
            val info = muxer.remux(video, clean, isActive)
            // Zaman damgaları akışın ortasında baştan başlıyorsa (araya giren bölüm) çıktı eksik kalabilir.
            val expected = resolved.media.duration
            if (expected > 0 && info.seconds < expected * 0.9 - 2) error("Süre eksik")
            clean to if (info.hasVideo) "mp4" else "m4a"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.log("akış MP4'e çevrilemedi, indiği gibi kaydedildi", "indirme")
            clean.delete()
            video to video.extension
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
        val probe = runtime.probe ?: catching { segmentedFor(request.context).probe(request.url, request.context) }.getOrNull() ?: return false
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
            edit(id) { it.copy(done = now, speed = speed.coerceAtLeast(0), stalled = silent >= STALLED_SECONDS && !runtime.finishing) }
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
        // Kaydı olmayan (iptal edilmiş, gizli sekmeden kalan) yarım akışlar yer kaplamasın.
        val kept = entries.map { workOf(it.id).dir.name } + runtimes.keys.map { workOf(it).dir.name }
        streamsDir.listFiles()?.filterNot { it.name in kept }?.forEach { it.deleteRecursively() }
        val autoResume = prefs?.autoResume?.value ?: true
        entries.filterNot { runtimes.containsKey(it.id) }.forEach { saved ->
            val request = NewDownload(
                url = saved.url,
                suggestedName = saved.name,
                mime = saved.mime,
                kind = saved.kind,
                context = RequestContext(userAgent = saved.userAgent, referer = saved.referer, contextId = saved.contextId, headers = saved.headers, headersHost = saved.headersHost),
                id = saved.id,
                variant = saved.variant,
                variantHeight = saved.variantHeight,
                page = saved.page,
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
                    fraction = saved.streamFraction,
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
        runtime.request.isStream || runtime.restored != null ||
            runtime.parts != null && (runtime.probe ?: runtime.stale)?.rangesSupported == true && runtime.file != null

    /** Sürdürme kaydını yazar (gizli sekme, kasaya giden ve sürdürülemeyen indirmeler yazılmaz). */
    private fun persist(id: String) {
        val journal = journal ?: return
        val runtime = runtimes[id] ?: return
        val request = runtime.request
        if (request.context.private || runtime.encrypt || !canResume(runtime)) return
        if (request.isStream) {
            val task = task(id) ?: return
            journal.put(
                JournalEntry(
                    id = id, url = request.url, name = runtime.name ?: task.name, mime = request.mime, kind = MediaKind.STREAM,
                    userAgent = request.context.userAgent, referer = request.context.referer, contextId = request.context.contextId,
                    uri = null, path = null, folder = null, total = -1, etag = null, lastModified = null, finalUrl = null, parts = emptyList(),
                    paused = runtime.userPaused, createdAt = runtime.createdAt, page = request.page,
                    variant = request.variant, variantHeight = request.variantHeight, streamFraction = task.fraction ?: 0f,
                    headers = request.context.headers, headersHost = request.context.headersHost,
                ),
                onlyIf = { id !in forgotten },
            )
            return
        }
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
                page = request.page,
                headers = request.context.headers,
                headersHost = request.context.headersHost,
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
        val EXPIRED = setOf(401, 403, 404, 410)
        const val RETRY_PROGRESS_BYTES = 1L * 1024 * 1024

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
