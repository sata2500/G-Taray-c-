package com.gtarayici.browser.reflex

import android.content.Context
import android.os.SystemClock
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.isSuccess
import org.json.JSONObject

/** Listelerin okunması ve eşleşme kuralları (saf, test edilebilir). */
object DangerRules {
    /**
     * Herkesin kendi sayfasını açabildiği barındırma adresleri ve çok büyük siteler. Listeye yanlışlıkla girseler bile
     * bütünü engellenmez; altındaki tek tek sayfalar (kotu.web.app) yine engellenir.
     */
    private val NEVER_WHOLE = setOf(
        "web.app", "firebaseapp.com", "r2.dev", "weebly.com", "vercel.app", "pages.dev", "workers.dev", "github.io", "gitbook.io",
        "netlify.app", "blogspot.com", "blogspot.com.tr", "wordpress.com", "wixsite.com", "wixstudio.com", "webflow.io", "framer.app",
        "amazonaws.com", "cloudfront.net", "azurewebsites.net", "windows.net", "duckdns.org", "trycloudflare.com", "ngrok.io",
        "github.com", "githubusercontent.com", "gitlab.com", "dropbox.com", "discordapp.com", "sourceforge.net", "mediafire.com",
        "t.co", "t.me", "bit.ly", "tinyurl.com", "archive.org", "live.com", "office.com", "sharepoint.com", "onedrive.com",
        "cloudflare.com", "wikipedia.org", "yandex.com", "yandex.com.tr", "yahoo.com", "bing.com", "reddit.com", "pinterest.com",
    ) + LinkRisk.BRANDS + LinkRisk.TURKISH_BRANDS

    private val HOST = Regex("[a-z0-9_-]{1,63}(\\.[a-z0-9_-]{1,63})+")

    fun clean(host: String): String? = host.trim().lowercase().trimEnd('.').removePrefix("www.").takeIf { it.length <= 253 && HOST.matches(it) && it !in NEVER_WHOLE }

    /** Her satırda bir alan adı; "#" ile başlayanlar açıklamadır. */
    fun hosts(text: Sequence<String>): Sequence<String> = text.filterNot { it.startsWith("#") }.mapNotNull(::clean)

    /** Siber Güvenlik Başkanlığı'nın yanıtı: kayıt numarası → alan adı ya da IP adresi (tek sayfayı gösteren adresler alınmaz). */
    fun official(json: String): List<Pair<Long, String>> {
        val models = JSONObject(json).optJSONArray("models") ?: return emptyList()
        return (0 until models.length()).mapNotNull { i ->
            val item = models.optJSONObject(i) ?: return@mapNotNull null
            if (item.optString("type") !in setOf("domain", "ip")) return@mapNotNull null
            clean(item.optString("url"))?.let { item.optLong("id") to it }
        }
    }

    /** Adın kendisi ve üst adları: "a.b.kotu.net" → a.b.kotu.net, b.kotu.net, kotu.net. */
    fun candidates(host: String): List<String> {
        val name = clean(host) ?: return emptyList()
        val parts = name.split('.')
        if (parts.all { it.toIntOrNull() != null }) return listOf(name)
        return (0..parts.size - 2).map { parts.drop(it).joinToString(".") }.filterNot { it in NEVER_WHOLE }
    }

    fun hash(host: String): Long = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(host.toByteArray())).getLong()

    fun contains(size: Int, at: (Int) -> Long, value: Long): Boolean {
        var low = 0
        var high = size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val found = at(middle)
            if (found == value) return true
            if (found < value) low = middle + 1 else high = middle - 1
        }
        return false
    }
}

/**
 * Bilinen oltalama ve zararlı yazılım siteleri. Google'ın listesinin yanında, Türkiye'deki sahte siteleri dakikalar
 * içinde yayımlayan Siber Güvenlik Başkanlığı (USOM) ile açık kaynaklı iki liste telefona indirilir.
 *
 * Denetim bütünüyle telefondadır: gezilen adres hiçbir yere sorulmaz. Liste, sıralı özetler halinde dosyadan okunur;
 * bellekte yer tutmaz.
 */
