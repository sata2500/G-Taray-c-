package com.gtarayici.browser.watch

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** İzlenen bir sayfa ve son bilinen hâli. */
data class WatchedPage(
    val id: String,
    val profileId: String,
    val url: String,
    val title: String,
    val mode: WatchMode,
    val selector: String = "",
    val hours: Int = 6,
    /** Yalnızca fiyat düşünce haber ver. */
    val onlyDrop: Boolean = false,
    val createdAt: Long = 0,
    val checkedAt: Long = 0,
    val text: String = "",
    val amount: Double? = null,
    /** "Bütün sayfa": görülmüş satırların özetleri, en yenileri sonda. */
    val known: List<Int> = emptyList(),
    /** Son değişiklik; hiç olmadıysa boş. */
    val change: String = "",
    val changedAt: Long = 0,
    val unseen: Boolean = false,
    /** Art arda başarısız denetim sayısı. */
    val fails: Int = 0,
) {
    fun due(now: Long): Boolean = now - checkedAt >= hours * HOUR - SLACK || checkedAt > now

    /** Okunan içerik işlendikten sonraki hâli ve haber verilecek değişiklik (yoksa null). */
    fun after(reading: Reading?, now: Long): Pair<WatchedPage, Change?> {
        if (reading == null) return copy(checkedAt = now, fails = fails + 1) to null
        val change = WatchRules.change(mode, text, amount, known.toSet(), reading)
        val next = copy(
            checkedAt = now, fails = 0, text = reading.text, amount = reading.amount,
            known = if (mode == WatchMode.PAGE) (known + reading.lines.map(WatchRules::hash)).asReversed().distinct().take(MAX_KNOWN).asReversed() else known,
        )
        if (change == null) return next to null
        val tell = !(mode == WatchMode.PRICE && onlyDrop && !change.drop)
        return next.copy(change = change.text, changedAt = now, unseen = unseen || tell) to change.takeIf { tell }
    }

    /** İzleme başlarken okunan ilk hâl: karşılaştırılacak değer, değişiklik sayılmaz. */
    fun started(first: Reading, now: Long): WatchedPage = after(first, now).first.copy(createdAt = now, change = "", changedAt = 0, unseen = false)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("profileId", profileId).put("url", url).put("title", title).put("mode", mode.name)
        .put("selector", selector).put("hours", hours).put("onlyDrop", onlyDrop).put("createdAt", createdAt)
        .put("checkedAt", checkedAt).put("text", text).put("amount", amount ?: JSONObject.NULL).put("known", JSONArray(known))
        .put("change", change).put("changedAt", changedAt).put("unseen", unseen).put("fails", fails)

    companion object {
        private const val HOUR = 3_600_000L
        /** Sistem işleri tam saatinde çalıştırmaz; az farkla bir tur kaçmasın. */
        private const val SLACK = 10 * 60_000L
        private const val MAX_KNOWN = 3_000

        fun parse(json: JSONObject): WatchedPage? = runCatching {
            WatchedPage(
                id = json.getString("id"), profileId = json.getString("profileId"), url = json.getString("url"),
                title = json.optString("title"), mode = WatchMode.valueOf(json.getString("mode")), selector = json.optString("selector"),
                hours = json.optInt("hours", 6).coerceIn(1, 168), onlyDrop = json.optBoolean("onlyDrop"), createdAt = json.optLong("createdAt"),
                checkedAt = json.optLong("checkedAt"), text = json.optString("text"),
                amount = if (json.isNull("amount")) null else json.optDouble("amount"),
                known = json.optJSONArray("known")?.let { a -> List(a.length()) { a.getInt(it) } }.orEmpty(),
                change = json.optString("change"), changedAt = json.optLong("changedAt"), unseen = json.optBoolean("unseen"), fails = json.optInt("fails"),
            )
        }.getOrNull()

        fun list(text: String?): List<WatchedPage> = runCatching {
            JSONArray(text).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::parse) } }
        }.getOrDefault(emptyList())
    }
}

/**
 * Denetimlerin çıkacağı yol. Arka plan süreci ana süreci göremez; ana süreç VPN'in yerel kapısını buraya yazar. Kapı
 * yazılıyken VPN çalışmıyorsa istek başarısız olur, doğrudan internete düşmez.
 */
data class WatchRoute(
    val port: Int? = null,
    val activeProfile: String = "",
    /** Kendi VPN kuralı olan profiller: yalnızca etkinken denetlenir, başka profilin bağlantısından çıkmaz. */
    val ruled: Set<String> = emptySet(),
    /** Kilitli profiller: bildirimde sayfanın adı ve içeriği yazılmaz. */
    val locked: Set<String> = emptySet(),
) {
    fun allows(page: WatchedPage) = page.profileId !in ruled || page.profileId == activeProfile

    fun toJson(): JSONObject = JSONObject().put("port", port ?: 0).put("active", activeProfile)
        .put("ruled", JSONArray(ruled.toList())).put("locked", JSONArray(locked.toList()))

    companion object {
        fun parse(text: String?): WatchRoute? = runCatching {
            val json = JSONObject(text.orEmpty())
            fun set(name: String) = json.optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) }.toSet() }.orEmpty()
            WatchRoute(json.optInt("port").takeIf { it > 0 }, json.optString("active"), set("ruled"), set("locked"))
        }.getOrNull()
    }
}

/** İzlenen sayfaların kaydı. Ana süreç ile arka plan süreci ([WatchJob]) aynı dosyayı kilitle paylaşır. */
class WatchedPages(context: Context) {
    private val dir = File(context.filesDir, "izleme").apply { mkdirs() }
    private val file = AtomicFile(File(dir, "sayfalar.json"))
    private val routeFile = AtomicFile(File(dir, "yol.json"))

    private val _pages = MutableStateFlow<List<WatchedPage>>(emptyList())
    val pages: StateFlow<List<WatchedPage>> = _pages.asStateFlow()

    /** Diskteki son hâli okur (arka plan süreci değiştirmiş olabilir). Arka planda çağrılmalı. */
    fun reload(): List<WatchedPage> = locked { read() }.also { _pages.value = it }

    /** Dosya kilidi altında okur, değiştirir, yazar. Arka planda çağrılmalı. */
    fun update(change: (List<WatchedPage>) -> List<WatchedPage>): List<WatchedPage> = locked {
        val old = read()
        change(old).also { next -> if (next != old) write(file, JSONArray(next.map { it.toJson() }).toString()) }
    }.also { _pages.value = it }

    fun route(): WatchRoute? = locked { WatchRoute.parse(text(routeFile)) }

    fun saveRoute(route: WatchRoute) = locked { write(routeFile, route.toJson().toString()) }

    private fun read() = WatchedPage.list(text(file))

    private fun text(source: AtomicFile): String? = runCatching { source.readFully().toString(Charsets.UTF_8) }.getOrNull()

    private fun write(target: AtomicFile, text: String) {
        val stream = target.startWrite()
        try {
            stream.write(text.toByteArray())
            target.finishWrite(stream)
        } catch (e: java.io.IOException) {
            target.failWrite(stream)
            throw e
        }
    }

    /** Süreçler arası kilit; aynı süreçteki iş parçacıkları için ayrıca [LOCK]. */
    private fun <T> locked(block: () -> T): T = synchronized(LOCK) {
        RandomAccessFile(File(dir, "kilit"), "rw").use { handle -> handle.channel.lock().use { block() } }
    }

    private companion object {
        val LOCK = Any()
    }
}
