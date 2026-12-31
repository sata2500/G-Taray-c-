package com.gtarayici.browser.reading

import android.content.Context
import android.net.Uri
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Olduğu gibi saklanan bir sayfa; belgenin kendisi [SavedPages.file] dosyasındadır. */
data class SavedPage(val id: String, val url: String, val title: String, val savedAt: Long, val bytes: Long) {
    val host: String get() = SavedPages.siteOf(url)
}

/**
 * Olduğu gibi saklanan sayfalar. Her sayfa, resimleri, stilleri ve yazı tipleri içinde olan tek bir HTML dosyasıdır ve
 * uygulamanın kendi klasöründe durur (başka uygulamalar göremez). Belge betik çalıştırmaz, internete bağlanmaz.
 */
class SavedPages(context: Context, scope: CoroutineScope) {
    private val dir by lazy { File(context.filesDir, FOLDER).apply { mkdirs() } }
    private val _items = MutableStateFlow<List<SavedPage>>(emptyList())
    val items: StateFlow<List<SavedPage>> = _items.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            // "Geri al" süresi dolmuş silinenler, yarıda kalmış kayıtlar ve son çevrilen resim yazısı.
            dir.listFiles().orEmpty().filter { it.name.endsWith(TRASH) || it.name.endsWith(PARTIAL) || it.name == com.gtarayici.browser.ocr.ImageText.PAGE }.forEach { it.delete() }
            reload()
        }
    }

    /** Kaydedilirken yazılacak geçici dosya. */
    fun newTemp(): File = File(dir, UUID.randomUUID().toString() + PARTIAL)

    /** Tamamlanan kaydı listeye alır; aynı adresin eski kopyasının yerine geçer. */
    suspend fun add(temp: File, url: String, title: String): SavedPage? = withContext(Dispatchers.IO) {
        val old = find(url)
        val page = SavedPage(UUID.randomUUID().toString(), url, title.ifBlank { siteOf(url) }, System.currentTimeMillis(), temp.length())
        runCatching {
            check(temp.renameTo(file(page))) { "dosya taşınamadı" }
            info(page.id).writeText(
                JSONObject().put("id", page.id).put("url", page.url).put("title", page.title).put("savedAt", page.savedAt).put("bytes", page.bytes).toString(),
            )
            old?.let { file(it).delete(); info(it.id).delete() }
            reload()
            page
        }.onFailure {
            Diagnostics.error("sayfa saklama", it)
            temp.delete()
        }.getOrNull()
    }

    /** Siler; "Geri al" için dosyalar uygulama yeniden açılana kadar kenarda bekler. */
    suspend fun delete(page: SavedPage) = withContext(Dispatchers.IO) {
        listOf(file(page), info(page.id)).forEach { it.renameTo(File(dir, it.name + TRASH)) }
        reload()
    }

    suspend fun restore(page: SavedPage) = withContext(Dispatchers.IO) {
        listOf(file(page), info(page.id)).forEach { File(dir, it.name + TRASH).renameTo(it) }
        reload()
    }

    fun find(url: String): SavedPage? = key(url).let { wanted -> _items.value.firstOrNull { key(it.url) == wanted } }

    fun byId(id: String): SavedPage? = _items.value.firstOrNull { it.id == id }

    /** Sekmede açılacak iç adres (dosyaya Components.interceptSaved çevirir). */
    fun address(page: SavedPage): String = "$SCHEME:${page.id}"

    fun fileUri(page: SavedPage): String = Uri.fromFile(file(page)).toString()

    /** Sekmede açık olan saklanmış sayfa; başka bir adresse null. */
    fun opened(address: String): SavedPage? = idOf(address)?.let(::byId)

    fun file(page: SavedPage) = File(dir, "${page.id}$SEPARATOR${page.host.filter { it.isLetterOrDigit() || it == '.' || it == '-' }}.html")

    private fun info(id: String) = File(dir, "$id.json")

    private fun reload() {
        _items.value = dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { f ->
                runCatching {
                    val o = JSONObject(f.readText())
                    SavedPage(o.getString("id"), o.getString("url"), o.optString("title"), o.optLong("savedAt"), o.optLong("bytes"))
                }.getOrNull()
            }
            .filter { file(it).exists() }
            .sortedByDescending { it.savedAt }
    }

    companion object {
        const val FOLDER = "saklanan"
        /** Saklanan kopyayı açan iç adresin şeması. */
        const val SCHEME = "gtarayici-saklanan"
        private const val SEPARATOR = '~'
        private const val TRASH = ".silinen"
        private const val PARTIAL = ".yarim"

        fun isSaved(address: String): Boolean = idOf(address) != null

        internal fun idOf(address: String): String? =
            if (address.startsWith("file:///") && "/$FOLDER/" in address) name(address)?.substringBefore(SEPARATOR) else null

        /** Saklanan sayfanın ait olduğu site (dosya adından); başka bir adresse null. */
        fun hostOf(address: String): String? =
            if (idOf(address) == null) null else name(address)?.substringAfter(SEPARATOR)?.removeSuffix(".html")?.ifEmpty { null }

        // Adreste ayırıcı kodlanmış olabilir (%7E).
        private fun name(address: String): String? =
            address.substringBefore('#').substringBefore('?').substringAfterLast('/').replace("%7E", "~", ignoreCase = true)
                .takeIf { it.endsWith(".html") && SEPARATOR in it }

        fun siteOf(url: String): String =
            url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').removePrefix("www.").lowercase()

        /** Aynı sayfa sayılan adresler: sayfa içi konum, "www." ve sondaki eğik çizgi önemsizdir. */
        internal fun key(url: String): String =
            url.substringBefore('#').removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
    }
}
