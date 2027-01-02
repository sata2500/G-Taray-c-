package com.gtarayici.browser.ui.components

import com.gtarayici.browser.R

/**
 * Sayfanın türü: menü, o sayfada işe yarayan araçları kendiliğinden öne alır. Türü sayfanın kendi işaretlerinden
 * helper/gestures.js çıkarır (adres ya da içerik hiçbir yere gönderilmez, saklanmaz).
 *
 * [tools] önem sırasıyladır; ilk ikisi menünün üstünde geniş düğme olur ([wide] kadar).
 */
enum class PageKind(val key: String, val title: Int, val tools: List<String>, val wide: Int = 2) {
    RECIPE("recipe", R.string.menu_kind_recipe, listOf("save_page", "read_aloud", "pdf", "print", "save_later")),
    PRODUCT("product", R.string.menu_kind_product, listOf("watch", "save_later", "screenshot", "copy_link", "find")),
    FILES("files", R.string.menu_kind_files, listOf("page_files", "find", "copy_link", "save_later"), wide = 1),
    DISCUSSION("discussion", R.string.menu_kind_discussion, listOf("find", "highlights", "save_page", "watch", "pdf"), wide = 0),
    ARTICLE("article", R.string.menu_kind_article, listOf("highlights", "pdf", "read_aloud", "save_later", "save_page", "find")),
    VIDEO("video", R.string.menu_kind_video, listOf("page_files", "save_later", "copy_link", "open_app"), wide = 0),
    APP("app", R.string.menu_kind_app, listOf("install", "desktop", "find", "copy_link"), wide = 0),
    OTHER("", R.string.menu_group_page, emptyList(), wide = 0),
    ;

    companion object {
        /** Sayfanın bildirdiği tür; bildirim yoksa motorun "okunabilir yazı" bulgusuna ve videoya bakılır. */
        fun of(reported: String, readable: Boolean, video: Boolean, installable: Boolean): PageKind {
            val known = entries.firstOrNull { it.key.isNotEmpty() && it.key == reported }
            return when {
                // Yazının içindeki küçük bir video sayfayı video sayfası yapmaz.
                known != null && !(known == VIDEO && readable && !video) -> known
                readable -> ARTICLE
                video -> VIDEO
                installable -> APP
                else -> OTHER
            }
        }
    }
}

/**
 * Hangi sayfa türünde hangi aracın kaç kez kullanıldığı (ör. "article:pdf=4"). Sık kullanılan araç o türde öne geçer.
 * Site adı tutulmaz.
 */
internal object MenuUsage {
    private const val MAX = 20

    fun parse(text: String): Map<String, Int> = text.split(',').mapNotNull { part ->
        val (name, count) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        count.toIntOrNull()?.let { name to it.coerceIn(0, MAX) }
    }.toMap()

    fun add(text: String, kind: PageKind, item: String): String {
        val counts = parse(text).toMutableMap()
        val name = "${kind.key}:$item"
        counts[name] = (counts[name] ?: 0) + 1
        // Tavana ulaşınca hepsi yarıya iner; eski alışkanlık yenisinin önünü kapatmaz.
        val kept = if (counts.getValue(name) > MAX) counts.mapValues { it.value / 2 } else counts
        return kept.filterValues { it > 0 }.entries.joinToString(",") { "${it.key}=${it.value}" }
    }

    /**
     * Menüde gösterilecek sayfa araçları: önce türün önerileri ve o türde sık kullanılanlar, yer kalırsa kullanıcının
     * seçtikleri. [available] o sayfada gerçekten kullanılabilenlerdir.
     */
    fun order(kind: PageKind, usage: Map<String, Int>, pins: List<String>, available: Set<String>): List<String> {
        fun used(id: String) = usage["${kind.key}:$id"] ?: 0
        val suggested = kind.tools.mapIndexed { index, id -> id to (kind.tools.size - index) + minOf(used(id), MAX / 2) * USE_WEIGHT }
        // Öneride olmayan bir araç, birkaç kez kullanılınca kendiliğinden listeye girer.
        val learned = available.filter { it !in kind.tools && used(it) >= LEARN_AFTER }.map { it to used(it) * USE_WEIGHT }
        return ((suggested + learned).filter { it.first in available }.sortedByDescending { it.second }.map { it.first } + pins.filter { it in available }).distinct()
    }

    private const val USE_WEIGHT = 1
    private const val LEARN_AFTER = 3
}
