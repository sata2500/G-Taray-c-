package com.gtarayici.browser.downloads.manager

import com.gtarayici.browser.catching
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request

/** HLS (.m3u8) oynatma listesinin çözümlenmiş hali. */
sealed interface HlsPlaylist {
    /** Birden çok kalite: her biri ayrı bir medya listesi. [audio]: ses grubu → ayrı ses listeleri. */
    data class Master(val variants: List<Variant>, val audio: Map<String, List<Rendition>> = emptyMap()) : HlsPlaylist

    data class Media(
        val segments: List<HlsSegment>,
        /** fMP4 akışlarında parçalardan önce yazılan başlatma parçası. */
        val initUrl: String?,
        val initRange: ByteRange? = null,
        val live: Boolean,
        /** Desteklenmeyen şifreleme (ör. SAMPLE-AES, DRM) varsa yöntemin adı. */
        val unsupportedEncryption: String?,
        /** Parçaların toplam süresi (saniye); listede yazmıyorsa 0. */
        val duration: Double = 0.0,
        /** Tek parça hâlinde duran dosya (DASH SegmentBase): indirmeden önce aralıklara bölünür. */
        val whole: Boolean = false,
    ) : HlsPlaylist

    /** [audioGroup]: görüntünün sesi ayrı bir listedeyse o ses grubunun adı. */
    data class Variant(val url: String, val bandwidth: Long, val resolution: String?, val audioGroup: String? = null) {
        /** "1280x720" → 720 */
        val height: Int? get() = resolution?.substringAfter('x', "")?.toIntOrNull()

        /** Bant genişliği ve süreye göre yaklaşık dosya boyutu; bilinmiyorsa null. */
        fun estimatedBytes(seconds: Double): Long? =
            if (bandwidth > 0 && seconds > 0) (bandwidth / 8.0 * seconds).toLong() else null
    }

    /** Ayrı ses listesi (#EXT-X-MEDIA TYPE=AUDIO). */
    data class Rendition(val url: String, val default: Boolean, val language: String?)
}

/** Dosyanın bir bölümü: [offset] baytından başlayan [length] bayt. */
data class ByteRange(val offset: Long, val length: Long) {
    val header: String get() = "bytes=$offset-${offset + length - 1}"
}

data class HlsSegment(
    val url: String,
    val sequence: Long,
    val key: HlsKey?,
    val range: ByteRange? = null,
    /** fMP4: bu parçanın başlatma bölümü. Akışın ortasında (ör. araya giren bölümde) değişebilir. */
    val init: HlsInit? = null,
)

/** fMP4 başlatma bölümü (#EXT-X-MAP). */
data class HlsInit(val url: String, val range: ByteRange? = null)

data class HlsKey(val uri: String, val iv: ByteArray?) {
    override fun equals(other: Any?) = other is HlsKey && other.uri == uri && other.iv.contentEquals(iv)
    override fun hashCode() = uri.hashCode()
}

