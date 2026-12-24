package com.gtarayici.browser.player

import com.gtarayici.browser.downloads.manager.RequestContext
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response

/**
 * Bir adresi istenen konumdan okur. İstekler tarayıcının kendi ağından (site çerezleri, VPN) ve sayfanın oynatıcısının
 * başlıklarıyla gider; çerez ve yetki yalnızca ait olduğu siteye verilir (bkz. [RequestContext.headersFor]).
 *
 * [chunked]: tek dosyalık videolarda dosya parça parça istenir; duraklatılınca açık kalan bağlantı belleği doldurmaz.
 */
class RangeReader(
    private val client: Client,
    private val context: RequestContext,
    private val userAgentFor: ((String) -> String)?,
    private val chunked: Boolean,
) {
    class StatusException(val status: Int, val headers: Map<String, List<String>>) : IOException("HTTP $status")

    private var url = ""
    private var extra: Map<String, String> = emptyMap()
    private var response: Response? = null
    private var stream: InputStream? = null
    private var position = 0L
    private var chunkRead = 0L

    /** Okunacak son konum (dahil değil); bilinmiyorsa [UNKNOWN]. */
    private var end = UNKNOWN

    /** Yönlendirmelerden sonraki adres. */
    var finalUrl: String? = null
        private set
    var headers: Map<String, List<String>> = emptyMap()
        private set

    /** Okunacak bayt sayısını döndürür; bilinmiyorsa [UNKNOWN]. */
    fun open(url: String, position: Long, length: Long, extra: Map<String, String> = emptyMap()): Long {
        this.url = url
        this.extra = extra
        this.position = position
        end = if (length != UNKNOWN) position + length else UNKNOWN
        request()
        return if (end == UNKNOWN) UNKNOWN else end - position
    }

    /** [position]'dan başlayan (sıradaki) bağlantıyı açar. */
    private fun request() {
        val sent = context.headersFor(url, script = !chunked)
        userAgentFor?.let { sent.set("User-Agent", it(url)) }
        extra.forEach { (name, value) -> sent.set(name, value) }
        val last = when {
            chunked && end != UNKNOWN -> minOf(position + CHUNK, end) - 1
            chunked -> position + CHUNK - 1
            end != UNKNOWN -> end - 1
            else -> null
        }
        if (position > 0 || last != null) sent.set("Range", "bytes=$position-${last ?: ""}")
        val answer = client.fetch(
            Request(
                url = url,
                headers = sent,
                connectTimeout = 15L to TimeUnit.SECONDS,
                readTimeout = 20L to TimeUnit.SECONDS,
                redirect = Request.Redirect.FOLLOW,
                cookiePolicy = context.cookiePolicy,
                private = context.private,
                referrerUrl = sent["Referer"],
            ),
        )
        headers = answer.headers.groupBy({ it.name }, { it.value })
        if (answer.status !in 200..299) {
            answer.close()
            throw StatusException(answer.status, headers)
        }
        response = answer
        finalUrl = answer.url
        val body = answer.body.rawStream()
        stream = body
        if (answer.status == 206) {
            totalOf(answer.headers["Content-Range"])?.let { total -> end = if (end == UNKNOWN) total else minOf(end, total) }
        } else {
            // Sunucu aralığı yok saydı: dosya baştan geliyor, istenen yere kadar atlanır.
            val length = answer.headers["Content-Length"]?.toLongOrNull()?.takeIf { answer.headers["Content-Encoding"] == null }
            if (end == UNKNOWN && length != null) end = length
            skip(body, position)
        }
    }

    /** Okunan bayt sayısı; dosya bittiyse -1. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (end != UNKNOWN && position >= end) return -1
            val wanted = if (end == UNKNOWN) length else minOf(length.toLong(), end - position).toInt()
            val n = stream?.read(buffer, offset, wanted) ?: -1
            if (n > 0) {
                position += n
                chunkRead += n
                return n
            }
            // Parça bitti; dosyanın sonu değilse sıradaki parça istenir. Boş gelen parça yeniden istenmez.
            if (!chunked || response?.status != 206 || chunkRead == 0L || end == UNKNOWN) {
                // Bağlantı erken koptu: dosya bitmiş sanılmasın, oynatıcı yeniden denesin.
                if (end != UNKNOWN && position < end) throw IOException("Bağlantı erken kapandı")
                return -1
            }
            close()
            request()
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        val scratch = ByteArray(16 * 1024)
        while (left > 0) {
            val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (n < 0) throw IOException("Konum dosyanın dışında")
            left -= n
        }
    }

    fun close() {
        chunkRead = 0
        val open = response
        response = null
        stream = null
        runCatching { open?.close() }
    }

    internal companion object {
        /** ExoPlayer'ın C.LENGTH_UNSET değeriyle aynı. */
        const val UNKNOWN = -1L
        const val CHUNK = 6L * 1024 * 1024

        /** "bytes 0-99/1234" → 1234; bilinmiyorsa null. */
        fun totalOf(header: String?): Long? = header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()
    }
}

/**
 * Yanıtın ham akışı. Mozilla'nın sınıfı akışı yalnızca bir blok içinde verir ve blok bitince kapatır; oynatıcı ise akışı
 * parça parça, sonradan okur. Alan adına değil türüne bakılır (sürüm yükseltmede RangeReaderTest denetler).
 */
internal fun Response.Body.rawStream(): InputStream {
    val field = Response.Body::class.java.declaredFields.first { InputStream::class.java.isAssignableFrom(it.type) }
    field.isAccessible = true
    return field.get(this) as InputStream
}
