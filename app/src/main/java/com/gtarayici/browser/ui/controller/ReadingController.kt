package com.gtarayici.browser.ui.controller

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.reading.Article
import com.gtarayici.browser.reading.Highlights
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.EngineView

/** Sayfayı "Sonra oku" listesine kaydetme, sesli okuma, tam sayfa ekran görüntüsü ve PDF. */
class ReadingController(
    private val components: Components,
    private val activity: FragmentActivity,
    private val tab: () -> SessionState?,
    /** İş başlamadan önce (açık menü kapanır). */
    private val onStart: () -> Unit,
    private val engineView: () -> EngineView?,
    private val openReadingList: () -> Unit,
) {
    private val messenger get() = components.messenger
    private val scope get() = activity.lifecycleScope

    fun saveForLater() {
        onStart()
        val tab = tab() ?: return
        val session = tab.engineState.engineSession ?: return
        scope.launch {
            val extracted = components.resourceScanner.article(session)
            val saved = extracted?.let { components.readingList.save(it, tab.content.url) }
            if (saved == null) {
                messenger.warning(UiText.res(R.string.reading_no_article))
            } else {
                messenger.success(UiText.res(R.string.reading_saved), MessageAction(UiText.res(R.string.reading_open_list)) { openReadingList() })
            }
        }
    }

    /** Sayfayı olduğu gibi (resimleri ve düzeniyle) saklar; sonra internetsiz açılır. */
    fun savePage() {
        onStart()
        val tab = tab() ?: return
        val session = tab.engineState.engineSession ?: return
        val url = (tab as? mozilla.components.browser.state.state.TabSessionState)?.readerState?.takeIf { it.active }?.activeUrl ?: tab.content.url
        val title = tab.content.title
        messenger.info(UiText.res(R.string.saved_page_working))
        components.applicationScope.launch {
            val pages = components.savedPages
            val temp = pages.newTemp()
            val started = System.currentTimeMillis()
            val page = if (components.resourceScanner.savePage(session, temp)) pages.add(temp, url, title) else null
            if (page == null) {
                temp.delete()
                Diagnostics.log("sayfa saklanamadı", "sayfa")
                messenger.error(UiText.res(R.string.saved_page_failed))
            } else {
                Diagnostics.log("sayfa saklandı (${page.bytes / 1024} KB, ${System.currentTimeMillis() - started} ms)", "sayfa")
                messenger.success(
                    UiText.res(R.string.saved_page_done, android.text.format.Formatter.formatShortFileSize(activity, page.bytes)),
                    MessageAction(UiText.res(R.string.reading_open_list)) { openReadingList() },
                )
            }
        }
    }

    fun readAloud() {
        onStart()
        val tab = tab() ?: return
        val session = tab.engineState.engineSession ?: return
        scope.launch {
            val extracted = components.resourceScanner.article(session)
            val article = extracted?.let { Article.fromExtraction(it, tab.content.url, "page", System.currentTimeMillis()) }
            if (article == null) messenger.warning(UiText.res(R.string.reading_no_article)) else speak(article)
        }
    }

    /** Açık olan "Öne çıkanlar" penceresi: yazı ve seçilen cümleler. */
    var highlights by mutableStateOf<Pair<Article, List<String>>?>(null)
        private set

    fun showHighlights() {
        onStart()
        val tab = tab() ?: return
        val session = tab.engineState.engineSession ?: return
        scope.launch {
            val article = components.resourceScanner.article(session)?.let { Article.fromExtraction(it, tab.content.url, "page", System.currentTimeMillis()) }
            val sentences = article?.let { withContext(Dispatchers.Default) { Highlights.of(it) } }.orEmpty()
            when {
                article == null -> messenger.warning(UiText.res(R.string.reading_no_article))
                sentences.isEmpty() -> messenger.info(UiText.res(R.string.highlights_short))
                else -> highlights = article to sentences
            }
        }
    }

    fun closeHighlights() {
        highlights = null
    }

    fun copyHighlights(text: String) {
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
        closeHighlights()
        messenger.info(UiText.res(R.string.image_text_copied))
    }

    fun speak(article: Article, from: Int = 0) {
        components.speaker.start(article, from)
        if (components.speaker.unavailable) messenger.error(UiText.res(R.string.speaker_unavailable))
    }

    /** Android'in yazdırma penceresi (yazıcıya gönder ya da "PDF olarak kaydet"). */
    fun print() {
        onStart()
        val session = tab()?.engineState?.engineSession ?: return
        runCatching { session.requestPrintContent() }.onFailure {
            Diagnostics.error("print", it)
            messenger.error(UiText.res(R.string.print_failed))
        }
    }

    fun saveAsPdf() {
        onStart()
        val session = tab()?.engineState?.engineSession ?: return
        messenger.info(UiText.res(R.string.pdf_saving))
        runCatching { session.requestPdfToDownload() }.onFailure {
            Diagnostics.error("pdf", it)
            messenger.error(UiText.res(R.string.pdf_failed))
        }
    }

    /** Sayfanın tamamının görüntüsü (çok uzun sayfalarda motor sınırlar); olmazsa görünen kısım. */
    fun captureFullPage() {
        onStart()
        val view = engineView() ?: return
        messenger.info(UiText.res(R.string.screenshot_working))
        val onBitmap: (Bitmap?) -> Unit = { bitmap ->
            if (bitmap == null) {
                messenger.error(UiText.res(R.string.screenshot_failed))
            } else {
                scope.launch {
                    val uri = withContext(Dispatchers.IO) { save(bitmap) }
                    if (uri == null) {
                        messenger.error(UiText.res(R.string.screenshot_failed))
                    } else {
                        messenger.success(UiText.res(R.string.screenshot_saved), MessageAction(UiText.res(R.string.action_share)) { share(uri) })
                    }
                }
            }
        }
        runCatching {
            view.captureFullPage { full -> if (full != null) onBitmap(full) else view.captureThumbnail(onBitmap) }
        }.onFailure {
            Diagnostics.error("ekran görüntüsü", it)
            view.captureThumbnail(onBitmap)
        }
    }

    private fun save(bitmap: Bitmap): Uri? = runCatching {
        val resolver = activity.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "g-tarayici-${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/G-Tarayıcı")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) } ?: return null
        uri
    }.onFailure { Diagnostics.error("ekran görüntüsü", it) }.getOrNull()

    private fun share(uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, null))
    }

    private companion object {
        const val JPEG_QUALITY = 90
    }
}