object HlsParser {
    fun parse(text: String, baseUrl: String): HlsPlaylist {
        val lines = text.lines().map(String::trim).filter { it.isNotEmpty() }
        require(lines.firstOrNull()?.startsWith("#EXTM3U") == true) { "Geçerli bir HLS oynatma listesi değil" }
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val variants = mutableListOf<HlsPlaylist.Variant>()
            val audio = LinkedHashMap<String, MutableList<HlsPlaylist.Rendition>>()
            lines.forEachIndexed { i, line ->
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val attrs = attributes(line.substringAfter(':'))
                    val uri = lines.getOrNull(i + 1)?.takeUnless { it.startsWith("#") } ?: return@forEachIndexed
                    variants += HlsPlaylist.Variant(
                        resolve(baseUrl, uri),
                        attrs["BANDWIDTH"]?.toLongOrNull() ?: 0,
                        attrs["RESOLUTION"],
                        attrs["AUDIO"],
                    )
                } else if (line.startsWith("#EXT-X-MEDIA:")) {
                    val attrs = attributes(line.substringAfter(':'))
                    val uri = attrs["URI"]
                    val group = attrs["GROUP-ID"]
                    // URI'siz ses kaydı: ses zaten görüntüyle aynı listede.
                    if (attrs["TYPE"] == "AUDIO" && uri != null && group != null) {
                        audio.getOrPut(group) { mutableListOf() } +=
                            HlsPlaylist.Rendition(resolve(baseUrl, uri), attrs["DEFAULT"] == "YES", attrs["LANGUAGE"])
                    }
                }
            }
            return HlsPlaylist.Master(variants, audio)
        }
        var sequence = lines.firstOrNull { it.startsWith("#EXT-X-MEDIA-SEQUENCE") }?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0
        var key: HlsKey? = null
        var unsupported: String? = null
        var init: String? = null
        var initRange: ByteRange? = null
        val segments = mutableListOf<HlsSegment>()
        // #EXT-X-BYTERANGE: sıradaki parça, dosyanın bir bölümü. Başlangıç verilmezse önceki bölümün bittiği yerden.
        var pendingRange: Pair<Long, Long?>? = null
        var nextOffset = 0L
        var lastRangeUrl: String? = null
        var duration = 0.0
        for (line in lines) {
            when {
                line.startsWith("#EXTINF:") -> duration += line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-BYTERANGE:") -> pendingRange = parseRange(line.substringAfter(':'))
                line.startsWith("#EXT-X-KEY") -> {
                    val attrs = attributes(line.substringAfter(':'))
                    // Anahtarı bir DRM sistemi veriyorsa (Widevine, FairPlay…) akış korumalıdır.
                    val format = attrs["KEYFORMAT"]
                    if (attrs["METHOD"] != "NONE" && format != null && format != "identity") unsupported = format
                    key = when (val method = attrs["METHOD"]?.uppercase()) {
                        null, "NONE" -> null
                        "AES-128" -> HlsKey(resolve(baseUrl, attrs["URI"] ?: ""), attrs["IV"]?.let(::hex))
                        else -> { unsupported = method; null }
                    }
                }
                line.startsWith("#EXT-X-MAP") -> {
                    val attrs = attributes(line.substringAfter(':'))
                    attrs["URI"]?.let { init = resolve(baseUrl, it) }
                    initRange = attrs["BYTERANGE"]?.let(::parseRange)?.let { (length, offset) -> ByteRange(offset ?: 0, length) }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val url = resolve(baseUrl, line)
                    val range = pendingRange?.let { (length, offset) ->
                        val start = offset ?: if (url == lastRangeUrl) nextOffset else 0L
                        nextOffset = start + length
                        lastRangeUrl = url
                        ByteRange(start, length)
                    }
                    pendingRange = null
                    segments += HlsSegment(url, sequence++, key, range, init?.let { HlsInit(it, initRange) })
                }
            }
        }
        return HlsPlaylist.Media(
            segments,
            segments.firstOrNull()?.init?.url ?: init,
            if (segments.isNotEmpty()) segments.first().init?.range else initRange,
            live = lines.none { it.startsWith("#EXT-X-ENDLIST") },
            unsupportedEncryption = unsupported,
            duration = duration,
        )
    }

    /** "uzunluk[@başlangıç]" → (uzunluk, başlangıç). */
    private fun parseRange(text: String): Pair<Long, Long?>? {
        val length = text.substringBefore('@').trim().toLongOrNull() ?: return null
        return length to text.substringAfter('@', "").trim().toLongOrNull()
    }

    /** Seçilen kalitenin ayrı ses listesi (varsayılan olan, yoksa ilki); ses görüntüyle birlikteyse null. */
    fun audioFor(master: HlsPlaylist.Master, variant: HlsPlaylist.Variant): HlsPlaylist.Rendition? {
        val group = master.audio[variant.audioGroup ?: return null] ?: return null
        return group.firstOrNull { it.default } ?: group.firstOrNull()
    }

    /** Seçim için kaliteler, yüksekten düşüğe. Aynı çözünürlüğün birden çok sürümünden (ör. yedek sunucu) en iyisi kalır. */
    fun choices(master: HlsPlaylist.Master): List<HlsPlaylist.Variant> = master.variants
        .sortedByDescending { it.bandwidth }
        .distinctBy { it.resolution ?: it.bandwidth }
        .sortedWith(compareByDescending<HlsPlaylist.Variant> { it.height ?: 0 }.thenByDescending { it.bandwidth })

    /** En yüksek kalite (bant genişliğine, eşitse çözünürlüğe göre). */
    fun best(master: HlsPlaylist.Master): HlsPlaylist.Variant? = master.variants.maxWithOrNull(
        compareBy<HlsPlaylist.Variant> { it.bandwidth }.thenBy { variant ->
            variant.resolution?.split('x')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 }?.let { it[0] * it[1] } ?: 0
        },
    )

    internal fun attributes(text: String): Map<String, String> =
        Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""").findAll(text).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    internal fun resolve(base: String, relative: String): String =
        runCatching { URI(base).resolve(relative.replace(" ", "%20")).toString() }.getOrDefault(relative)

    private fun hex(value: String): ByteArray {
        val clean = value.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

/** HLS ve DASH akışını tek dosyaya indirir (.ts veya fMP4 ise .mp4). Akışın türü adresten değil, içeriğinden anlaşılır. */
class HlsDownloader(
    private val client: Client,
    private val stats: TransferStats = TransferStats(),
    /** Ötekiler ilerlerken bu kadar susan bağlantı yenilenir. */
    private val silentMs: Long = ConnectionWatch.SILENT_MS,
) {
    /** Çözümlenmiş akış: görüntü listesi ve (ses ayrı bir listedeyse) ses listesi. */
    data class Resolved(
        val url: String,
        val media: HlsPlaylist.Media,
        val audio: HlsPlaylist.Media? = null,
        /** Seçilen kalite (tek kaliteli akışta null); adresi değişen akış yenilenince aynı kalite bununla bulunur. */
        val variant: HlsPlaylist.Variant? = null,
        /** İzler WebM (VP9/Opus) mi? */
        val webm: Boolean = false,
    )

    /** Akışın sunduğu kaliteler ve süresi (saniye). Tek kalite varsa liste boştur. */
    data class Qualities(
        val variants: List<HlsPlaylist.Variant>,
        val seconds: Double,
        /** Bu akışın alt listeleri (kaliteler, sesler); sayfada ayrı ayrı görülmüşlerse yinelenen kayıtlardır. */
        val children: Set<String> = emptySet(),
        val live: Boolean = false,
        val protected: Boolean = false,
    )

    /** İndirmeden önce kalite seçtirmek için; akış okunamazsa null. */
    suspend fun qualities(url: String, context: RequestContext): Qualities? = withContext(Dispatchers.IO) {
        catching {
            val (body, base) = text(url, context)
            if (DashParser.looksLike(body)) {
                val manifest = DashParser.parse(body, base)
                val choices = manifest.choices()
                return@catching Qualities(
                    choices.takeIf { it.size > 1 }.orEmpty(), manifest.seconds,
                    live = manifest.live, protected = manifest.protectedOnly,
                )
            }
            when (val playlist = HlsParser.parse(body, base)) {
                is HlsPlaylist.Media -> Qualities(emptyList(), playlist.duration, live = playlist.live, protected = playlist.unsupportedEncryption != null)
                is HlsPlaylist.Master -> {
                    val choices = HlsParser.choices(playlist)
                    val smallest = choices.lastOrNull()?.let { variant ->
                        catching { playlist(variant.url, context) as? HlsPlaylist.Media }.getOrNull()
                    }
                    Qualities(
                        choices.takeIf { it.size > 1 }.orEmpty(), smallest?.duration ?: 0.0,
                        children = (playlist.variants.map { it.url } + playlist.audio.values.flatten().map { it.url }).toSet(),
                        live = smallest?.live == true, protected = smallest?.unsupportedEncryption != null,
                    )
                }
            }
        }.getOrNull()
    }

    /**
     * Medya listesini bulur ve gerekirse kaliteyi (ve onun ayrı ses listesini) seçer: [wanted] kullanıcının seçtiği
     * kalitenin adresi; adres değiştiyse aynı yükseklikteki ([wantedHeight]) kalite, o da yoksa en yüksek kalite.
     */
    suspend fun resolve(url: String, context: RequestContext, wanted: String? = null, wantedHeight: Int? = null): Resolved = withContext(Dispatchers.IO) {
        var current = url
        var audioUrl: String? = null
        var chosen: HlsPlaylist.Variant? = null
        repeat(3) {
            val (body, base) = text(current, context)
            if (DashParser.looksLike(body)) return@withContext resolveDash(DashParser.parse(body, base), current, context, wanted, wantedHeight)
            when (val playlist = HlsParser.parse(body, base)) {
                is HlsPlaylist.Master -> {
                    val best = pick(HlsParser.choices(playlist), playlist.variants, wanted, wantedHeight)
                        ?: HlsParser.best(playlist) ?: throw IOException("Akışta oynatılabilir kalite yok")
                    chosen = best
                    current = best.url
                    audioUrl = HlsParser.audioFor(playlist, best)?.url
                }
                is HlsPlaylist.Media -> {
                    checkPlayable(playlist)
                    // Ses ayrı bir listedeyse alınması şarttır: alınamıyorsa sessiz bir video yerine hata verilir.
                    val audio = audioUrl?.takeIf { it != current }?.let { address ->
                        (playlist(address, context) as? HlsPlaylist.Media)?.also(::checkPlayable)
                    }
                    return@withContext Resolved(current, split(playlist), audio?.let(::split), chosen)
                }
            }
        }
        throw IOException("Akış çözümlenemedi")
    }

    private fun pick(choices: List<HlsPlaylist.Variant>, all: List<HlsPlaylist.Variant>, wanted: String?, height: Int?): HlsPlaylist.Variant? {
        if (wanted == null && height == null) return null
        return all.firstOrNull { it.url == wanted }
            ?: all.firstOrNull { wanted != null && it.url.substringBefore('?') == wanted.substringBefore('?') }
            ?: choices.firstOrNull { height != null && it.height == height }
    }

    private suspend fun resolveDash(manifest: DashManifest, url: String, context: RequestContext, wanted: String?, height: Int?): Resolved {
        if (manifest.live) throw UnsupportedStreamException(UnsupportedStreamException.Reason.LIVE)
        if (manifest.protectedOnly) throw UnsupportedStreamException(UnsupportedStreamException.Reason.ENCRYPTED)
        val choices = manifest.choices()
        val variant = pick(choices, choices, wanted, height) ?: choices.firstOrNull()
        val video = manifest.video.firstOrNull { it.variant == variant }
        val audio = manifest.audioFor(video)
        val main = video ?: audio ?: throw IOException("Akışta oynatılabilir kalite yok")
        return Resolved(
            url, expand(main.media, context), audio.takeIf { video != null }?.let { expand(it.media, context) },
            variant, webm = main.mime.endsWith("webm"),
        )
    }

    /** Tek dosya hâlindeki izi, kopunca baştan başlamasın ve hızlı insin diye aralıklara böler. */
    private suspend fun expand(media: HlsPlaylist.Media, context: RequestContext): HlsPlaylist.Media {
        val single = media.segments.singleOrNull()?.takeIf { media.whole } ?: return split(media)
        val probe = SegmentedDownloader(client).probe(single.url, context)
        if (!probe.rangesSupported) return media
        val parts = (0 until probe.total step PIECE_BYTES).mapIndexed { i, start ->
            HlsSegment(single.url, i.toLong(), null, ByteRange(start, minOf(PIECE_BYTES, probe.total - start)))
        }
        return media.copy(segments = parts, whole = false)
    }

    /**
     * Dosyanın bir aralığı olan büyük parçaları bölümlere ayırır; yoksa 4 büyük parçalı yayında bağlantıların yalnızca
     * 4'ü çalışır. Şifreli parça bütün hâlinde çözüldüğünden bölünmez.
     */
    private fun split(media: HlsPlaylist.Media): HlsPlaylist.Media {
        fun large(segment: HlsSegment) = segment.key == null && (segment.range?.length ?: 0) > PIECE_BYTES * 3 / 2
        if (media.segments.none(::large)) return media
        return media.copy(
            segments = media.segments.flatMap { segment ->
                val range = segment.range
                if (range == null || !large(segment)) return@flatMap listOf(segment)
                (0 until range.length step PIECE_BYTES).map { at ->
                    segment.copy(range = ByteRange(range.offset + at, minOf(PIECE_BYTES, range.length - at)))
                }
            },
        )
    }

    private fun checkPlayable(playlist: HlsPlaylist.Media) {
        if (playlist.live) throw UnsupportedStreamException(UnsupportedStreamException.Reason.LIVE)
        if (playlist.unsupportedEncryption != null) throw UnsupportedStreamException(UnsupportedStreamException.Reason.ENCRYPTED)
        if (playlist.segments.isEmpty()) throw IOException("Akışta parça yok")
    }

    /**
     * Parçaları [parallel] adet eşzamanlı indirir ve sırayla [output]'a yazar. [onSegment] tamamlanan parça
     * sayısını ve o ana kadar yazılan baytı bildirir. [from]: daha önce yazılmış parça sayısı ([already] bayt); indirme
     * oradan sürer. [onLive]: henüz tamamlanmamış parçalarla birlikte inen bayt (hız göstergesi için).
     *
     * Yavaş ya da kopan bir parça ötekileri bekletmez: bağlantılar sıradaki parçalarla sürer (belleğe sığdığı kadar),
     * takılan parça kaldığı bayttan yeni bir bağlantıyla tamamlanır.
     */
    suspend fun download(
        media: HlsPlaylist.Media,
        context: RequestContext,
        output: OutputStream,
        parallel: Int = 6,
        from: Int = 0,
        already: Long = 0,
        onLive: (Long) -> Unit = {},
        onSegment: (done: Int, bytes: Long) -> Unit,
    ) = coroutineScope {
        val keys = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        var written = already
        val segments = media.segments
        // Sürdürülürken önceki parçanın başlatma bölümü zaten dosyadadır.
        var init: HlsInit? = if (from > 0) segments[from - 1].init else null
        // Aralık desteklemeyen sunucudaki tek büyük dosya belleğe alınmaz, doğrudan diske akar.
        segments.singleOrNull()?.takeIf { it.range == null && it.key == null && it.init == null }?.let { only ->
            withContext(Dispatchers.IO) { copy(only.url, context, output) { onSegment(0, it); onLive(it) } }.also { onSegment(1, it) }
            return@coroutineScope
        }
        val workers = parallel.coerceAtLeast(1)
        val crew = Crew(workers, stats)
        val watch = ConnectionWatch(stats, workers, silentMs)
        val results = java.util.concurrent.ConcurrentHashMap<Int, CompletableDeferred<Fetched>>()
        fun result(index: Int) = results.getOrPut(index) { CompletableDeferred() }
        /** Bellekteki bayt: inmekte olan ve sırasını bekleyen parçalar. */
        val held = AtomicLong()
        val saved = AtomicLong(already)
        val live = { delta: Long -> onLive(saved.get() + held.addAndGet(delta)) }
        val budget = (Runtime.getRuntime().maxMemory() / 12).coerceIn(MIN_BUFFER, MAX_BUFFER)
        // Aşağıdakiler [Crew.lock] altında değişir.
        val returned = java.util.TreeSet<Int>()
        var next = from
        var head = from
        var stop = segments.size
        /** Bekleyen bağlantılar için "durum değişti" işareti. */
        val signal = MutableStateFlow(0)
        fun take(): Int? {
            returned.pollFirst()?.let { if (it < stop) return it }
            if (next >= stop) return null
            return if (next < head + workers || next < head + workers * WINDOW && held.get() < budget) next++ else WAIT
        }
        val watcher = launch { watch.run() }
        repeat(workers) {
            launch(Dispatchers.IO) {
                var rests = 0
                while (true) {
                    val seen = signal.value
                    val index = crew.take(::take) ?: break
                    if (index == WAIT) {
                        signal.first { it != seen }
                        continue
                    }
                    try {
                        val segment = segments[index]
                        val data = piece(segment, context, crew, watch, live)
                        val clear = segment.key?.let { key ->
                            val secret = keys[key.uri] ?: withRetry { bytes(key.uri, context) }.also { keys[key.uri] = it }
                            decrypt(data, secret, key.iv ?: sequenceIv(segment.sequence))
                        }
                        result(index).complete(Fetched(clear ?: data, data.size.toLong()))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val left = Crew.mayBeLimit(e) && crew.leave { returned += index }
                        if (!left) {
                            // Hata sırası gelince bildirilir: önceki parçalar tamamlanıp dosyaya yazılır.
                            synchronized(crew.lock) { stop = minOf(stop, index) }
                            result(index).completeExceptionally(e)
                        }
                        signal.update { it + 1 }
                        if (left && !crew.rest(++rests)) break
                    }
                }
            }
        }
        for (index in from until segments.size) {
            val segment = segments[index]
            val wanted = segment.init
            if (wanted != null && wanted != init) {
                val data = withRetry { bytes(wanted.url, context, wanted.range) }
                output.write(data)
                written += data.size
                init = wanted
            }
            val fetched = result(index).await()
            results.remove(index)
            output.write(fetched.data)
            written += fetched.data.size
            saved.set(written)
            held.addAndGet(-fetched.received)
            synchronized(crew.lock) { head = index + 1 }
            signal.update { it + 1 }
            onSegment(index + 1, written)
        }
        watcher.cancel()
        output.flush()
    }

    private class Fetched(val data: ByteArray, val received: Long)

    /** Yarım parçanın elde olan kısmı. */
    private class Partial {
        val data = java.io.ByteArrayOutputStream()
        /** Sunucu kaldığı bayttan sürdürmeyi destekliyor. */
        @Volatile var resumable = false
        @Volatile var etag: String? = null
        @Volatile var total = -1L
        @Volatile var full = false
        val size: Int get() = data.size()
    }

    private suspend fun piece(segment: HlsSegment, context: RequestContext, crew: Crew, watch: ConnectionWatch, live: (Long) -> Unit): ByteArray {
        val partial = Partial()
        var attempt = 0
        var drops = 0
        var mark = 0
        fun reset() {
            live(-partial.size.toLong())
            partial.data.reset()
        }
        fun countFailure(): Int {
            if (partial.size > mark) {
                attempt = if (partial.size - mark >= QUICK_RETRY_BYTES) -1 else 0
                mark = partial.size
            }
            return ++attempt
        }
        fun allowed() = if (crew.alone) RETRIES else SHARED_RETRIES
        var done = false
        try {
            while (true) {
                try {
                    watch.connect(partial, droppable = drops < ConnectionWatch.MAX_DROPS) { line -> receive(segment, context, partial, line, ::reset, live) }
                    done = true
                    return partial.data.toByteArray().let { data ->
                        val range = segment.range
                        // Sunucu aralığı yok sayıp dosyanın tamamını gönderdi: istenen bölüm kesilip alınır.
                        if (range == null || !partial.full) return@let data
                        live(range.length - data.size)
                        data.copyOfRange(range.offset.toInt(), (range.offset + range.length).toInt())
                    }
                } catch (e: DroppedException) {
                    drops++
                    if (!e.received && countFailure() > allowed()) throw e
                } catch (e: SegmentedDownloader.HttpStatusException) {
                    stats.refused.incrementAndGet()
                    // Başka bağlantılar çalışırken gelen ret, büyük olasılıkla bağlantı sayısı sınırıdır.
                    if (Crew.refusal(e.status) && !crew.alone) throw e
                    // 403/404 gibi kalıcı hatalar yeniden denemekle düzelmez.
                    if (e.status in 400..499 && e.status != 408 && e.status != 429) throw e
                    if (countFailure() > allowed()) throw e
                    delay(RETRY_DELAY_MS * attempt.coerceAtLeast(0))
                } catch (e: IOException) {
                    stats.cuts.incrementAndGet()
                    if (countFailure() > allowed()) throw e
                    delay(RETRY_DELAY_MS * attempt.coerceAtLeast(0))
                }
            }
        } finally {
            if (!done) synchronized(partial) { reset() }
        }
    }

    /** Parçayı (varsa kalanını) [partial]'a okur; eksik kalırsa hata verir. */
    private fun receive(segment: HlsSegment, context: RequestContext, partial: Partial, line: Line, reset: () -> Unit, live: (Long) -> Unit) {
        val range = segment.range
        val from = synchronized(partial) {
            // Tamamı gelen dosyanın yarım kalanı aralığa çevrilemez; sürdürülemeyen parça baştan istenir.
            if (partial.size > 0 && (!partial.resumable || partial.full)) line.write { reset(); partial.full = false; 0 }
            partial.size.toLong()
        }
        val start = (range?.offset ?: 0) + from
        val header = when {
            range != null -> ByteRange(start, range.length - from).header
            from > 0 -> "bytes=$start-"
            else -> null
        }
        request(segment.url, context, header) { response ->
            line.attach(response)
            val headers = response.headers
            val plain = headers["Content-Encoding"].isNullOrBlank()
            val partialReply = response.status == 206 && header != null
            val size = headers["Content-Range"]?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1
            line.write {
                val changed = from > 0 && (partial.etag != null && headers["ETag"] != null && partial.etag != headers["ETag"])
                if (partialReply && (changed || !SegmentedDownloader.matchesRange(headers["Content-Range"], start, partial.total))) {
                    reset()
                    partial.resumable = false
                    partial.total = -1
                    partial.etag = null
                    throw IOException("Parçanın devamı alınamadı")
                }
                if (!partialReply && from > 0) reset()
                partial.full = !partialReply && range != null
                partial.resumable = plain && (partialReply || headers["Accept-Ranges"]?.contains("bytes", ignoreCase = true) == true)
                partial.etag = headers["ETag"]
                partial.total = if (partialReply) size else headers["Content-Length"]?.trim()?.toLongOrNull()?.takeIf { plain } ?: -1
                0
            }
            var got = 0L
            response.body.useStream { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    line.write {
                        partial.data.write(buffer, 0, read)
                        live(read.toLong())
                        read
                    }
                    got += read
                }
            }
            // Bağlantı erken kapandıysa eksik parça dosyaya yazılmaz, kalanı istenir.
            val expected = headers["Content-Length"]?.trim()?.toLongOrNull()
            if (expected != null && plain && got < expected) throw IOException("Bağlantı erken kapandı")
            if (range != null) line.write {
                val enough = if (partial.full) partial.size >= range.offset + range.length else partial.size.toLong() == range.length
                if (!enough) {
                    if (partial.size > range.length) reset()
                    throw IOException("Parça eksik geldi")
                }
                0
            }
        }
    }

    private suspend fun <T> withRetry(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: IOException) {
                // 403/404 gibi kalıcı hatalar yeniden denemekle düzelmez; boşuna beklemeden hemen bildirilir.
                if (e is SegmentedDownloader.HttpStatusException && e.status in 400..499 && e.status != 408 && e.status != 429) throw e
                if (++attempt > 4) throw e
                kotlinx.coroutines.delay(400L * attempt)
            }
        }
    }

    private fun decrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun sequenceIv(sequence: Long): ByteArray = ByteArray(16).also { iv ->
        for (i in 0 until 8) iv[15 - i] = (sequence shr (8 * i)).toByte()
    }

    private suspend fun playlist(url: String, context: RequestContext): HlsPlaylist = text(url, context).let { (body, base) -> HlsParser.parse(body, base) }

    /** Listenin metni ve yönlendirmelerden sonraki adresi (göreli parça adresleri buna göredir). */
    private suspend fun text(url: String, context: RequestContext): Pair<String, String> = withRetry {
        fetch(url, context, null) { response ->
            val body = response.body.useStream { String(it.readBytes()) }.removePrefix("\uFEFF").trimStart()
            if (body.startsWith("<!doctype html", ignoreCase = true) || body.startsWith("<html", ignoreCase = true)) throw PageInsteadOfFileException()
            body to response.url.ifBlank { url }
        }
    }

    private fun bytes(url: String, context: RequestContext, range: ByteRange? = null): ByteArray = fetch(url, context, range) { response ->
        val data = response.body.useStream { it.readBytes() }
        // Bağlantı erken kapandıysa eksik parça dosyaya yazılmaz, yeniden istenir.
        val expected = response.headers["Content-Length"]?.trim()?.toLongOrNull()
        if (expected != null && response.headers["Content-Encoding"].isNullOrBlank() && data.size < expected) throw IOException("Bağlantı erken kapandı")
        when {
            range == null || data.size.toLong() == range.length -> data
            // Sunucu aralığı yok sayıp dosyanın tamamını gönderdi: istenen bölüm kesilip alınır.
            response.status == 200 && data.size >= range.offset + range.length ->
                data.copyOfRange(range.offset.toInt(), (range.offset + range.length).toInt())
            else -> throw IOException("Parça eksik geldi")
        }
    }

    /** Yanıtı doğrudan [output]'a yazar; yazılan baytı döndürür. */
    private suspend fun copy(url: String, context: RequestContext, output: OutputStream, onBytes: (Long) -> Unit): Long {
        val work = kotlin.coroutines.coroutineContext
        return fetch(url, context, null) { response ->
            var total = 0L
            response.body.useStream { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    work.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    total += read
                    onBytes(total)
                }
            }
            val expected = response.headers["Content-Length"]?.trim()?.toLongOrNull()
            if (expected != null && response.headers["Content-Encoding"].isNullOrBlank() && total < expected) throw IOException("Bağlantı erken kapandı")
            total
        }
    }

    private fun <T> fetch(url: String, context: RequestContext, range: ByteRange?, use: (mozilla.components.concept.fetch.Response) -> T): T =
        request(url, context, range?.header, use)

    private fun <T> request(url: String, context: RequestContext, range: String?, use: (mozilla.components.concept.fetch.Response) -> T): T {
        val headers = context.headersFor(url, script = true)
        range?.let {
            headers.set("Range", it)
            // Aralıklar dosyanın ham baytlarıdır; sıkıştırılmış yanıt istenmez.
            headers.set("Accept-Encoding", "identity")
        }
        val response = client.fetch(
            Request(
                url = url,
                headers = headers,
                connectTimeout = 20L to TimeUnit.SECONDS,
                readTimeout = 30L to TimeUnit.SECONDS,
                cookiePolicy = context.cookiePolicy,
                private = context.private,
                // Motor "Referer" başlığını yok sayar, sayfa adresini yalnızca bu alandan alır.
                referrerUrl = headers["Referer"],
            ),
        )
        return response.use {
            if (it.status !in 200..299) throw SegmentedDownloader.HttpStatusException(it.status)
            use(it)
        }
    }

    private companion object {
        const val PIECE_BYTES = 2L * 1024 * 1024
        const val WAIT = -1
        /** Baştaki parça beklenirken en çok bağlantı sayısının bu katı kadar parça ileri gidilir. */
        const val WINDOW = 4
        const val MIN_BUFFER = 16L * 1024 * 1024
        const val MAX_BUFFER = 48L * 1024 * 1024
        const val RETRIES = 4
        const val SHARED_RETRIES = 2
        const val RETRY_DELAY_MS = 400L
        const val QUICK_RETRY_BYTES = 256 * 1024
    }
}

/** "https://ornek.com/yol" → "https://ornek.com". */
internal fun originOf(url: String): String? = runCatching {
    val uri = URI(url)
    val port = if (uri.port > 0) ":${uri.port}" else ""
    if (uri.scheme == null || uri.host == null) null else "${uri.scheme}://${uri.host}$port"
}.getOrNull()

/** İndirilemeyen akış: canlı yayın veya DRM/özel şifreleme. */
class UnsupportedStreamException(val reason: Reason) : IOException(reason.name) {
    enum class Reason { LIVE, ENCRYPTED }
}
