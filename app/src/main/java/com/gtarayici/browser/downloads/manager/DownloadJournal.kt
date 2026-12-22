package com.gtarayici.browser.downloads.manager

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Yarım kalmış bir indirmeyi sürdürmek için gereken her şey. Gizli sekme indirmeleri hiç yazılmaz; çerezler de
 * saklanmaz (motor kendi çerezlerini zaten ekler).
 */
data class JournalEntry(
    val id: String,
    val url: String,
    val name: String,
    val mime: String?,
    val kind: MediaKind,
    val userAgent: String?,
    val referer: String?,
    val contextId: String?,
    /** Android 10+ bekleyen MediaStore kaydının adresi. */
    val uri: String?,
    /** Android 9'da dosyanın yolu. */
    val path: String?,
    /** İndirilenler içindeki klasör (ör. "G-Tarayıcı/Videolar"). */
    val folder: String?,
    val total: Long,
    val etag: String?,
    val lastModified: String?,
    val finalUrl: String?,
    val parts: List<SavedPart>,
    /** Kullanıcı duraklattıysa uygulama açılınca kendiliğinden başlamaz. */
    val paused: Boolean,
    val createdAt: Long,
    /** Videonun oynatıldığı sayfa: bağlantının süresi dolarsa indirme bu sayfadan alınan yeni adresle sürer. */
    val page: String? = null,
    /** Akışta seçilen kalitenin adresi ve yüksekliği. */
    val variant: String? = null,
    val variantHeight: Int? = null,
    /** Akış indirmesinin ilerlemesi (0..1); akış değilse null. */
    val streamFraction: Float? = null,
    /** Oynatıcının başlıkları ve ait oldukları sunucu (çerezler hiç yazılmaz). */
    val headers: Map<String, String> = emptyMap(),
    val headersHost: String? = null,
) {
    data class SavedPart(val index: Int, val start: Long, val end: Long, val done: Long)

    val doneBytes: Long get() = parts.sumOf { it.done }
}

/**
 * Yarım kalan indirmelerin kaydı (uygulamanın kendi klasöründe, tek bir JSON dosyası). Uygulama kapanıp açılınca
 * veya telefon yeniden başlayınca indirmeler kaldıkları bayttan sürer; IDM'nin konumları dakikada birkaç kez
 * kaydetmesine benzer.
 */
class DownloadJournal(private val file: File) {
    private val lock = Any()

    fun load(): List<JournalEntry> = synchronized(lock) {
        if (!file.exists()) return emptyList()
        runCatching { decode(file.readText()) }.getOrDefault(emptyList())
    }

    /** Kaydı ekler veya günceller; [onlyIf] kilit altında denetlenir (silinmiş bir kaydı geri yazmamak için). */
    fun put(entry: JournalEntry, onlyIf: () -> Boolean = { true }) = synchronized(lock) {
        if (onlyIf()) write(load().filterNot { it.id == entry.id } + entry)
    }

    fun remove(id: String) = synchronized(lock) {
        val all = load()
        if (all.any { it.id == id }) write(all.filterNot { it.id == id })
    }

    private fun write(entries: List<JournalEntry>) {
        runCatching {
            file.parentFile?.mkdirs()
            if (entries.isEmpty()) {
                file.delete()
                return
            }
            // Yarıda kesilen yazma kaydı bozmasın: önce geçici dosyaya, sonra yerine.
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(entries))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    companion object {
        fun encode(entries: List<JournalEntry>): String = JSONArray().apply {
            entries.forEach { e ->
                put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("url", e.url)
                        put("name", e.name)
                        putOpt("mime", e.mime)
                        put("kind", e.kind.name)
                        putOpt("userAgent", e.userAgent)
                        putOpt("referer", e.referer)
                        putOpt("contextId", e.contextId)
                        putOpt("uri", e.uri)
                        putOpt("path", e.path)
                        putOpt("folder", e.folder)
                        put("total", e.total)
                        putOpt("etag", e.etag)
                        putOpt("lastModified", e.lastModified)
                        putOpt("finalUrl", e.finalUrl)
                        put("paused", e.paused)
                        put("createdAt", e.createdAt)
                        putOpt("page", e.page)
                        putOpt("variant", e.variant)
                        putOpt("variantHeight", e.variantHeight)
                        putOpt("streamFraction", e.streamFraction?.toDouble())
                        if (e.headers.isNotEmpty()) put("headers", JSONObject().apply { e.headers.forEach { (name, value) -> put(name, value) } })
                        putOpt("headersHost", e.headersHost)
                        put(
                            "parts",
                            JSONArray().apply {
                                e.parts.forEach { p -> put(JSONArray().put(p.index).put(p.start).put(p.end).put(p.done)) }
                            },
                        )
                    },
                )
            }
        }.toString()

        fun decode(text: String): List<JournalEntry> {
            val array = JSONArray(text)
            return (0 until array.length()).mapNotNull { i ->
                runCatching {
                    val o = array.getJSONObject(i)
                    val parts = o.optJSONArray("parts") ?: JSONArray()
                    JournalEntry(
                        id = o.getString("id"),
                        url = o.getString("url"),
                        name = o.getString("name"),
                        mime = o.optStringOrNull("mime"),
                        kind = runCatching { MediaKind.valueOf(o.getString("kind")) }.getOrDefault(MediaKind.OTHER),
                        userAgent = o.optStringOrNull("userAgent"),
                        referer = o.optStringOrNull("referer"),
                        contextId = o.optStringOrNull("contextId"),
                        uri = o.optStringOrNull("uri"),
                        path = o.optStringOrNull("path"),
                        folder = o.optStringOrNull("folder"),
                        total = o.optLong("total", -1),
                        etag = o.optStringOrNull("etag"),
                        lastModified = o.optStringOrNull("lastModified"),
                        finalUrl = o.optStringOrNull("finalUrl"),
                        parts = (0 until parts.length()).map { j ->
                            val p = parts.getJSONArray(j)
                            JournalEntry.SavedPart(p.getInt(0), p.getLong(1), p.getLong(2), p.getLong(3))
                        },
                        paused = o.optBoolean("paused", false),
                        createdAt = o.optLong("createdAt", 0),
                        page = o.optStringOrNull("page"),
                        variant = o.optStringOrNull("variant"),
                        variantHeight = o.optInt("variantHeight").takeIf { it > 0 },
                        streamFraction = if (o.has("streamFraction")) o.getDouble("streamFraction").toFloat() else null,
                        headers = o.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } }.orEmpty(),
                        headersHost = o.optStringOrNull("headersHost"),
                    )
                }.getOrNull()
            }
        }

        private fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
    }
}
