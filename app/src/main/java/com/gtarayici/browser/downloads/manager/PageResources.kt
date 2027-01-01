package com.gtarayici.browser.downloads.manager

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.gtarayici.browser.player.Subtitle
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/** Sayfada bulunan indirilebilir bir öğe. */
data class PageResource(
    val url: String,
    val kind: MediaKind,
    /** Bağlantı metni, görselin alt metni veya "download" önerisi. */
    val label: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Int = 0,
    /** Öğenin bulunduğu çerçevenin adresi (gömülü oynatıcılarda sayfanın değil, oynatıcının adresi). */
    val referer: String? = null,
    /** Oynatıcının isteğinde görülen boyut (bayt), tür ve başlıklar; öğe ağdan algılanmadıysa boş. */
    val size: Long = 0,
    val mime: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/** Sayfada oynayan video öğesi. [src] boşsa oynatıcı akışı kendisi parça parça veriyordur (MSE). */
data class NowPlaying(
    val src: String?,
    val seconds: Double,
    val duration: Double,
    val live: Boolean,
    val playing: Boolean,
    val muted: Boolean,
    /** Kopya korumalı (DRM); yalnızca sayfanın kendi oynatıcısında açılır. */
    val protected: Boolean,
    val width: Int,
    val height: Int,
)

/** Bir sayfanın tarama sonucu. */
data class PageScan(
    val resources: List<PageResource>,
    val title: String,
    /** Sayfada parça parça akıtılan (MSE/blob) bir video var; çoğu zaman doğrudan indirilemez. */
    val hasStreamingVideo: Boolean,
    /** Sunucu → çerez başlığı (medya dosyalarının geldiği sunucular için). */
    val cookies: Map<String, String> = emptyMap(),
    /** Sayfada o an oynayan video. */
    val now: NowPlaying? = null,
    /** Sayfadaki videonun altyazı dosyaları. */
    val subtitles: List<Subtitle> = emptyList(),
) {
    /** [resource] indirilirken gönderilecek başlıklar: oynatıcının gönderdikleriyle aynı. */
    fun contextFor(resource: PageResource, base: RequestContext): RequestContext = base.copy(
        // Gömülü oynatıcıdaki dosya, oynatıcının adresiyle istenir.
        referer = resource.referer ?: base.referer,
        headers = resource.headers,
        headersHost = RequestContext.hostOf(resource.url),
        cookies = cookies,
    )

    val groups: Map<MediaKind, List<PageResource>> get() =
        resources.groupBy { it.kind }.toSortedMap(compareBy { ORDER.indexOf(it) })

    companion object {
        /** Grupların gösterim sırası. */
        val ORDER = listOf(
            MediaKind.VIDEO, MediaKind.STREAM, MediaKind.AUDIO, MediaKind.DOCUMENT,
            MediaKind.ARCHIVE, MediaKind.APP, MediaKind.IMAGE, MediaKind.OTHER,
        )

        /** Yardımcı eklentinin "resources" iletisini çözümler; aynı adres bir kez alınır. */
        fun parse(json: JSONObject): PageScan {
            val array = json.optJSONArray("items")
            val seen = LinkedHashMap<String, PageResource>()
            if (array != null) {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val url = o.optString("url").takeIf { it.startsWith("http") } ?: continue
                    val kind = when (o.optString("type")) {
                        "video" -> if (DownloadNames.kind(url) == MediaKind.STREAM) MediaKind.STREAM else MediaKind.VIDEO
                        "audio" -> MediaKind.AUDIO
                        "stream", "dash" -> MediaKind.STREAM
                        "image" -> MediaKind.IMAGE
                        else -> DownloadNames.kind(url)
                    }
                    val resource = PageResource(
                        url = url,
                        kind = kind,
                        label = o.optString("text").trim().takeIf { it.isNotEmpty() },
                        width = o.optInt("w"),
                        height = o.optInt("h"),
                        durationSeconds = o.optInt("duration"),
                        referer = o.optString("ref").takeIf { it.startsWith("http") },
                        size = o.optLong("size"),
                        // Adı ve türü gizlenmiş akışta sunucunun dediği tür (ör. text/plain) dosyaya ad verirken yanıltır.
                        mime = when {
                            kind != MediaKind.STREAM -> o.optString("mime").substringBefore(';').trim().takeIf { it.isNotEmpty() }
                            o.optString("type") == "dash" -> "application/dash+xml"
                            else -> "application/vnd.apple.mpegurl"
                        },
                        headers = strings(o.optJSONObject("headers")),
                    )
                    // Aynı adres birden çok yoldan bulunduysa daha fazla bilgi içeren kayıt kalır.
                    val before = seen[url]
                    seen[url] = if (before == null) resource else before.copy(
                        label = before.label ?: resource.label,
                        width = maxOf(before.width, resource.width),
                        height = maxOf(before.height, resource.height),
                        durationSeconds = maxOf(before.durationSeconds, resource.durationSeconds),
                        referer = before.referer ?: resource.referer,
                        size = maxOf(before.size, resource.size),
                        mime = before.mime ?: resource.mime,
                        headers = before.headers.ifEmpty { resource.headers },
                        kind = if (before.kind == MediaKind.OTHER) resource.kind else before.kind,
                    )
                }
            }
            return PageScan(seen.values.toList(), json.optString("title"), json.optBoolean("blob"), strings(json.optJSONObject("cookies")), now(json.optJSONObject("now")), subtitles(json.optJSONArray("subs")))
        }

        private fun subtitles(array: org.json.JSONArray?): List<Subtitle> =
            (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }
                .filter { it.optString("url").startsWith("http") }
                .map { o ->
                    Subtitle(
                        url = o.optString("url"),
                        name = o.optString("label").trim().takeIf { it.isNotEmpty() },
                        language = o.optString("lang").trim().takeIf { it.isNotEmpty() },
                        referer = o.optString("ref").takeIf { it.startsWith("http") },
                    )
                }
                .distinctBy { it.url }

        private fun now(o: JSONObject?): NowPlaying? = o?.let {
            NowPlaying(
                src = it.optString("src").takeIf { url -> url.startsWith("http") },
                seconds = it.optDouble("time", 0.0),
                duration = it.optDouble("duration", 0.0),
                live = it.optBoolean("live"),
                playing = it.optBoolean("playing"),
                muted = it.optBoolean("muted"),
                protected = it.optBoolean("protected"),
                width = it.optInt("w"),
                height = it.optInt("h"),
            )
        }

        private fun strings(o: JSONObject?): Map<String, String> =
            o?.keys()?.asSequence()?.associateWith { o.optString(it) }?.filterValues { it.isNotEmpty() }.orEmpty()
    }
}

