package com.gtarayici.browser.downloads.manager

import java.io.ByteArrayInputStream
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil
import org.w3c.dom.Element

/** DASH akışındaki bir iz (belli kalitede görüntü ya da ses). */
data class DashTrack(
    val variant: HlsPlaylist.Variant,
    val mime: String,
    val codecs: String,
    val language: String?,
    val main: Boolean,
    val protected: Boolean,
    val media: HlsPlaylist.Media,
)

/** Çözümlenmiş DASH bildirimi (.mpd). */
data class DashManifest(val live: Boolean, val seconds: Double, val video: List<DashTrack>, val audio: List<DashTrack>) {
    /** Akışta yalnızca korumalı (DRM) izler mi var? Korumalı akış indirilmez. */
    val protectedOnly: Boolean get() {
        val main = video.ifEmpty { audio }
        return main.isNotEmpty() && main.all { it.protected } || video.isNotEmpty() && audio.isNotEmpty() && audio.all { it.protected }
    }

    /** Seçim için kaliteler, yüksekten düşüğe. Aynı yükseklikte telefonların en sorunsuz oynattığı H.264 öne alınır. */
    fun choices(): List<HlsPlaylist.Variant> = video.filterNot { it.protected }
        .sortedWith(
            compareByDescending<DashTrack> { it.variant.height ?: 0 }
                .thenByDescending { it.codecs.startsWith("avc") }
                .thenByDescending { it.variant.bandwidth },
        )
        .map { it.variant }
        .distinctBy { it.height ?: it.bandwidth }

    /** [video] ile aynı dosyaya konabilecek en iyi ses: önce aynı kap (MP4/WebM), ana ses, ilk dil, yüksek bit hızı. */
    fun audioFor(video: DashTrack?): DashTrack? {
        val clear = audio.filterNot { it.protected }
        val language = (clear.firstOrNull { it.main } ?: clear.firstOrNull())?.language
        return clear.maxWithOrNull(
            compareBy<DashTrack> { video == null || it.mime.substringAfter('/') == video.mime.substringAfter('/') }
                // Dolby gibi sesler birleştirilen dosyada desteklenmez.
                .thenBy { it.codecs.isEmpty() || it.codecs.startsWith("mp4a") || it.codecs.startsWith("opus") || it.codecs.startsWith("vorbis") }
                .thenBy { it.language == language }
                .thenBy { it.main }
                .thenBy { it.variant.bandwidth },
        )
    }
}

/**
 * MPEG-DASH bildirimini ([DashManifest]) HLS ile aynı parça listelerine çevirir; indirme, sürdürme ve birleştirme ortaktır.
 * SegmentTemplate (süre veya zaman çizelgesi), SegmentList ve tek dosyalık (SegmentBase) izler desteklenir.
 */
object DashParser {
    fun looksLike(text: String): Boolean = Regex("<(\\w+:)?MPD[\\s>]").containsMatchIn(text.take(4_000))

