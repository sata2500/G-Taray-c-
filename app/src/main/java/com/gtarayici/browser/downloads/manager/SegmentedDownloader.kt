package com.gtarayici.browser.downloads.manager

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response

/** İndirilen baytların yazıldığı hedef; parçalar dosyanın kendi konumlarına yazılır. */
interface DownloadSink {
    fun write(position: Long, buffer: ByteArray, length: Int)
}

/** İstek başlıkları: tarayıcının kimliği ve sayfanın adresi (birçok site bunlarsız indirmeye izin vermez). */
data class RequestContext(
    val userAgent: String? = null,
    val referer: String? = null,
    val private: Boolean = false,
    /** Mozilla indiricisinin verdiği çerez başlığı (motor çerezleri zaten ekler; yalnızca boşsa kullanılır). */
    val cookie: String? = null,
    /**
     * İndirmenin başladığı profilin kapsayıcısı. Varsayılan dışındaki bir profilde motorun (varsayılan profilin)
     * çerezleri eklenmez; yalnızca o profilden gelen [cookie] başlığı gönderilir. Böylece profiller birbirine sızmaz.
     */
    val contextId: String? = null,
    /** Oynatıcının bu dosyayı isterken gönderdiği başlıklar (Referer, Origin, yetki…); yalnızca [headersHost] sitesine tam gider. */
    val headers: Map<String, String> = emptyMap(),
    /** [headers]'ın görüldüğü sunucu. */
    val headersHost: String? = null,
    /** Sunucu → oynatıcının o sunucuya gönderdiği çerez başlığı. Her çerez yalnızca kendi sunucusuna gönderilir. */
    val cookies: Map<String, String> = emptyMap(),
) {
    /**
     * [url] için gönderilecek başlıklar. Yetki ve siteye özel başlıklar başka bir siteye verilmez; akışın parçaları başka
     * bir siteden geliyorsa oraya yalnızca sayfa adresi ve tarayıcı kimliği gider.
     */
    fun headersFor(url: String, script: Boolean = false): MutableHeaders {
        val result = MutableHeaders()
        val host = hostOf(url)
        val sameSite = headersHost != null && host != null && siteOf(host) == siteOf(headersHost)
        headers.forEach { (name, value) ->
            if (sameSite || name.lowercase() in PUBLIC_HEADERS) result.set(name, value)
        }
        userAgent?.let { result.set("User-Agent", it) }
        val page = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value ?: referer
        page?.takeIf { it.startsWith("http") }?.let {
            result.set("Referer", it)
            // Oynatıcılar listeyi ve parçaları betikle (XHR) ister; tarayıcı bu isteklerde Origin de gönderir ve bazı
            // sunucular onu bekler.
            if (script && headers.isEmpty()) originOf(it)?.let { origin -> result.set("Origin", origin) }
        }
        val own = cookies[host]?.takeIf { it.isNotBlank() } ?: cookie?.takeIf { it.isNotBlank() }
        own?.let { result.set("Cookie", it) }
        return result
    }

    /** Motorun kendi çerezleri isteğe eklensin mi? */
    val cookiePolicy: Request.CookiePolicy
        get() = if (contextId != null && !private) Request.CookiePolicy.OMIT else Request.CookiePolicy.INCLUDE

    companion object {
        private val PUBLIC_HEADERS = setOf("referer", "origin", "user-agent", "accept", "accept-language")

        /** "cdn.ornek.com:8080" biçiminde sunucu (varsayılan olmayan bağlantı noktasıyla). */
        fun hostOf(url: String): String? = originOf(url)?.substringAfter("://")

        /** Sunucunun sitesi: IP adresinde kendisi, "a.b.ornek.com" için "ornek.com", "x.ornek.com.tr" için "ornek.com.tr". */
        internal fun siteOf(host: String): String {
            val name = host.substringBefore(':').lowercase()
            val parts = name.split('.')
            if (parts.size <= 2 || parts.all { it.toIntOrNull() != null }) return name
            // "com.tr", "co.uk" gibi iki parçalı uzantılar.
            val count = if (parts.last().length == 2 && parts[parts.size - 2].length <= 3) 3 else 2
            return parts.takeLast(count).joinToString(".")
        }
    }
}

