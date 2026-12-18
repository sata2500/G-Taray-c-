package com.gtarayici.browser.feed

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/** Akıştaki bir haber. [published] milisaniye; tarihi olmayan haberde okunduğu andan biraz eskidir. */
data class FeedItem(
    val sourceId: String,
    val title: String,
    val link: String,
    val summary: String,
    val image: String?,
    val published: Long,
)

/**
 * RSS 2.0, RSS 1.0 (RDF) ve Atom okuyucu. Sunucudan gelen metne güvenmez: DOCTYPE bildirimi atılır, dış varlıklar
 * çözülmez (XXE yok), metin boyutu sınırlıdır. Bozuk akış boş liste döndürür.
 */
object FeedParser {
    const val MAX_ITEMS = 25
    private const val MAX_CHARS = 3_000_000
    private const val SUMMARY_CHARS = 220

    private const val NS_MEDIA = "http://search.yahoo.com/mrss/"
    private const val NS_ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"

    fun parse(bytes: ByteArray, sourceId: String, now: Long = System.currentTimeMillis()): List<FeedItem> {
        val text = decode(bytes).take(MAX_CHARS)
        val clean = text
            .replace(XML_DECL, "")
            .replace(DOCTYPE, "")
            .trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val handler = Handler(sourceId, now)
        val ok = runCatching {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            val reader = factory.newSAXParser().xmlReader
            // Güvenlik ayarları okuyucuya tek tek verilir: Android'in ayrıştırıcısı bazılarını tanımaz, o zaman atlanır.
            listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            ).forEach { (feature, value) -> runCatching { reader.setFeature(feature, value) } }
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            reader.parse(InputSource(StringReader(clean)))
        }.isSuccess
        // Akış ortasında bozulsa da o ana kadar okunan haberler kullanılır.
        return if (ok || handler.items.isNotEmpty()) handler.items.take(MAX_ITEMS) else emptyList()
    }

    /** Baytları XML bildirimindeki kodlamayla (yoksa UTF-8) metne çevirir. */
    internal fun decode(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.ISO_8859_1)
        val name = ENCODING.find(head)?.groupValues?.get(1)
        val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    /** HTML sayfasının baytlarını <meta charset> ile (yoksa UTF-8) metne çevirir. */
    internal fun decodeHtml(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        val name = HTML_CHARSET.find(head)?.groupValues?.get(1)
        val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    private class Handler(val sourceId: String, val now: Long) : DefaultHandler() {
        val items = mutableListOf<FeedItem>()
        private var item: Draft? = null
        private val text = StringBuilder()

        private class Draft {
            var title = ""
            var link = ""
            var atomLink = ""
            var summary = ""
            var content = ""
            var image: String? = null
            var date: Long? = null
        }

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val name = nameOf(localName, qName)
            text.setLength(0)
            if (name == "item" || name == "entry") {
                item = Draft()
                return
            }
            val draft = item ?: return
            when {
                name == "link" && attributes.getValue("href") != null -> {
                    val rel = attributes.getValue("rel")
                    val href = attributes.getValue("href")
                    val type = attributes.getValue("type").orEmpty()
                    when {
                        rel == null || rel == "alternate" -> if (draft.atomLink.isEmpty()) draft.atomLink = href
                        rel == "enclosure" && type.startsWith("image") -> if (draft.image == null) draft.image = href
                    }
                }
                name == "enclosure" -> {
                    val type = attributes.getValue("type").orEmpty()
                    val url = attributes.getValue("url")
                    if (url != null && (type.startsWith("image") || (type.isEmpty() && looksLikeImage(url)))) {
                        if (draft.image == null) draft.image = url
                    }
                }
                (name == "content" || name == "thumbnail") && uri == NS_MEDIA -> {
                    val url = attributes.getValue("url") ?: return
                    val medium = attributes.getValue("medium").orEmpty()
                    val type = attributes.getValue("type").orEmpty()
                    val image = name == "thumbnail" || medium == "image" || type.startsWith("image") ||
                        (medium.isEmpty() && type.isEmpty() && looksLikeImage(url))
                    if (image && draft.image == null) draft.image = url
                }
                name == "image" && uri == NS_ITUNES -> {
                    if (draft.image == null) draft.image = attributes.getValue("href")
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (item != null && text.length < 200_000) text.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = nameOf(localName, qName)
            val draft = item ?: return
            val value = text.toString().trim()
            when (name) {
                "item", "entry" -> {
                    finish(draft)?.let(items::add)
                    item = null
                }
                "title" -> if (draft.title.isEmpty() && uri != NS_MEDIA) draft.title = value
                "link" -> if (value.isNotEmpty() && draft.link.isEmpty()) draft.link = value
                "guid" -> if (draft.link.isEmpty() && value.startsWith("http")) draft.link = value
                "description", "summary" -> if (draft.summary.isEmpty()) draft.summary = value
                "encoded", "content" -> if (draft.content.isEmpty() && uri != NS_MEDIA) draft.content = value
                "pubDate", "date", "published", "updated", "issued" -> if (draft.date == null) draft.date = parseDate(value)
                // Bazı Türkçe akışlar görseli öznitelik yerine metin olarak verir: <image>https://…</image>,
                // <image><url>https://…</url></image>, <ipimage>, <thumbnail> gibi.
                in TEXT_IMAGE_TAGS -> if (draft.image == null && uri != NS_ITUNES && isHttp(value)) draft.image = value
                "url" -> if (draft.image == null && isHttp(value) && looksLikeImage(value)) draft.image = value
            }
            text.setLength(0)
        }

        private fun finish(draft: Draft): FeedItem? {
            val title = Html.toText(draft.title)
            val link = (draft.link.ifEmpty { draft.atomLink }).trim()
            if (title.isEmpty() || !(link.startsWith("https://") || link.startsWith("http://"))) return null
            val body = draft.summary.ifEmpty { draft.content }
            val image = draft.image ?: Html.firstImage(body) ?: Html.firstImage(draft.content)
            return FeedItem(
                sourceId = sourceId,
                title = title,
                link = link,
                summary = Html.toText(body).take(SUMMARY_CHARS).trimEnd(),
                image = image?.let { absoluteUrl(Html.decodeEntities(it.trim()), link) },
                published = draft.date?.takeIf { it <= now + 60 * 60_000L } ?: (now - UNDATED_AGE_MS),
            )
        }

        override fun error(e: org.xml.sax.SAXParseException) = Unit
    }

    private fun nameOf(localName: String?, qName: String?): String =
        localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty().substringAfter(':')

    private fun isHttp(value: String): Boolean = value.startsWith("https://") || value.startsWith("http://") || value.startsWith("//")

    /**
     * Görsel adresini tam adrese çevirir: "//cdn…" https olur, "/resim.jpg" haberin adresine göre çözülür.
     * http(s) dışındaki adresler (data:, javascript:) atılır.
     */
    internal fun absoluteUrl(url: String, base: String): String? {
        val value = url.replace(" ", "%20")
        val resolved = when {
            value.startsWith("https://") || value.startsWith("http://") -> value
            value.startsWith("//") -> "https:$value"
            value.isEmpty() || value.contains(':') && !value.startsWith("/") -> return null
            else -> runCatching { java.net.URI(base).resolve(value).toString() }.getOrNull()
        }
        return resolved?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    private fun looksLikeImage(url: String): Boolean =
        url.substringBefore('?').lowercase().let { u -> IMAGE_EXT.any { u.endsWith(it) } }

    /** RFC 822 (RSS) ve ISO 8601 (Atom, dc:date) tarihleri. Çözülemezse null. */
    internal fun parseDate(value: String): Long? {
        val v = value.trim().replace(Regex("\\s+"), " ")
        if (v.isEmpty()) return null
        // Haftanın günü atılır: bazı akışlar yanlış gün yazar, tarih yine de doğrudur.
        val rfc = v.replace(WEEKDAY, "")
        runCatching { return ZonedDateTime.parse(rfc, RFC822).toInstant().toEpochMilli() }
        runCatching { return OffsetDateTime.parse(v).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(v).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        for (pattern in RFC822_PATTERNS) {
            runCatching {
                val format = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                return format.parse(rfc)?.time
            }
        }
        return null
    }

    private val WEEKDAY = Regex("^[A-Za-z]{3,9},\\s*")
    private val RFC822: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm[:ss] [XX][zzz]", Locale.US)
    private val RFC822_PATTERNS = listOf(
        "d MMM yyyy HH:mm:ss Z",
        "d MMM yyyy HH:mm:ss zzz",
        "d MMM yyyy HH:mm Z",
        "d MMM yyyy HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
    )

    private const val UNDATED_AGE_MS = 12 * 60 * 60_000L
    private val TEXT_IMAGE_TAGS = setOf("image", "img", "thumbnail", "thumb", "picture", "ipimage", "featuredImage", "featured_image", "resim")
    private val IMAGE_EXT = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif")
    private val XML_DECL = Regex("^\\uFEFF?\\s*<\\?xml[^>]*\\?>")
    private val DOCTYPE = Regex("<!DOCTYPE(?:[^\\[>]|\\[[^\\]]*\\])*>", RegexOption.IGNORE_CASE)
    private val HTML_CHARSET = Regex("""(?i)<meta[^>]+charset\s*=\s*["']?([A-Za-z0-9._-]+)""")
    private val ENCODING = Regex("""encoding\s*=\s*["']([A-Za-z0-9._-]+)["']""")
}

/** Haber özetlerindeki HTML'i düz metne çeviren küçük yardımcı (Android'e bağlı değil; birim testinde çalışır). */
internal object Html {
    private val TAG = Regex("<[^>]*>")
    private val BLOCK = Regex("(?i)<(br|/p|/div|/li)[^>]*>")
    private val SCRIPT = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val IMG_TAG = Regex("""(?i)<img\b[^>]*>""")
    private val ATTR = Regex("""(?i)\b([a-z-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "ndash" to "–", "mdash" to "—",
    )

    fun toText(html: String): String {
        if (html.isEmpty()) return ""
        // Bazı akışlar HTML'i iki kez kaçırır (&lt;p&gt;): gerçek etiket yoksa önce çözülür, sonra etiketler atılır.
        val once = if (!html.contains('<') && html.contains("&lt;")) decodeEntities(html) else html
        val stripped = once.replace(SCRIPT, " ").replace(BLOCK, " ").replace(TAG, " ")
        return decodeEntities(stripped).replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Metindeki ilk gerçek görsel. Tembel yüklenen görsellerde asıl adres data-src gibi özniteliklerdedir; src ise
     * çoğu zaman data: yer tutucusudur. 1×1 izleme pikselleri atlanır.
     */
    fun firstImage(html: String): String? {
        if (html.isEmpty()) return null
        val once = if (!html.contains('<') && html.contains("&lt;")) decodeEntities(html) else html
        for (tag in IMG_TAG.findAll(once)) {
            val attrs = ATTR.findAll(tag.value).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
            if (attrs["width"] == "1" || attrs["height"] == "1") continue
            val candidates = listOfNotNull(
                attrs["data-src"], attrs["data-original"], attrs["data-lazy-src"], attrs["src"],
                attrs["srcset"]?.substringBefore(',')?.trim()?.substringBefore(' '),
                attrs["data-srcset"]?.substringBefore(',')?.trim()?.substringBefore(' '),
            )
            candidates.firstOrNull { it.isNotBlank() && !it.startsWith("data:") }?.let { return it }
        }
        return null
    }

    fun decodeEntities(text: String): String = text.replace(ENTITY) { match ->
        val key = match.groupValues[1]
        when {
            key.startsWith("#x") || key.startsWith("#X") -> key.substring(2).toIntOrNull(16)?.let(::codePoint)
            key.startsWith("#") -> key.substring(1).toIntOrNull()?.let(::codePoint)
            else -> NAMED[key]
        } ?: match.value
    }

    private fun codePoint(cp: Int): String? = if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null
}
