package com.gtarayici.browser.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.gtarayici.browser.diagnostics.Diagnostics
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.isSuccess

/** Resimdeki yazıyı okuma penceresinin durumu. */
sealed interface ImageTextState {
    data object Working : ImageTextState
    data class Done(val text: String) : ImageTextState
    data object Empty : ImageTextState
    data object Failed : ImageTextState
}

/**
 * Resimdeki yazıyı okur. Tanıma tamamen telefonda yapılır (ML Kit'in uygulamayla gelen modeli); resim hiçbir yere
 * gönderilmez. ML Kit'in kullanım ölçümü manifestte kapatılmıştır ve kitaplık ancak ilk kullanımda yüklenir.
 */
class ImageText(private val context: Context, private val client: Client) {
    private val recognizer by lazy {
        MlKit.initialize(context)
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun read(url: String, page: String, private: Boolean): ImageTextState = withContext(Dispatchers.IO) {
        runCatching {
            val image = decode(load(url, page, private))
            val text = joinLines(recognizer.process(InputImage.fromBitmap(image, 0)).await().textBlocks.map { block -> block.lines.map(Text.Line::getText) })
            Diagnostics.log("resimdeki yazı okundu (${image.width}x${image.height}, ${text.length} harf)", "yazı")
            if (text.isBlank()) ImageTextState.Empty else ImageTextState.Done(text)
        }.getOrElse {
            Diagnostics.error("resimdeki yazı", it)
            ImageTextState.Failed
        }
    }

    private fun load(url: String, page: String, private: Boolean): ByteArray {
        if (url.startsWith("data:")) {
            val (head, data) = url.removePrefix("data:").split(',', limit = 2)
            return if (head.endsWith(";base64")) Base64.decode(Uri.decode(data), Base64.DEFAULT) else Uri.decode(data).toByteArray()
        }
        require(url.startsWith("https://") || url.startsWith("http://")) { "bu adresten okunamaz" }
        // Sayfanın oturumuyla istenir: giriş isteyen sitelerdeki resimler de okunsun. Çoğu zaten önbellektedir.
        val request = Request(url, cookiePolicy = Request.CookiePolicy.INCLUDE, referrerUrl = page.takeIf { it.startsWith("http") }, private = private)
        client.fetch(request).use { response ->
            check(response.isSuccess) { "sunucu yanıtı ${response.status}" }
            return response.body.useStream { limited(it) }
        }
    }

    private fun limited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            check(out.size() + n <= MAX_BYTES) { "resim çok büyük" }
            out.write(buffer, 0, n)
        }
    }

    private fun decode(bytes: ByteArray): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val long = max(info.size.width, info.size.height)
        // Büyük fotoğraf belleği doldurmasın; küçük resimdeki harfler de tanınacak boya gelsin.
        val scale = when {
            long > LONGEST -> LONGEST.toDouble() / long
            long < SMALL -> 2.0
            else -> 1.0
        }
        if (scale != 1.0) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(32), (info.size.height * scale).toInt().coerceAtLeast(32))
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { next ->
        addOnSuccessListener { next.resume(it) }
        addOnFailureListener { next.resumeWithException(it) }
        addOnCanceledListener { next.cancel() }
    }

    // --- çeviri: metin sayfa olarak açılır, sayfa çevirisi (cihazda) onu çevirir ---

    private val page by lazy { File(File(context.filesDir, com.gtarayici.browser.reading.SavedPages.FOLDER).apply { mkdirs() }, PAGE) }

    suspend fun writePage(text: String, title: String): Unit = withContext(Dispatchers.IO) { page.writeText(html(text, title)) }

    fun pageUri(): String? = page.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }

    companion object {
        /** Metin sayfasını açan iç adres (dosyaya Components.interceptSaved çevirir). */
        const val ADDRESS = "gtarayici-metin:sayfa"
        const val PAGE = "metin~resimdeki-yazi.html"
        private const val MAX_BYTES = 40 * 1024 * 1024
        private const val LONGEST = 2560
        private const val SMALL = 700

        /** Satır sonunda bölünen sözcükler ve cümleler birleşir; madde işaretli ya da kısa satırlar ayrı kalır. */
        internal fun joinLines(blocks: List<List<String>>): String = blocks.map { lines ->
            val longest = lines.maxOfOrNull { it.length } ?: 0
            buildString {
                lines.map(String::trim).filter(String::isNotEmpty).forEachIndexed { i, line ->
                    val before = lastOrNull()
                    when {
                        i == 0 -> append(line)
                        before == '-' && length > 1 && this[length - 2].isLetter() && line.first().isLowerCase() -> { setLength(length - 1); append(line) }
                        line.first() in "•-–*·" || line.first().isDigit() -> append('\n').append(line)
                        // Önceki satır bloğun genişliğini doldurduysa cümle sürüyordur.
                        lines[i - 1].length >= longest * 0.6 && before !in setOf('.', '!', '?', ':') -> append(' ').append(line)
                        else -> append('\n').append(line)
                    }
                }
            }
        }.filter(String::isNotBlank).joinToString("\n\n")

        internal fun html(text: String, title: String): String {
            fun safe(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            // Dil bilerek yazılmaz: çeviri motoru metnin dilini kendi bulur.
            return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>${safe(title)}</title><style>:root{color-scheme:light dark}body{font:1.15rem/1.6 system-ui,sans-serif;max-width:40rem;margin:auto;padding:1.5rem}</style></head><body>" +
                text.split("\n\n").joinToString("") { "<p>${safe(it).replace("\n", "<br>")}</p>" } + "</body></html>"
        }
    }
}