/** Sunucunun dosya hakkında söyledikleri. */
data class Probe(
    val total: Long,
    val rangesSupported: Boolean,
    val mime: String?,
    val fileName: String?,
    val finalUrl: String,
    /** Dosyanın sürüm işareti (ETag) ve değişme tarihi: yarım indirme sürdürülürken dosyanın değişmediği bunlarla anlaşılır. */
    val etag: String? = null,
    val lastModified: String? = null,
) {
    /**
     * Daha önce yoklanan dosyayla aynı dosya mı? Boyut farklıysa veya iki tarafta da bulunan ETag/tarih değiştiyse
     * dosya sunucuda değişmiştir; eski parçaların üstüne yazmak bozuk dosya verir.
     */
    fun sameFileAs(total: Long, etag: String?, lastModified: String?): Boolean {
        if (total > 0 && this.total > 0 && total != this.total) return false
        if (etag != null && this.etag != null && weak(etag) != weak(this.etag)) return false
        if (etag == null && lastModified != null && this.lastModified != null && lastModified != this.lastModified) return false
        return true
    }

    private fun weak(tag: String) = tag.removePrefix("W/").trim()
}

/**
 * Parçaların ilerlemesi; duraklatıp sürdürmek için saklanır. Parçanın sonu, yavaş kalan bir parçanın kalanı boşa
 * çıkan bir bağlantıyla paylaşılırken ([trySplit]) öne çekilebilir; bu yüzden yazma ve bölme aynı kilitle yapılır.
 */
class SegmentProgress(initial: Segment) {
    val index: Int = initial.index
    val start: Long = initial.start
    private val endRef = AtomicLong(initial.end)
    val done = AtomicLong(0)

    /** Bölme ile yazmanın çakışmaması için. */
    internal val lock = Any()

    val end: Long get() = endRef.get()
    val segment: Segment get() = Segment(index, start, end)
    val complete: Boolean get() = end >= 0 && done.get() >= end - start + 1

    /** Kalan bayt; boyut bilinmiyorsa -1. */
    val remaining: Long get() = if (end < 0) -1 else (end - start + 1 - done.get()).coerceAtLeast(0)

    /**
     * Kalan kısmı ikiye böler: bu parça ilk yarıda biter, ikinci yarı yeni parça olarak döner (IDM'nin "dinamik
     * bölme"si). Kalan [minBytes]'tan azsa bölünmez.
     */
    fun trySplit(newIndex: Int, minBytes: Long): SegmentProgress? = synchronized(lock) {
        val end = endRef.get()
        if (end < 0) return null
        val position = start + done.get()
        val left = end - position + 1
        if (left < minBytes) return null
        val middle = position + left / 2
        endRef.set(middle - 1)
        SegmentProgress(Segment(newIndex, middle, end))
    }
}

/**
 * Çok bağlantılı (IDM benzeri) indirici. Sunucu aralık isteklerini (Range) destekliyorsa dosya parçalara
 * bölünür ve her parça ayrı bağlantıdan, dosyadaki kendi yerine yazılır; kopan bağlantı kaldığı bayttan
 * yeniden denenir. Desteklemiyorsa tek bağlantıyla indirilir.
 *
 * İstekler tarayıcı motorunun ağ katmanından ([Client]) geçer: site çerezleri ve tarayıcı VPN'i geçerlidir.
 */
