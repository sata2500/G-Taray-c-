package com.gtarayici.browser.feed

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Akışın ekrandaki durumu. */
data class FeedState(
    val topic: FeedTopic = FeedTopic.FOR_YOU,
    val items: List<FeedItem> = emptyList(),
    val loading: Boolean = false,
    /** Hiçbir kaynak okunamadı (çevrimdışı ya da kaynaklar yanıt vermedi). */
    val failed: Boolean = false,
    /** Akışın sonuna gelinince okunabilecek başka kaynaklar var ("Senin için" henüz tüm kaynakları kapsamıyor). */
    val canExpand: Boolean = false,
)

/** Haber görsellerinin nasıl gösterileceği. */
enum class FeedImageMode {
    /** Büyük görselli kartlar (Discover benzeri). */
    FULL,

    /** Veri tasarrufu açık: küçük görseller, sayfadan görsel arama sınırlı. */
    SAVER,

    /** Görsel yok (kullanıcı kapattı ya da veri tasarrufunda resimler engelli). */
    OFF,
}

/**
 * Ana sayfa haber akışı. Kapalıyken hiçbir istek yapılmaz. Açıkken yalnızca ana sayfa görünürken ve seçili konunun
 * kaynakları için istek yapılır; bir kaynak en çok [TTL_MS] süresinde bir okunur. Çerez gönderilmez.
 * Kişiselleştirme (hangi kaynaktan kaç haber açıldığı) yalnızca bu telefonda tutulur.
 */