    fun parse(text: String, baseUrl: String): DashManifest {
        // Bildirimde DTD bulunmaz; varlık genişletme saldırılarına kapı açmamak için reddedilir.
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) throw IOException("Geçersiz DASH bildirimi")
        val root = runCatching {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(ByteArrayInputStream(text.toByteArray())).documentElement
        }.getOrElse { throw IOException("Geçersiz DASH bildirimi", it) }
        val live = root.getAttribute("type") == "dynamic"
        val total = seconds(root.getAttribute("mediaPresentationDuration"))
        val periods = root.children("Period")
        val rootBase = base(baseUrl, root)
        val tracks = mutableListOf<List<Pair<Boolean, DashTrack>>>()
        periods.forEachIndexed { index, period ->
            val start = seconds(period.getAttribute("start"))
            val next = periods.getOrNull(index + 1)?.getAttribute("start")?.let(::seconds) ?: 0.0
            val length = seconds(period.getAttribute("duration")).takeIf { it > 0 }
                ?: (next - start).takeIf { it > 0 } ?: (total - start).coerceAtLeast(0.0)
            if (!live) tracks += tracksOf(period, base(rootBase, period), length)
        }
        val merged = tracks.firstOrNull().orEmpty().map { (video, first) ->
            // Çok bölümlü akış (ör. araya giren reklam): her bölümde aynı iz, yoksa en yakın kalite art arda eklenir.
            val rest = tracks.drop(1).mapNotNull { period ->
                val same = period.filter { it.first == video && it.second.mime == first.mime }.map { it.second }
                same.firstOrNull { it.variant.url == first.variant.url }
                    ?: same.minByOrNull { kotlin.math.abs(it.variant.bandwidth - first.variant.bandwidth) }
            }
            val all = listOf(first) + rest
            video to first.copy(
                protected = all.any { it.protected },
                media = if (rest.isEmpty()) first.media else first.media.copy(
                    segments = all.flatMap { it.media.segments },
                    duration = all.sumOf { it.media.duration },
                    whole = false,
                ),
            )
        }
        return DashManifest(
            live, total.takeIf { it > 0 } ?: merged.maxOfOrNull { it.second.media.duration } ?: 0.0,
            merged.filter { it.first }.map { it.second }, merged.filterNot { it.first }.map { it.second },
        )
    }

    private fun tracksOf(period: Element, periodBase: String, length: Double): List<Pair<Boolean, DashTrack>> =
        period.children("AdaptationSet").flatMapIndexed { setIndex, set ->
            val setBase = base(periodBase, set)
            set.children("Representation").mapIndexedNotNull { repIndex, rep ->
                fun attr(name: String) = rep.getAttribute(name).ifEmpty { set.getAttribute(name) }
                val mime = attr("mimeType").ifEmpty { set.children("ContentComponent").firstOrNull()?.getAttribute("contentType")?.let { "$it/mp4" }.orEmpty() }
                val type = set.getAttribute("contentType").ifEmpty { mime.substringBefore('/') }
                if (type != "video" && type != "audio") return@mapIndexedNotNull null
                val id = rep.getAttribute("id").ifEmpty { "$setIndex-$repIndex" }
                val bandwidth = rep.getAttribute("bandwidth").toLongOrNull() ?: 0
                val height = attr("height").toIntOrNull()
                val media = segments(listOf(period, set, rep), base(setBase, rep), id, bandwidth, length) ?: return@mapIndexedNotNull null
                (type == "video") to DashTrack(
                    HlsPlaylist.Variant("dash:$id", bandwidth, height?.let { "${attr("width").ifEmpty { "0" }}x$it" }),
                    mime = mime.ifEmpty { "$type/mp4" },
                    codecs = attr("codecs"),
                    language = set.getAttribute("lang").ifEmpty { null },
                    main = set.children("Role").any { it.getAttribute("value") == "main" },
                    protected = set.children("ContentProtection").isNotEmpty() || rep.children("ContentProtection").isNotEmpty(),
                    media = media,
                )
            }
        }

    /** [levels]: Period, AdaptationSet, Representation; alttaki tanım üsttekinin üstüne yazılır. */
    private fun segments(levels: List<Element>, base: String, id: String, bandwidth: Long, length: Double): HlsPlaylist.Media? {
        val templates = levels.mapNotNull { it.children("SegmentTemplate").firstOrNull() }
        if (templates.isNotEmpty()) return template(templates, base, id, bandwidth, length)
        val lists = levels.mapNotNull { it.children("SegmentList").firstOrNull() }
        if (lists.isNotEmpty()) {
            val urls = lists.last().children("SegmentURL")
            val init = lists.asReversed().firstNotNullOfOrNull { it.children("Initialization").firstOrNull() }?.let { e ->
                HlsInit(e.getAttribute("sourceURL").let { if (it.isEmpty()) base else HlsParser.resolve(base, it) }, range(e.getAttribute("range")))
            }
            val segments = urls.mapIndexed { i, e ->
                HlsSegment(e.getAttribute("media").let { if (it.isEmpty()) base else HlsParser.resolve(base, it) }, i.toLong(), null, range(e.getAttribute("mediaRange")), init)
            }
            return if (segments.isEmpty()) null else HlsPlaylist.Media(segments, init?.url, init?.range, false, null, length)
        }
        // Tek dosya: başlatma bölümü ve parçalar dosyanın içindedir, dosya olduğu gibi alınır.
        val own = levels.last().children("BaseURL").isNotEmpty() || levels.any { it.children("SegmentBase").isNotEmpty() }
        return if (own) HlsPlaylist.Media(listOf(HlsSegment(base, 0, null)), null, null, false, null, length, whole = true) else null
    }

    private fun template(levels: List<Element>, base: String, id: String, bandwidth: Long, length: Double): HlsPlaylist.Media? {
        fun attr(name: String): String = levels.asReversed().firstNotNullOfOrNull { it.getAttribute(name).ifEmpty { null } }.orEmpty()
        val pattern = attr("media").ifEmpty { return null }
        val scale = attr("timescale").toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
        val first = attr("startNumber").toLongOrNull() ?: 1
        val offset = attr("presentationTimeOffset").toLongOrNull() ?: 0
        fun url(text: String, number: Long, time: Long) = HlsParser.resolve(base, fill(text, id, bandwidth, number, time))
        val init = attr("initialization").ifEmpty { null }?.let { HlsInit(url(it, first, 0)) }
        val times = mutableListOf<Long>()
        val timeline = levels.asReversed().firstNotNullOfOrNull { it.children("SegmentTimeline").firstOrNull() }
        var seconds = length
        if (timeline != null) {
            var at = 0L
            val entries = timeline.children("S")
            entries.forEachIndexed { i, s ->
                s.getAttribute("t").toLongOrNull()?.let { at = it }
                val duration = s.getAttribute("d").toLongOrNull()?.takeIf { it > 0 } ?: return@forEachIndexed
                // r=-1: bir sonraki kayda ya da bölümün sonuna kadar yinelenir.
                val repeat = (s.getAttribute("r").toLongOrNull() ?: 0).let { r ->
                    if (r >= 0) return@let r
                    val until = entries.getOrNull(i + 1)?.getAttribute("t")?.toLongOrNull() ?: (offset + (length * scale).toLong())
                    ceil((until - at).toDouble() / duration).toLong() - 1
                }
                for (n in 0..repeat) {
                    if (times.size >= MAX_SEGMENTS) throw IOException("DASH bildirimi çok uzun")
                    times += at
                    at += duration
                }
            }
            if (seconds <= 0 && times.isNotEmpty()) seconds = (at - times.first()) / scale
        } else {
            val duration = attr("duration").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
            // Süre tam bölünüyorsa kayan nokta hatası sonda olmayan bir parça üretmesin.
            val count = ceil(length * scale / duration - 1e-6).toLong()
            if (count > MAX_SEGMENTS) throw IOException("DASH bildirimi çok uzun")
            for (n in 0 until count) times += offset + (n * duration).toLong()
        }
        if (times.isEmpty()) return null
        val segments = times.mapIndexed { i, time -> HlsSegment(url(pattern, first + i, time), first + i, null, null, init) }
        return HlsPlaylist.Media(segments, init?.url, null, false, null, seconds)
    }

    /** "$Number%05d$" gibi yer tutucuları doldurur. */
    internal fun fill(text: String, id: String, bandwidth: Long, number: Long, time: Long): String =
        Regex("""\$(RepresentationID|Number|Time|Bandwidth|)(?:%0(\d+)d)?\$""").replace(text) { match ->
            val width = match.groupValues[2].toIntOrNull() ?: 0
            when (match.groupValues[1]) {
                "RepresentationID" -> id
                "Number" -> number.toString().padStart(width, '0')
                "Time" -> time.toString().padStart(width, '0')
                "Bandwidth" -> bandwidth.toString().padStart(width, '0')
                else -> "$"
            }
        }

    /** "PT1H2M3.5S" → saniye; yoksa 0. */
    internal fun seconds(text: String): Double {
        val match = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?)?""").matchEntire(text.trim()) ?: return 0.0
        val (d, h, m, s) = match.destructured
        return (d.toDoubleOrNull() ?: 0.0) * 86_400 + (h.toDoubleOrNull() ?: 0.0) * 3_600 + (m.toDoubleOrNull() ?: 0.0) * 60 + (s.toDoubleOrNull() ?: 0.0)
    }

    private fun range(text: String): ByteRange? {
        val from = text.substringBefore('-').toLongOrNull() ?: return null
        val to = text.substringAfter('-').toLongOrNull() ?: return null
        return ByteRange(from, to - from + 1)
    }

    private fun base(parent: String, element: Element): String =
        element.children("BaseURL").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { HlsParser.resolve(parent, it) } ?: parent

    private fun Element.children(name: String): List<Element> = buildList {
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.takeIf { it.localName == name || it.tagName == name }?.let(::add)
    }

    private const val MAX_SEGMENTS = 100_000
}