/**
 * Sayfadaki indirilebilir öğeleri yardımcı eklentiye sorar. Her sekmenin içerik betiğiyle ayrı bir bağlantı kurulur;
 * bağlantının kurulabilmesi için dinleyici sekme oluşur oluşmaz kaydedilir.
 */
class ResourceScanner(private val store: BrowserStore, private val scope: CoroutineScope) {
    private var extension: WebExtension? = null
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<PageScan>>()
    private val ids = AtomicInteger()

    private val articles = ConcurrentHashMap<Int, CompletableDeferred<JSONObject?>>()

    /** Oynatılırken algılanan videolar. */
    data class Detected(val count: Int, val page: String)

    private val _detected = MutableStateFlow<Map<EngineSession, Detected>>(emptyMap())

    /** Sekme → o sayfada oynatıcının yüklediği video/ses sayısı (indirme düğmesi için). */
    val detected: StateFlow<Map<EngineSession, Detected>> = _detected.asStateFlow()

    /** Bölüm seçicinin sayfadan gelen durumu; bağlantı koptuysa (sayfa değişti) null gelir. */
    var onPicker: ((EngineSession, JSONObject?) -> Unit)? = null

    /** Sayfadaki vurgulardan gelen iletiler (bkz. marks/PageMarks); bağlantı koptuysa null gelir. */
    var onMarks: ((EngineSession, JSONObject?) -> Unit)? = null

    /** Sayfanın betiğine ileti gönderir; sayfayla bağlantı yoksa false. */
    fun send(session: EngineSession, message: JSONObject): Boolean {
        val port = extension?.getConnectedPort(APP, session) ?: return false
        port.postMessage(message)
        return true
    }