class FeedRepository(
    private val context: Context,
    private val client: Client,
    private val scope: CoroutineScope,
    private val articles: ArticleImages,
    private val images: FeedImages,
    saverActive: StateFlow<Boolean>,
    blockImages: StateFlow<Boolean>,
) {
    val prefs = FeedPrefs(context)

    /**
     * Görsel kipi. Veri tasarrufu (mobil veride varsayılan olarak açık) görselleri kapatmaz, küçültür; görseller
     * yalnızca kullanıcı akış ayarlarından ya da veri tasarrufundaki "resimleri yükleme" ayarından kapatırsa gizlenir.
     */
    val imageMode: StateFlow<FeedImageMode> = combine(prefs.images, saverActive, blockImages) { on, saver, block ->
        imageModeOf(on, saver, block)
    }.stateIn(scope, SharingStarted.Eagerly, imageModeOf(prefs.images.value, saverActive.value, blockImages.value))

    private val _state = MutableStateFlow(FeedState())
    val state: StateFlow<FeedState> = _state.asStateFlow()

    private val dir = File(context.filesDir, "feed")
    private val cacheFile = File(dir, "cache.json")
    private val cache = ConcurrentHashMap<String, Cached>()
    @Volatile private var cacheLoaded = false
    private var job: Job? = null

    /** "Senin için" akışının sonuna gelindi: öne çıkanlar dışındaki kaynaklar da okunur (sonsuz akış). */
    @Volatile private var wide = false

    private class Cached(val fetchedAt: Long, val items: List<FeedItem>)

    fun select(topic: FeedTopic) {
        if (_state.value.topic == topic) return
        // Önceki konunun kartları yeni konunun sırasına karışmasın.
        _state.update { it.copy(topic = topic, items = emptyList(), failed = false) }
        refresh()
    }

    /** Seçili konuyu günceller. [force] süresi dolmamış kaynakları da yeniden okur (aşağı çekip yenileme). */
    fun refresh(force: Boolean = false) {
        if (!prefs.enabled.value) return
        job?.cancel()
        job = scope.launch {
            val topic = _state.value.topic
            loadCacheOnce()
            articles.load()
            show(topic)
            val sources = sourcesFor(topic)
            val now = System.currentTimeMillis()
            val stale = sources.filter { force || (cache[it.id]?.fetchedAt ?: 0L) < now - TTL_MS }
            if (stale.isNotEmpty()) {
                _state.update { it.copy(loading = true) }
                try {
                    val results = withContext(Dispatchers.IO) {
                        val gate = Semaphore(PARALLEL)
                        stale.map { source -> async { gate.withPermit { source to fetch(source) } } }.awaitAll()
                    }
                    results.forEach { (source, items) -> if (items != null) cache[source.id] = Cached(now, items) }
                    val anyOk = sources.any { cache[it.id] != null }
                    show(topic, loading = false, failed = !anyOk)
                    withContext(Dispatchers.IO) { saveCache() }
                } finally {
                    // Konu değiştirilip iş iptal edilirse yükleniyor göstergesi takılı kalmasın.
                    if (_state.value.loading) _state.update { it.copy(loading = false) }
                }
            }
            findImages(topic)
        }
    }

    /**
     * RSS'inde görsel olmayan, ekrandaki haberlerin görselini sayfalarından arar. Bulunanlar sıra değiştirmeden
     * kartlara eklenir. Veri tasarrufunda yalnızca baştaki birkaç habere bakılır.
     */
    private suspend fun findImages(topic: FeedTopic) {
        val limit = when (imageMode.value) {
            FeedImageMode.FULL -> LOOKUPS_FULL
            FeedImageMode.SAVER -> LOOKUPS_SAVER
            FeedImageMode.OFF -> 0
        }
        if (limit == 0) return
        val shown = _state.value.items
        if (shown.none { it.image == null && !articles.isKnown(it.link) }) return
        if (articles.resolve(shown, limit).isNotEmpty()) show(topic)
    }

    /**
     * Akışın sonuna yaklaşıldı. Gösterilecek haber kalmadıysa "Senin için" akışı tüm kaynaklara genişletilir;
     * yeni haberler mevcut sıranın sonuna eklenir (ekrandaki kartların yeri değişmez).
     */
    fun loadMore() {
        if (wide || _state.value.topic != FeedTopic.FOR_YOU || !prefs.enabled.value) return
        wide = true
        refresh()
    }

    /** Ekranda [upTo] habere kadar görsel aranır (akış aşağı kaydırıldıkça). */
    fun lookupImages(upTo: Int) {
        val topic = _state.value.topic
        scope.launch {
            val limit = when (imageMode.value) {
                FeedImageMode.FULL -> LOOKUPS_FULL
                FeedImageMode.SAVER -> LOOKUPS_SAVER
                FeedImageMode.OFF -> 0
            }
            if (limit == 0) return@launch
            val shown = _state.value.items.take(upTo)
            if (articles.resolve(shown, limit).isNotEmpty()) show(topic)
        }
    }

    private fun sourcesFor(topic: FeedTopic): List<FeedSource> =
        FeedCatalog.sourcesFor(topic, prefs.hidden.value, prefs.google.value, prefs.clicks.value.keys, wide = wide)

    /** Kullanıcı bir haberi açtı: o kaynağın "Senin için" ağırlığı artar. */
    fun opened(item: FeedItem) {
        prefs.addClick(item.sourceId)
    }

    fun hideSource(id: String) {
        prefs.setHidden(id, true)
        show(_state.value.topic)
    }

    fun setEnabled(on: Boolean) {
        prefs.setEnabled(on)
        if (on) refresh() else job?.cancel()
    }

    fun setGoogle(on: Boolean) {
        prefs.setGoogle(on)
        if (!on) FeedCatalog.GOOGLE_IDS.forEach(cache::remove)
        refresh()
    }

    fun setImages(on: Boolean) {
        prefs.setImages(on)
        show(_state.value.topic)
        if (on) refresh()
    }

    fun setHidden(id: String, hidden: Boolean) {
        prefs.setHidden(id, hidden)
        refresh()
    }

    /** Okuma ağırlıklarını ve önbelleği siler. */
    fun clearData() {
        prefs.clearClicks()
        cache.clear()
        scope.launch(Dispatchers.IO) {
            cacheFile.delete()
            articles.clear()
            images.clear()
        }
        _state.update { it.copy(items = emptyList()) }
        refresh(force = true)
    }

    private fun show(topic: FeedTopic, loading: Boolean? = null, failed: Boolean? = null) {
        if (_state.value.topic != topic) return
        val sources = sourcesFor(topic)
        val items = sources.flatMap { cache[it.id]?.items.orEmpty() }
        val previous = _state.value.items.takeIf { _state.value.topic == topic }.orEmpty()
        val fresh = FeedRanker.rank(items, prefs.clicks.value, personal = topic == FeedTopic.FOR_YOU, limit = FEED_LIMIT)
        // Akış genişletilince ekrandaki sıra korunur, yeni haberler sona eklenir (kaydırırken kartlar yer değiştirmez).
        val ordered = if (wide && topic == FeedTopic.FOR_YOU && previous.isNotEmpty()) {
            val byLink = fresh.associateBy { it.link }
            val kept = previous.mapNotNull { byLink[it.link] }
            val keptLinks = kept.mapTo(HashSet()) { it.link }
            kept + fresh.filter { it.link !in keptLinks }
        } else {
            fresh
        }
        // Sayfadan bulunan görseller sıralamadan sonra eklenir: görsel gelince kartların yeri değişmez.
        val ranked = ordered
            .map { item -> if (item.image == null) articles.knownImage(item.link)?.let { item.copy(image = it) } ?: item else item }
        val canExpand = topic == FeedTopic.FOR_YOU && !wide
        _state.update {
            it.copy(
                items = ranked,
                loading = loading ?: it.loading,
                failed = (failed ?: it.failed) && ranked.isEmpty(),
                canExpand = canExpand,
            )
        }
    }

    private fun fetch(source: FeedSource): List<FeedItem>? = runCatching {
        val headers = MutableHeaders()
        headers.set("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5")
        val request = Request(
            url = source.url,
            headers = headers,
            connectTimeout = 10L to TimeUnit.SECONDS,
            readTimeout = 15L to TimeUnit.SECONDS,
            redirect = Request.Redirect.FOLLOW,
            cookiePolicy = Request.CookiePolicy.OMIT,
        )
        client.fetch(request).use { response ->
            if (response.status !in 200..299) return@runCatching null
            val bytes = response.body.useStream { stream -> readCapped(stream, MAX_BYTES) }
            FeedParser.parse(bytes, source.id).takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    private fun readCapped(stream: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < max) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, minOf(read, max - out.size()))
        }
        return out.toByteArray()
    }

    private suspend fun loadCacheOnce() {
        if (cacheLoaded) return
        withContext(Dispatchers.IO) {
            if (cacheLoaded) return@withContext
            runCatching { decodeCache(cacheFile.readText()) }.getOrNull()?.forEach { (id, cached) -> cache.putIfAbsent(id, cached) }
            cacheLoaded = true
        }
    }

    private fun saveCache() {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "cache.json.tmp")
            tmp.writeText(encodeCache(cache))
            tmp.renameTo(cacheFile)
        }
    }

    private fun encodeCache(map: Map<String, Cached>): String {
        val root = JSONObject()
        map.forEach { (id, cached) ->
            val items = JSONArray()
            cached.items.forEach { item ->
                items.put(
                    JSONObject()
                        .put("t", item.title)
                        .put("l", item.link)
                        .put("s", item.summary)
                        .put("i", item.image ?: "")
                        .put("p", item.published),
                )
            }
            root.put(id, JSONObject().put("at", cached.fetchedAt).put("items", items))
        }
        return root.toString()
    }

    private fun decodeCache(text: String): Map<String, Cached> {
        val root = JSONObject(text)
        val result = HashMap<String, Cached>()
        root.keys().forEach { id ->
            if (FeedCatalog.byId(id) == null) return@forEach
            val obj = root.optJSONObject(id) ?: return@forEach
            val array = obj.optJSONArray("items") ?: return@forEach
            val items = (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                FeedItem(
                    sourceId = id,
                    title = o.optString("t"),
                    link = o.optString("l"),
                    summary = o.optString("s"),
                    image = o.optString("i").ifEmpty { null },
                    published = o.optLong("p"),
                ).takeIf { it.title.isNotEmpty() && it.link.startsWith("http") }
            }
            result[id] = Cached(obj.optLong("at"), items)
        }
        return result
    }

    companion object {
        const val TTL_MS = 30 * 60_000L

        /** Akışta tutulan en fazla haber; ekranda kaydırıldıkça parça parça gösterilir. */
        private const val FEED_LIMIT = 400
        private const val LOOKUPS_FULL = 30
        private const val LOOKUPS_SAVER = 8

        fun imageModeOf(enabled: Boolean, saver: Boolean, blockImages: Boolean): FeedImageMode = when {
            !enabled -> FeedImageMode.OFF
            saver && blockImages -> FeedImageMode.OFF
            saver -> FeedImageMode.SAVER
            else -> FeedImageMode.FULL
        }
        private const val PARALLEL = 4
        private const val MAX_BYTES = 2_000_000
    }
}

