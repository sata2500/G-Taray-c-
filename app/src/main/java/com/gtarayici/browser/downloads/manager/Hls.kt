package com.gtarayici.browser.downloads.manager

import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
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
class HlsDownloader(private val client: Client) {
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
        runCatching {
            val (body, base) = text(url, context)
            if (DashParser.looksLike(body)) {
                val manifest = DashParser.parse(body, base)
                val choices = manifest.choices()
                return@runCatching Qualities(
                    choices.takeIf { it.size > 1 }.orEmpty(), manifest.seconds,
                    live = manifest.live, protected = manifest.protectedOnly,
                )
            }
            when (val playlist = HlsParser.parse(body, base)) {
                is HlsPlaylist.Media -> Qualities(emptyList(), playlist.duration, live = playlist.live, protected = playlist.unsupportedEncryption != null)
                is HlsPlaylist.Master -> {
                    val choices = HlsParser.choices(playlist)
                    val smallest = choices.lastOrNull()?.let { variant ->
                        runCatching { playlist(variant.url, context) as? HlsPlaylist.Media }.getOrNull()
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
                    return@withContext Resolved(current, playlist, audio, chosen)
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
        val single = media.segments.singleOrNull()?.takeIf { media.whole } ?: return media
        val probe = SegmentedDownloader(client).probe(single.url, context)
        if (!probe.rangesSupported) return media
        val parts = (0 until probe.total step PIECE_BYTES).mapIndexed { i, start ->
            HlsSegment(single.url, i.toLong(), null, ByteRange(start, minOf(PIECE_BYTES, probe.total - start)))
        }
        return media.copy(segments = parts, whole = false)
    }

    private fun checkPlayable(playlist: HlsPlaylist.Media) {
        if (playlist.live) throw UnsupportedStreamException(UnsupportedStreamException.Reason.LIVE)
        if (playlist.unsupportedEncryption != null) throw UnsupportedStreamException(UnsupportedStreamException.Reason.ENCRYPTED)
        if (playlist.segments.isEmpty()) throw IOException("Akışta parça yok")
    }

    /**
     * Parçaları [parallel] adet eşzamanlı indirir ve sırayla [output]'a yazar. [onSegment] tamamlanan parça
     * sayısını ve o ana kadar yazılan baytı bildirir. [from]: daha önce yazılmış parça sayısı ([already] bayt); indirme
     * oradan sürer.
     */
    suspend fun download(
        media: HlsPlaylist.Media,
        context: RequestContext,
        output: OutputStream,
        parallel: Int = 6,
        from: Int = 0,
        already: Long = 0,
        onSegment: (done: Int, bytes: Long) -> Unit,
    ) = coroutineScope {
        val keys = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        var written = already
        val segments = media.segments
        // Sürdürülürken önceki parçanın başlatma bölümü zaten dosyadadır.
        var init: HlsInit? = if (from > 0) segments[from - 1].init else null
        // Aralık desteklemeyen sunucudaki tek büyük dosya belleğe alınmaz, doğrudan diske akar.
        segments.singleOrNull()?.takeIf { it.range == null && it.key == null && it.init == null }?.let { only ->
            withContext(Dispatchers.IO) { copy(only.url, context, output) { onSegment(0, it) } }.also { onSegment(1, it) }
            return@coroutineScope
        }
        // Kayan pencere: bir parça yavaş inerken diğer bağlantılar boş beklemez; yine de en fazla [parallel] parça
        // bellekte durur ve dosyaya sırayla yazılır.
        val running = ArrayDeque<kotlinx.coroutines.Deferred<ByteArray>>()
        var next = from
        fun startNext() {
            val segment = segments.getOrNull(next++) ?: return
            running += async(Dispatchers.IO) {
                val data = withRetry { bytes(segment.url, context, segment.range) }
                val key = segment.key ?: return@async data
                val secret = keys[key.uri] ?: withRetry { bytes(key.uri, context) }.also { keys[key.uri] = it }
                decrypt(data, secret, key.iv ?: sequenceIv(segment.sequence))
            }
        }
        repeat(parallel.coerceAtLeast(1)) { startNext() }
        for (index in from until segments.size) {
            val segment = segments[index]
            val wanted = segment.init
            if (wanted != null && wanted != init) {
                val data = withRetry { bytes(wanted.url, context, wanted.range) }
                output.write(data)
                written += data.size
                init = wanted
            }
            val data = running.removeFirst().await()
            startNext()
            output.write(data)
            written += data.size
            onSegment(index + 1, written)
        }
        output.flush()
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

    private fun <T> fetch(url: String, context: RequestContext, range: ByteRange?, use: (mozilla.components.concept.fetch.Response) -> T): T {
        val headers = context.headersFor(url, script = true)
        range?.let {
            headers.set("Range", it.header)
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