    private val handler = object : MessageHandler {
        override fun onPortDisconnected(port: Port) {
            port.engineSession?.let { session ->
                onPicker?.invoke(session, null)
                onMarks?.invoke(session, null)
                pages.values.filter { it.session === session }.forEach { it.result.complete(false) }
            }
        }

        override fun onPortMessage(message: Any, port: Port) {
            val json = message as? JSONObject ?: return
            when (json.optString("type")) {
                "resources" -> pending.remove(json.optInt("id"))?.complete(PageScan.parse(json))
                "media-found" -> port.engineSession?.let { session ->
                    _detected.update { it + (session to Detected(json.optInt("count"), json.optString("page"))) }
                }
                "page-part", "page-end" -> onPagePart(json)
                "picker" -> port.engineSession?.let { onPicker?.invoke(it, json) }
                "marks" -> port.engineSession?.let { onMarks?.invoke(it, json) }
                "article" -> articles.remove(json.optInt("id"))?.complete(json.optJSONObject("article"))
            }
        }
    }

    /** Sayfanın makale metnini ister (başlık, site, bloklar); makale bulunamazsa veya yanıt yoksa null. */
    suspend fun article(session: EngineSession): JSONObject? {
        val helper = extension ?: return null
        register(session)
        val port = helper.getConnectedPort(APP, session) ?: return null
        val id = ids.incrementAndGet()
        val result = CompletableDeferred<JSONObject?>()
        articles[id] = result
        port.postMessage(JSONObject().put("type", "article").put("id", id))
        return withTimeoutOrNull(TIMEOUT_MS) { result.await() }.also { articles.remove(id) }
    }

    private class PageSave(val session: EngineSession, val out: java.io.Writer, val result: CompletableDeferred<Boolean>)

    private val pages = ConcurrentHashMap<Int, PageSave>()

    /** Parçalar geldiği sırayla, arayüzü bekletmeden yazılır. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** Sayfayı olduğu gibi [file] dosyasına yazdırır; sayfa yanıt vermezse ya da kayıt yarıda kalırsa false. */
    suspend fun savePage(session: EngineSession, file: java.io.File): Boolean {
        val helper = extension ?: return false
        register(session)
        val port = helper.getConnectedPort(APP, session) ?: return false
        val id = ids.incrementAndGet()
        val save = PageSave(session, withContext(Dispatchers.IO) { file.bufferedWriter() }, CompletableDeferred())
        pages[id] = save
        port.postMessage(JSONObject().put("type", "save-page").put("id", id))
        val done = withTimeoutOrNull(SAVE_TIMEOUT_MS) { save.result.await() } == true
        pages.remove(id)
        val closed = withContext(writer) { runCatching { save.out.close() }.isSuccess }
        return done && closed && file.length() > 0
    }

    private fun onPagePart(json: JSONObject) {
        val save = pages[json.optInt("id")] ?: return
        if (json.optString("type") == "page-part") {
            val text = json.optString("text")
            scope.launch(writer) { runCatching { save.out.write(text) }.onFailure { save.result.complete(false) } }
        } else {
            scope.launch(writer) { save.result.complete(json.optInt("length") > 0) }
        }
    }

    /** Yardımcı eklenti kurulunca çağrılır. */
    fun attach(helper: WebExtension) {
        extension = helper
        scope.launch {
            store.flow()
                .map { state -> (state.tabs + state.customTabs).mapNotNull { it.engineState.engineSession } }
                .distinctUntilChanged()
                .collect { sessions ->
                    sessions.forEach(::register)
                    _detected.update { known -> known.filterKeys { it in sessions } }
                }
        }
    }

    private fun register(session: EngineSession) {
        val helper = extension ?: return
        if (!helper.hasContentMessageHandler(session, APP)) helper.registerContentMessageHandler(session, APP, handler)
    }

    /** Sayfayı tarar; eklenti hazır değilse veya sayfa yanıt vermezse null. */
    suspend fun scan(session: EngineSession): PageScan? {
        val helper = extension ?: return null
        register(session)
        val port = helper.getConnectedPort(APP, session) ?: return null
        val id = ids.incrementAndGet()
        val result = CompletableDeferred<PageScan>()
        pending[id] = result
        port.postMessage(JSONObject().put("type", "collect").put("id", id))
        return withTimeoutOrNull(TIMEOUT_MS) { result.await() }.also { pending.remove(id) }
    }

    private companion object {
        const val APP = "gtResources"
        const val TIMEOUT_MS = 5_000L
        const val SAVE_TIMEOUT_MS = 70_000L
    }
}
