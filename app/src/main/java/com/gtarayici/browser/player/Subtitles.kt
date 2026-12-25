package com.gtarayici.browser.player

import org.json.JSONObject

/** Videonun dışarıdan yüklenen altyazısı (YouTube'un ya da sayfanın verdiği). Yayının içindeki altyazılar bunlara dahil değildir. */
data class Subtitle(
    val url: String,
    /** Gösterilecek ad; bilinmiyorsa null. */
    val name: String?,
    /** Dil kodu ("tr", "en"…); bilinmiyorsa null. */
    val language: String?,
    /** Konuşmadan kendiliğinden üretilmiş. */
    val automatic: Boolean = false,
    /** Başka dildeki altyazıdan Türkçeye çevrilmiş. */
    val translated: Boolean = false,
    val referer: String? = null,
)

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/** Altyazı dosyalarını okur: YouTube'un json3 biçimi, WebVTT ve SRT (saf, sınanabilir). */
object SubtitleParser {
    private val TIME = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
    private val TAG = Regex("<[^>]*>|\\{\\\\[^}]*\\}")

    fun parse(text: String): List<SubtitleCue> {
        val body = text.trimStart('\uFEFF', ' ', '\n', '\r')
        val cues = when {
            body.startsWith("{") -> runCatching { json3(JSONObject(body)) }.getOrDefault(emptyList())
            // Yayının içinden kopmuş altyazı parçası: zamanı videonun zamanı değildir.
            body.startsWith("WEBVTT") && "X-TIMESTAMP-MAP" in body.take(400) -> emptyList()
            else -> blocks(body)
        }
        return cues.filter { it.text.isNotBlank() && it.endMs > it.startMs }.sortedBy { it.startMs }
    }

    private fun json3(json: JSONObject): List<SubtitleCue> {
        val events = json.optJSONArray("events") ?: return emptyList()
        val cues = (0 until events.length()).mapNotNull { events.optJSONObject(it) }.mapNotNull { event ->
            val segments = event.optJSONArray("segs") ?: return@mapNotNull null
            // "aAppend" kayan satırın yalnızca satır sonudur.
            if (event.optInt("aAppend") == 1) return@mapNotNull null
            val text = (0 until segments.length()).joinToString("") { segments.optJSONObject(it)?.optString("utf8").orEmpty() }.trim()
            val start = event.optLong("tStartMs")
            if (text.isEmpty()) null else SubtitleCue(start, start + event.optLong("dDurationMs"), text)
        }
        // Kendiliğinden üretilen altyazıda satırlar üst üste biner; her satır sıradaki başlayınca biter.
        return cues.mapIndexed { i, cue ->
            val next = cues.getOrNull(i + 1)?.startMs
            if (next != null && next > cue.startMs && next < cue.endMs) cue.copy(endMs = next) else cue
        }
    }

    private fun blocks(body: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        var time: LongRange? = null
        val lines = mutableListOf<String>()
        fun flush() {
            time?.let { cues += SubtitleCue(it.first, it.last, clean(lines.joinToString("\n"))) }
            time = null
            lines.clear()
        }
        body.lineSequence().forEach { raw ->
            val line = raw.trim()
            val found = TIME.find(line)
            when {
                found != null -> {
                    flush()
                    val g = found.groupValues
                    time = ms(g, 1)..ms(g, 5)
                }
                line.isEmpty() -> flush()
                time != null -> lines += line
            }
        }
        flush()
        // Önizleme küçük resimlerinin listesi de .vtt'dir; altyazı değildir.
        return if (cues.any { "#xywh=" in it.text }) emptyList() else cues
    }

    private fun ms(g: List<String>, at: Int): Long =
        ((g[at].toLongOrNull() ?: 0) * 3600 + g[at + 1].toLong() * 60 + g[at + 2].toLong()) * 1000 + g[at + 3].padEnd(3, '0').toLong()

    private fun clean(text: String) = text.replace(TAG, "")
        .replace("&nbsp;", " ").replace("&lrm;", "").replace("&rlm;", "")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

    /** [positionMs] anında gösterilecek yazı; yoksa null. */
    fun at(cues: List<SubtitleCue>, positionMs: Long): String? =
        cues.filter { positionMs >= it.startMs && positionMs < it.endMs }.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.text }
}

/** Hangi altyazıların sunulacağı ve video açılınca hangisinin gösterileceği (saf, sınanabilir). */
object SubtitleChooser {
    /** Kullanıcı henüz seçim yapmadı. */
    const val AUTO = "auto"
    const val OFF = "off"
    private const val TRANSLATE = "&tlang=tr"

    fun isTurkish(language: String?) = language != null && language.substringBefore('-').equals("tr", ignoreCase = true)

    /** YouTube altyazıları: Türkçe yoksa başka dildekinin otomatik Türkçe çevirisi en öne eklenir. */
    fun withTranslation(found: List<Subtitle>): List<Subtitle> {
        val ordered = found.sortedWith(compareBy({ !isTurkish(it.language) }, { it.automatic }))
        if (ordered.any { isTurkish(it.language) }) return ordered
        val manual = ordered.filter { !it.automatic }
        val base = manual.firstOrNull { it.language?.startsWith("en") == true } ?: manual.firstOrNull() ?: ordered.firstOrNull() ?: return ordered
        return listOf(base.copy(url = base.url + TRANSLATE, name = null, language = "tr", automatic = false, translated = true)) + ordered
    }

    /** Çevirinin yapıldığı özgün altyazı; çeviri alınamazsa bu gösterilir. */
    fun original(list: List<Subtitle>, translated: Subtitle): Subtitle? = list.firstOrNull { it.url + TRANSLATE == translated.url }

    /**
     * [wanted]: son seçilen dil, [OFF] ya da [AUTO]. Seçim yapılmadıysa yabancı dildeki videonun Türkçe altyazısı açılır
     * (otomatik çeviri yalnızca istenince: YouTube bu istekleri sık sık sınırlar); konuşma Türkçeyse (Türkçe altyazı konuşmadan üretilmişse) açılmaz.
     */
    fun initial(list: List<Subtitle>, wanted: String): Subtitle? = when (wanted) {
        OFF -> null
        AUTO -> list.firstOrNull { isTurkish(it.language) && !it.automatic && !it.translated }
            ?.takeIf { list.none { other -> other.automatic && isTurkish(other.language) } }
        else -> list.firstOrNull { it.language.equals(wanted, ignoreCase = true) }
            ?: list.firstOrNull { it.language?.substringBefore('-') == wanted.substringBefore('-') }
    }
}