/** Akış ayarları; uygulama ayarlarından ayrı dosyada ("gtarayici_feed"). */
class FeedPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_feed", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _promptDismissed = MutableStateFlow(prefs.getBoolean(KEY_PROMPT, false))
    val promptDismissed: StateFlow<Boolean> = _promptDismissed.asStateFlow()

    private val _images = MutableStateFlow(prefs.getBoolean(KEY_IMAGES, true))
    val images: StateFlow<Boolean> = _images.asStateFlow()

    private val _google = MutableStateFlow(prefs.getBoolean(KEY_GOOGLE, false))
    val google: StateFlow<Boolean> = _google.asStateFlow()

    private val _hidden = MutableStateFlow(prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet())
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val _clicks = MutableStateFlow(readClicks())
    val clicks: StateFlow<Map<String, Int>> = _clicks.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).putBoolean(KEY_PROMPT, true).apply()
        _enabled.value = on
        _promptDismissed.value = true
    }

    fun dismissPrompt() {
        prefs.edit().putBoolean(KEY_PROMPT, true).apply()
        _promptDismissed.value = true
    }

    fun setImages(on: Boolean) {
        prefs.edit().putBoolean(KEY_IMAGES, on).apply()
        _images.value = on
    }

    fun setGoogle(on: Boolean) {
        prefs.edit().putBoolean(KEY_GOOGLE, on).apply()
        _google.value = on
    }

    fun setHidden(id: String, hidden: Boolean) {
        val next = if (hidden) _hidden.value + id else _hidden.value - id
        prefs.edit().putStringSet(KEY_HIDDEN, next).apply()
        _hidden.value = next
    }

    @Synchronized
    fun addClick(sourceId: String) {
        val next = _clicks.value + (sourceId to ((_clicks.value[sourceId] ?: 0) + 1).coerceAtMost(10_000))
        prefs.edit().putString(KEY_CLICKS, JSONObject(next as Map<*, *>).toString()).apply()
        _clicks.value = next
    }

    fun clearClicks() {
        prefs.edit().remove(KEY_CLICKS).apply()
        _clicks.value = emptyMap()
    }

    private fun readClicks(): Map<String, Int> = runCatching {
        val obj = JSONObject(prefs.getString(KEY_CLICKS, null) ?: return@runCatching emptyMap())
        obj.keys().asSequence().associateWith { obj.optInt(it) }
    }.getOrDefault(emptyMap())

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_PROMPT = "prompt_dismissed"
        const val KEY_GOOGLE = "google_news"
        const val KEY_IMAGES = "images"
        const val KEY_HIDDEN = "hidden_sources"
        const val KEY_CLICKS = "source_clicks"
    }
}