class SegmentedDownloader(
    private val client: Client,
    private val retries: Int = 5,
    private val stats: TransferStats = TransferStats(),
    /** Ötekiler ilerlerken bu kadar susan bağlantı yenilenir. */
    private val silentMs: Long = ConnectionWatch.SILENT_MS,
) {
    suspend fun probe(url: String, context: RequestContext): Probe = withContext(Dispatchers.IO) {
        val response = fetch(url, context, range = "bytes=0-0")
        response.use {
            if (it.status !in 200..299) throw HttpStatusException(it.status)
            val headers = it.headers
            val contentRange = headers["Content-Range"]
            val total = when {
                it.status == 206 && contentRange != null -> contentRange.substringAfter('/').trim().toLongOrNull() ?: -1
                else -> headers["Content-Length"]?.toLongOrNull() ?: -1
            }
            Probe(
                total = total,
                rangesSupported = it.status == 206 && total > 0,
                mime = headers["Content-Type"],
                fileName = DownloadNames.fromContentDisposition(headers["Content-Disposition"]),
                finalUrl = it.url.ifBlank { url },
                etag = headers["ETag"],
                lastModified = headers["Last-Modified"],
            )
        }
    }

    /**
     * [parts] parçalarını eşzamanlı indirir. [onBytes] her yazılan bayt miktarını bildirir.
     * Durdurulursa (iptal) parçaların ilerlemesi [parts] içinde kalır ve aynı listeyle sürdürülebilir.
     *
     * [dynamic] açıksa (sunucu parçalı indirmeyi destekliyorsa) sırada parça kalmayınca boşa çıkan bağlantı, en çok
     * kalanı olan parçanın kalanını ikiye böler ve ikinci yarıyı alır; yeni parça [onNewPart] ile bildirilir (sürdürmek
     * için saklanmalı). Böylece dosyanın sonu tek bir yavaş bağlantıyı beklemez.
     *
     * Tek bir bağlantının sorunu indirmeyi durdurmaz: takılan bağlantı yenilenir ([ConnectionWatch]), sunucunun geri
     * çevirdiği bağlantı işini ötekilere bırakır ([Crew]).
     */
    suspend fun download(
        url: String,
        context: RequestContext,
        parts: List<SegmentProgress>,
        sink: DownloadSink,
        /** Aynı anda açık bağlantı sayısı; parçalar bundan fazlaysa biten bağlantı sıradaki parçayı alır. */
        parallel: Int = parts.size,
        dynamic: Boolean = false,
        onNewPart: (SegmentProgress) -> Unit = {},
        onBytes: (Long) -> Unit,
    ) = coroutineScope {
        val all = java.util.concurrent.CopyOnWriteArrayList(parts)
        val pending = java.util.concurrent.ConcurrentLinkedQueue(parts.filterNot { it.complete })
        val canSplit = dynamic && parts.size > 0 && parts.all { it.end >= 0 }
        val nextIndex = java.util.concurrent.atomic.AtomicInteger((parts.maxOfOrNull { it.index } ?: 0) + 1)
        val single = parts.size == 1 && !canSplit
        // Parçalar dosyanın tamamını kapladığından en sondaki parçanın bitişi dosyanın boyutunu verir.
        val total = if (parts.isNotEmpty() && parts.all { it.end >= 0 }) parts.maxOf { it.end } + 1 else -1
        val workers = if (canSplit) parallel.coerceAtLeast(1) else parallel.coerceIn(1, pending.size.coerceAtLeast(1))
        val crew = Crew(workers, stats)
        val watch = ConnectionWatch(stats, workers, silentMs)
        /** Bağlantı başına sıradaki iş: önce bekleyen parça, yoksa en yavaş parçanın kalanından pay. */
        fun next(): SegmentProgress? {
            pending.poll()?.let { return it }
            if (!canSplit) return null
            val victim = all.filterNot { it.complete }.maxByOrNull { it.remaining } ?: return null
            val piece = victim.trySplit(nextIndex.getAndIncrement(), MIN_SPLIT_BYTES) ?: return null
            all += piece
            onNewPart(piece)
            return piece
        }
        val watcher = launch { watch.run() }
        (0 until workers).map {
            async(Dispatchers.IO) {
                var rests = 0
                while (true) {
                    coroutineContext.ensureActive()
                    val part = crew.take(::next) ?: break
                    try {
                        downloadPart(url, context, part, sink, onBytes, single = single, total = total, crew = crew, watch = watch)
                    } catch (e: IOException) {
                        if (!Crew.mayBeLimit(e) || !crew.leave { pending.add(part) }) throw e
                        if (!crew.rest(++rests)) break
                    }
                }
            }
        }.awaitAll()
        watcher.cancel()
        Unit
    }

    private suspend fun downloadPart(
        url: String,
        context: RequestContext,
        part: SegmentProgress,
        sink: DownloadSink,
        onBytes: (Long) -> Unit,
        single: Boolean,
        /** Dosyanın yoklamada bildirilen boyutu; bilinmiyorsa -1. */
        total: Long,
        crew: Crew,
        watch: ConnectionWatch,
    ) {
        var attempt = 0
        var drops = 0
        // İlerleme kaydedildikçe deneme sayacı sıfırlanır: saatlerce süren bir indirmede ara ara kopan bağlantı
        // (ör. Wi-Fi ↔ mobil veri geçişi) toplam deneme hakkını tüketmez.
        var progressMark = part.done.get()
        fun countFailure(): Int {
            val now = part.done.get()
            if (now > progressMark) {
                // Epeyce veri geldikten sonra kopan bağlantı beklemeden yenilenir.
                attempt = if (now - progressMark >= QUICK_RETRY_BYTES) -1 else 0
                progressMark = now
            }
            return ++attempt
        }
        // Başka bağlantılar varken uzun uzun denenmez; iş onlara bırakılabilir.
        fun allowed() = if (crew.alone) retries else minOf(retries, SHARED_RETRIES)
        while (true) {
            coroutineContext.ensureActive()
            val from = part.start + part.done.get()
            val end = part.end
            val knownEnd = end >= 0
            if (knownEnd && from > end) return
            try {
                // Tek parçalı ve boyutu bilinmeyen indirmede baştan başlanır (sunucu aralığı desteklemiyor olabilir).
                val range = when {
                    knownEnd -> "bytes=$from-$end"
                    from > 0 -> "bytes=$from-"
                    else -> null
                }
                watch.connect(part.lock, droppable = knownEnd && drops < ConnectionWatch.MAX_DROPS) { line ->
                    fetch(url, context, range).use { response ->
                        line.attach(response)
                        when {
                            response.status == 206 ->
                                // Yanlış yerden başlayan ya da başka boyutta bir dosyadan gelen parça dosyayı bozar.
                                if (!matchesRange(response.headers["Content-Range"], from, total)) throw RangeNotHonoredException()
                            response.status == 200 && from == 0L -> Unit
                            // Sunucu aralığı yok sayıp tüm dosyayı gönderdiyse ve bu parça baştan başlamıyorsa kullanılamaz.
                            response.status == 200 -> if (single) line.write { part.done.set(0); 0 } else throw RangeNotHonoredException()
                            else -> throw HttpStatusException(response.status)
                        }
                        response.body.useStream { input -> copy(input, part, sink, onBytes, line) }
                    }
                }
                if (!knownEnd || part.complete) return
                // Bağlantı erken kapandı: kaldığı yerden devam.
                throw IOException("Bağlantı erken kapandı")
            } catch (e: CancellationException) {
                throw e
            } catch (e: DroppedException) {
                drops++
                // Hiç yanıt alamayan bağlantı, sunucunun sınırına takılmış olabilir.
                if (!e.received && countFailure() > allowed()) throw e
            } catch (e: HttpStatusException) {
                stats.refused.incrementAndGet()
                // Başka bağlantılar çalışırken gelen ret, büyük olasılıkla bağlantı sayısı sınırıdır.
                if (Crew.refusal(e.status) && !crew.alone) throw e
                // 4xx kalıcıdır (izin yok, bulunamadı); yeniden denemek işe yaramaz. 429 ve 5xx denenir.
                if (e.status in 400..499 && e.status != 429 && e.status != 408) throw e
                if (countFailure() > retries) throw e
                delay(backoff(attempt))
            } catch (e: RangeNotHonoredException) {
                throw e
            } catch (e: IOException) {
                stats.cuts.incrementAndGet()
                if (countFailure() > allowed()) throw e
                delay(backoff(attempt))
            }
        }
    }

    /** Engelleyen kopyalama döngüsü. Duraklatılan ya da bırakılan bağlantı [Line.write] ile artık yazamaz. */
    private fun copy(input: InputStream, part: SegmentProgress, sink: DownloadSink, onBytes: (Long) -> Unit, line: Line) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            // Parçanın sonu bu sırada başka bir bağlantıyla paylaşılmış olabilir: sınır kilit altında okunur ve
            // sınırın ötesi yazılmaz (o baytlar artık diğer bağlantının işi).
            val written = line.write {
                val end = part.end
                val length = if (end >= 0) minOf(read.toLong(), end - part.start + 1 - part.done.get()).toInt() else read
                if (length > 0) {
                    sink.write(part.start + part.done.get(), buffer, length)
                    part.done.addAndGet(length.toLong())
                }
                length.coerceAtLeast(0)
            }
            if (written == 0) return
            onBytes(written.toLong())
        }
    }

    private fun fetch(url: String, context: RequestContext, range: String?): Response {
        val headers = context.headersFor(url)
        range?.let { headers.set("Range", it) }
        // Sıkıştırma kapalı: parça uzunlukları ve dosya konumları bayt bayt doğru olmalı.
        headers.set("Accept-Encoding", "identity")
        val request = Request(
            url = url,
            headers = headers,
            connectTimeout = 20L to TimeUnit.SECONDS,
            readTimeout = 30L to TimeUnit.SECONDS,
            redirect = Request.Redirect.FOLLOW,
            cookiePolicy = context.cookiePolicy,
            private = context.private,
            // Motor "Referer" başlığını yok sayar, sayfa adresini yalnızca bu alandan alır.
            referrerUrl = headers["Referer"],
        )
        return client.fetch(request)
    }

    private fun backoff(attempt: Int): Long = if (attempt <= 0) 0 else (500L shl (attempt - 1).coerceAtMost(5)).coerceAtMost(15_000)

    class HttpStatusException(val status: Int) : IOException("HTTP $status")
    class RangeNotHonoredException : IOException("Sunucu parçalı indirmeyi desteklemiyor")

    internal companion object {
        /** "bytes 100-199/1000" istenen yerden başlıyor ve aynı dosyaya mı ait? Başlık yoksa sunucuya güvenilir. */
        fun matchesRange(header: String?, from: Long, total: Long): Boolean {
            val match = header?.let { Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(it) } ?: return true
            if (match.groupValues[1].toLongOrNull() != from) return false
            val size = match.groupValues[3].toLongOrNull() ?: return true
            return total < 0 || size == total
        }

        private const val BUFFER = 64 * 1024
        private const val QUICK_RETRY_BYTES = 256L * 1024
        private const val SHARED_RETRIES = 2
        /** Kalanı bundan küçük parçalar bölünmez (yeni bağlantının kurulması kazandırdığından pahalıya gelir). */
        private const val MIN_SPLIT_BYTES = 1L * 1024 * 1024
    }
}
