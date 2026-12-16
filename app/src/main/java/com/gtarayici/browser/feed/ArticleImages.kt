package com.gtarayici.browser.feed

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * RSS'inde görsel olmayan haberlerin görselini haber sayfasından bulur (og:image).
 *
 * Veri tasarrufu için sayfanın yalnızca başı okunur ([HEAD_BYTES], çoğu sitede 20–60 KB) ve `</head>` görülünce
 * bağlantı kapatılır. Bulunan (ya da bulunamayan) sonuç haberin adresiyle diske yazılır; aynı habere bir daha
 * istek yapılmaz. Çerez gönderilmez.
 */
class ArticleImages(context: Context, private val client: Client) {
    private val file = File(File(context.filesDir, "feed"), "article-images.json")
    private val known = ConcurrentHashMap<String, String>()
    private val loadLock = Mutex()
    @Volatile private var loaded = false
    @Volatile private var dirty = false
    private val gate = Semaphore(PARALLEL)

    /** Daha önce bulunmuş görsel; bulunamadıysa ya da hiç bakılmadıysa null. */
    fun knownImage(link: String): String? = known[link]?.takeIf { it.isNotEmpty() }

    fun isKnown(link: String): Boolean = known.containsKey(link)

    suspend fun load() {
        if (loaded) return
        loadLock.withLock {
            if (loaded) return
            withContext(Dispatchers.IO) {
                runCatching {
                    val obj = JSONObject(file.readText())
                    obj.keys().forEach { known.putIfAbsent(it, obj.optString(it)) }
                }
            }
            loaded = true
        }
    }

    /**
     * Görseli olmayan haberler için sayfaya bakar; en çok [limit] habere. Bulunanları döndürür (adres → görsel).
     */
    suspend fun resolve(items: List<FeedItem>, limit: Int): Map<String, String> {
        if (limit <= 0) return emptyMap()
        load()
        val todo = items.asSequence().filter { it.image == null && !known.containsKey(it.link) && !it.link.startsWith(GOOGLE_NEWS) }.take(limit).toList()
        if (todo.isEmpty()) return emptyMap()
        val found = withContext(Dispatchers.IO) {
            coroutineScope {
                todo.map { item ->
                    async { gate.withPermit { item.link to lookup(item.link) } }
                }.map { it.await() }
            }
        }
        val result = HashMap<String, String>()
        found.forEach { (link, image) ->
            // null: ağ hatası, sonraki yenilemede yeniden denenir. "": sayfada görsel yok.
            if (image != null) {
                known[link] = image
                dirty = true
                if (image.isNotEmpty()) result[link] = image
            }
        }
        save()
        return result
    }

    private fun lookup(link: String): String? = runCatching {
        val headers = MutableHeaders().apply {
            set("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
        }
        val request = Request(
            url = link,
            headers = headers,
            connectTimeout = 10L to TimeUnit.SECONDS,
            readTimeout = 15L to TimeUnit.SECONDS,
            redirect = Request.Redirect.FOLLOW,
            cookiePolicy = Request.CookiePolicy.OMIT,
        )
        client.fetch(request).use { response ->
            if (response.status !in 200..299) return@runCatching if (response.status in 400..499) "" else null
            val type = response.headers["Content-Type"].orEmpty().lowercase()
            if (type.isNotEmpty() && "html" !in type) return@runCatching ""
            val head = response.body.useStream { stream -> readHead(stream) }
            OgImage.find(head, link).orEmpty()
        }
    }.getOrNull()

    /** Sayfanın başını `</head>` görülene ya da [HEAD_BYTES] dolana kadar okur. */
    private fun readHead(stream: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < HEAD_BYTES) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            // Etiket iki parçanın arasına denk gelebilir; ASCII olduğu için kodlamadan bağımsız aranır.
            if (String(out.toByteArray(), Charsets.ISO_8859_1).let { OgImage.headEnd(it) } >= 0) break
        }
        return FeedParser.decodeHtml(out.toByteArray())
    }

    private suspend fun save() {
        if (!dirty) return
        dirty = false
        withContext(Dispatchers.IO) {
            runCatching {
                // Dosya büyümesin: en çok MAX_ENTRIES kayıt (eklenme sırası korunmaz, rastgele bir kısmı atılır).
                if (known.size > MAX_ENTRIES) known.keys.take(known.size - MAX_ENTRIES).forEach(known::remove)
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(JSONObject(known as Map<*, *>).toString())
                tmp.renameTo(file)
            }
        }
    }

    suspend fun clear() {
        known.clear()
        withContext(Dispatchers.IO) { file.delete() }
    }

    private companion object {
        const val PARALLEL = 3
        const val HEAD_BYTES = 160 * 1024
        const val MAX_ENTRIES = 1500

        // Google Haberler bağlantıları yönlendirme sayfasıdır; görseli Google logosu olur.
        const val GOOGLE_NEWS = "https://news.google.com/"
    }
}