class DangerList(
    context: Context,
    private val scope: CoroutineScope,
    private val client: () -> Client,
    private val enabled: () -> Boolean,
) {
    data class State(val count: Int = 0, val updatedAt: Long = 0, val updating: Boolean = false, val failed: Boolean = false)

    private val dir = File(context.filesDir, "tehlikeli").apply { mkdirs() }
    private val packed = File(dir, "liste.bin")
    private val officialFile = File(dir, "resmi.txt")
    private val prefs = context.getSharedPreferences("gtarayici_danger", Context.MODE_PRIVATE)
    private val lock = Mutex()

    @Volatile private var table: ByteBuffer? = null
    private val _state = MutableStateFlow(State(updatedAt = prefs.getLong(UPDATED, 0)))
    val state: StateFlow<State> = _state.asStateFlow()

    /** Dosyayı açar ve günde bir yeniler. */
    fun start() {
        scope.launch(Dispatchers.IO) {
            open()
            while (true) {
                val age = System.currentTimeMillis() - prefs.getLong(UPDATED, 0)
                if (enabled() && age !in 0 until DAY) update()
                delay(CHECK_EVERY)
            }
        }
    }

    fun contains(host: String): Boolean {
        val buffer = table ?: return false
        val size = buffer.capacity() / 8
        return DangerRules.candidates(host).any { DangerRules.contains(size, { i -> buffer.getLong(i * 8) }, DangerRules.hash(it)) }
    }

    /** Listeleri yeniler; bir kaynağa ulaşılamazsa o kaynağın önceki hali kalır. */
    suspend fun update(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val started = SystemClock.elapsedRealtime()
            _state.value = _state.value.copy(updating = true, failed = false)
            var fresh = 0
            for ((name, url) in LISTS) {
                runCatching {
                    val text = fetch(url)
                    // Hata sayfası ya da boşalmış bir liste öncekinin üstüne yazılmaz.
                    check(DangerRules.hosts(text.lineSequence()).take(MIN_ENTRIES).count() == MIN_ENTRIES) { "liste eksik" }
                    replace(File(dir, name)) { it.writeText(text) }
                }.onSuccess { fresh++ }.onFailure { Diagnostics.log("$name yenilenemedi (${it.javaClass.simpleName})", "tehlikeli site") }
            }
            runCatching { updateOfficial() }.onSuccess { fresh++ }
                .onFailure { Diagnostics.log("resmi liste yenilenemedi (${it.javaClass.simpleName})", "tehlikeli site") }
            if (fresh > 0) {
                runCatching { pack() }
                // Kaynakların biri bile eksikse yarını beklemeden birkaç saat sonra yeniden denenir.
                val now = System.currentTimeMillis()
                prefs.edit().putLong(UPDATED, if (fresh == LISTS.size + 1) now else now - DAY + CHECK_EVERY).apply()
            }
            open()
            _state.value = State(table?.let { it.capacity() / 8 } ?: 0, prefs.getLong(UPDATED, 0), failed = fresh == 0)
            Diagnostics.log("${_state.value.count} adres, $fresh kaynak, ${SystemClock.elapsedRealtime() - started} ms", "tehlikeli site")
            fresh > 0
        }
    }

    /** Resmi liste en yeniden eskiye gelir: ilk seferde son haftalar, sonra yalnızca yeni kayıtlar alınır. */
    private suspend fun updateOfficial() {
        val known = if (officialFile.exists()) officialFile.readLines() else emptyList()
        val lastId = known.firstOrNull()?.substringBefore(' ')?.toLongOrNull() ?: 0
        val added = LinkedHashMap<String, Long>()
        val size = if (lastId == 0L) FIRST_PAGE else NEXT_PAGE
        for (page in 0 until PAGES) {
            if (page > 0) delay(PAGE_PAUSE)
            val rows = runCatching { DangerRules.official(fetch("$OFFICIAL?per-page=$size&page=${page + 1}")) }.getOrElse { if (added.isEmpty()) throw it else break }
            rows.filter { it.first > lastId }.forEach { (id, host) -> added.putIfAbsent(host, id) }
            if (rows.isEmpty() || rows.any { it.first <= lastId }) break
        }
        if (added.isEmpty()) return
        val lines = (added.map { "${it.value} ${it.key}" } + known).take(MAX_OFFICIAL)
        replace(officialFile) { it.writeText(lines.joinToString("\n")) }
    }

    private fun pack() {
        val hashes = HashSet<Long>()
        LISTS.keys.map { File(dir, it) }.filter(File::exists).forEach { file ->
            file.useLines { lines -> DangerRules.hosts(lines).forEach { hashes += DangerRules.hash(it) } }
        }
        if (officialFile.exists()) officialFile.useLines { lines ->
            lines.forEach { line -> DangerRules.clean(line.substringAfter(' '))?.let { hashes += DangerRules.hash(it) } }
        }
        val sorted = hashes.toLongArray().apply { sort() }
        val bytes = ByteBuffer.allocate(sorted.size * 8).apply { sorted.forEach(::putLong) }.array()
        replace(packed) { it.writeBytes(bytes) }
    }

    private fun open() {
        table = runCatching {
            RandomAccessFile(packed, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length() / 8 * 8) }
        }.getOrNull()
        _state.value = _state.value.copy(count = table?.let { it.capacity() / 8 } ?: 0)
    }

    private fun replace(target: File, write: (File) -> Unit) {
        val fresh = File(target.path + ".yeni")
        write(fresh)
        check(fresh.renameTo(target)) { "dosya değiştirilemedi" }
    }

    private fun fetch(url: String): String {
        val request = Request(
            url,
            connectTimeout = 15L to TimeUnit.SECONDS,
            readTimeout = 60L to TimeUnit.SECONDS,
            cookiePolicy = Request.CookiePolicy.OMIT,
            private = false,
        )
        client().fetch(request).use { response ->
            check(response.isSuccess) { "yanıt ${response.status}" }
            return response.body.useStream { input ->
                val bytes = input.readNBytesCompat(MAX_BYTES)
                String(bytes, Charsets.UTF_8)
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            check(out.size() + n <= limit) { "liste çok büyük" }
            out.write(buffer, 0, n)
        }
    }

    private companion object {
        /** malware-filter: OpenPhish/PhishTank/IPThreat ve URLhaus kaynaklı, günde iki kez yenilenen açık listeler. */
        val LISTS = mapOf(
            "oltalama.txt" to "https://malware-filter.gitlab.io/malware-filter/phishing-filter-domains.txt",
            "zararli.txt" to "https://malware-filter.gitlab.io/malware-filter/urlhaus-filter-domains.txt",
        )
        const val OFFICIAL = "https://siberguvenlik.gov.tr/api/address/index"
        const val UPDATED = "updated_at"
        const val DAY = 24 * 60 * 60 * 1000L
        const val CHECK_EVERY = 3 * 60 * 60 * 1000L
        const val MIN_ENTRIES = 500
        const val FIRST_PAGE = 5000
        const val NEXT_PAGE = 1000
        const val PAGES = 3
        const val PAGE_PAUSE = 20_000L
        const val MAX_OFFICIAL = 60_000
        const val MAX_BYTES = 16 * 1024 * 1024
    }
}
