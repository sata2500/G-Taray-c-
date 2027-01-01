package com.gtarayici.browser.marks

import com.gtarayici.browser.data.PageMark
import com.gtarayici.browser.data.PageMarkDao
import com.gtarayici.browser.downloads.manager.ResourceScanner
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSession
import mozilla.components.lib.state.ext.flow
import org.json.JSONArray
import org.json.JSONObject

enum class MarkColor(val id: String, val argb: Long) {
    YELLOW("yellow", 0xFFFFE16B),
    GREEN("green", 0xFFB6EBA0),
    BLUE("blue", 0xFFA9D8FF),
    PINK("pink", 0xFFFFC2D6),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: YELLOW
    }
}

/** Vurgunun hangi sayfaya ait olduğu (saf, test edilebilir). */
object MarkPages {
    private val TRACKING = Regex("^(utm_.*|fbclid|gclid|yclid|igshid|mc_cid|mc_eid|_ga|ref_src)$", RegexOption.IGNORE_CASE)

    /** Aynı sayfanın başka bir bağlantısı da aynı anahtarı verir: şema, www, parça (#…) ve izleme ekleri sayılmaz. */
    fun key(url: String): String? {
        val match = Regex("^https?://([^/?#]+)([^?#]*)(?:\\?([^#]*))?", RegexOption.IGNORE_CASE).find(url) ?: return null
        val (host, path, query) = match.destructured
        val kept = query.split('&').filter { it.isNotEmpty() && !TRACKING.matches(it.substringBefore('=')) }.joinToString("&")
        return host.substringAfterLast('@').lowercase().removePrefix("www.") + path.trimEnd('/') + if (kept.isEmpty()) "" else "?$kept"
    }

    /** Paylaşılan metin: sayfa sayfa, alıntı ve altında notu. */
    fun export(marks: List<PageMark>): String = marks.groupBy { it.page }.values.joinToString("\n\n") { group ->
        val first = group.first()
        "${first.title.ifBlank { first.page }}\n${first.url}\n" + group.sortedBy { it.createdAt }.joinToString("\n") { mark ->
            "• ${mark.quote}" + if (mark.note.isBlank()) "" else "\n  ${mark.note}"
        }
    }
}

/**
 * Sayfalardaki vurgular ve notlar. Kayıtlar profile özeldir; sayfa açılınca yardımcı eklenti (marks.js) alıntıları metinde
 * bulup boyar. Vurgusu olmayan sayfaya hiçbir şey gönderilmez. Gizli sekmede vurgu yapılmaz.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PageMarks(
    private val dao: () -> PageMarkDao,
    private val store: BrowserStore,
    private val scanner: () -> ResourceScanner,
    private val scope: CoroutineScope,
    private val profileId: Flow<String>,
    private val activeProfileId: () -> String,
) {
    private val pages: StateFlow<Set<String>> by lazy {
        profileId.flatMapLatest { dao().pages(it) }.map { it.toSet() }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    }

    /** Her değişiklikte artar: açık sayfa yeniden boyanır. */
    private val version = MutableStateFlow(0)
    private val painted = ConcurrentHashMap<EngineSession, String>()
    private val selections = ConcurrentHashMap<EngineSession, CompletableDeferred<JSONObject>>()

    private val _opened = MutableStateFlow<PageMark?>(null)

    /** Dokunulan (ya da yeni eklenip notu yazılacak) vurgu. */
    val opened: StateFlow<PageMark?> = _opened.asStateFlow()

    /** Listeden açılan vurgu; sayfası yüklenince oraya kaydırılır. */
    private var target: PageMark? = null

    fun all(profileId: String): Flow<List<PageMark>> = dao().all(profileId)

    fun start() {
        scanner().onMarks = ::onMessage
        scope.launch {
            val page = store.flow().map { state ->
                state.selectedTab?.takeIf { !it.content.private && !it.content.loading }
                    ?.let { Triple(it.engineState.engineSession, MarkPages.key(it.content.url), it.content.progress >= 100) }
            }.distinctUntilChanged()
            combine(page, pages, version) { current, known, _ -> current to known }.collectLatest { (current, known) ->
                val session = current?.first ?: return@collectLatest
                val key = current.second
                if (key == null || (key !in known && !painted.containsKey(session))) return@collectLatest
                paint(session, key)
            }
        }
    }

    private suspend fun paint(session: EngineSession, key: String) {
        val marks = withContext(Dispatchers.IO) { dao().forPage(activeProfileId(), key) }
        val message = command("set").put("items", JSONArray(marks.map(::json)))
        // Sayfanın betiği yükleme bitince bağlanır; o ana kadar beklenir.
        repeat(CONNECT_TRIES) {
            if (scanner().send(session, message)) {
                if (marks.isEmpty()) painted.remove(session) else painted[session] = key
                target?.takeIf { it.page == key }?.let {
                    target = null
                    scanner().send(session, command("scroll").put("id", it.id))
                }
                return
            }
            delay(CONNECT_MS)
        }
    }

    /** Seçili yazıyı vurgular; sayfa seçimi bildiremezse null. */
    suspend fun markSelection(session: EngineSession, url: String, title: String, color: MarkColor): PageMark? {
        val page = MarkPages.key(url) ?: return null
        val answer = CompletableDeferred<JSONObject>()
        selections[session] = answer
        val found = if (scanner().send(session, command("select"))) withTimeoutOrNull(ANSWER_MS) { answer.await() } else null
        selections.remove(session)
        val quote = found?.optString("quote")?.trim().orEmpty().take(MAX_QUOTE)
        if (found == null || quote.isEmpty()) return null
        val mark = PageMark(
            UUID.randomUUID().toString(), activeProfileId(), page, url, title, quote,
            found.optString("before"), found.optString("after"), color.id, "", System.currentTimeMillis(),
        )
        save(mark)
        return mark
    }

    suspend fun save(mark: PageMark) {
        withContext(Dispatchers.IO) { dao().upsert(mark) }
        version.value++
    }

    suspend fun delete(mark: PageMark) {
        withContext(Dispatchers.IO) { dao().delete(mark.id) }
        version.value++
    }

    fun open(mark: PageMark?) {
        _opened.value = mark
    }

    /** Sayfası açılınca bu vurguya kaydırılsın. */
    fun goTo(mark: PageMark) {
        target = mark
        version.value++
    }

    private fun onMessage(session: EngineSession, json: JSONObject?) {
        if (json == null) {
            painted.remove(session)
            return
        }
        when (json.optString("state")) {
            "selected" -> selections.remove(session)?.complete(json)
            "tap" -> scope.launch {
                val mark = withContext(Dispatchers.IO) { dao().get(json.optString("id")) }
                // Sayfanın gönderdiği kimlik: yalnızca o sayfadaki ve etkin profildeki vurgu açılır.
                if (mark != null && mark.page == painted[session] && mark.profileId == activeProfileId()) _opened.value = mark
            }
        }
    }

    private fun json(mark: PageMark) = JSONObject()
        .put("id", mark.id).put("quote", mark.quote).put("before", mark.before).put("after", mark.after)
        .put("color", mark.color).put("note", mark.note)

    private fun command(name: String) = JSONObject().put("type", "marks").put("cmd", name)

    private companion object {
        const val CONNECT_TRIES = 20
        const val CONNECT_MS = 250L
        const val ANSWER_MS = 3_000L
        const val MAX_QUOTE = 5_000
    }
}
