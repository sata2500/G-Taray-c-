package com.gtarayici.browser.feed

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Haber görselleri için küçük yükleyici.
 *
 * - Görsel gösterileceği boyuta küçültülerek açılır; bellekte en çok ~24 MB tutulur (haberler ekranda değilken ~5 MB).
 * - Küçültülmüş hali WebP olarak diske de yazılır (en çok [DISK_BYTES]): uygulama yeniden açıldığında aynı görsel
 *   tekrar indirilmez. Yavaş ya da kotalı bağlantıda en çok veri buradan kazanılır.
 * - Çerez gönderilmez; aynı anda en çok [PARALLEL] görsel indirilir.
 */
class FeedImages(context: Context, private val client: Client) {
    private val memory = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    /** İndirilemeyen görsel → ne zaman denendi. Bağlantı kopukken başarısız olanlar bir süre sonra yeniden denenir. */
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val dir = File(context.cacheDir, "feed-images")
    private val gate = Semaphore(PARALLEL)
    @Volatile private var writes = 0

    /** Bellekte hazır görsel (ekrana ilk çizimde boş kutu görünmesin diye). */
    fun cached(url: String, targetPx: Int): ImageBitmap? = memory.get(key(url, targetPx))

    /** Haberler ekrandan gidince yalnızca son görülenler kalır; dönünce diskten açılır. */
    fun trimMemory() = memory.trimToSize(KEPT_BYTES)

    fun hasFailed(url: String): Boolean {
        val at = failed[url] ?: return false
        if (android.os.SystemClock.elapsedRealtime() - at < RETRY_MS) return true
        failed.remove(url)
        return false
    }

    suspend fun load(url: String, targetPx: Int): ImageBitmap? {
        val key = key(url, targetPx)
        memory.get(key)?.let { return it }
        if (hasFailed(url)) return null
        return withContext(Dispatchers.IO) {
            val file = File(dir, hash(key) + ".webp")
            val fromDisk = if (file.isFile) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null
            if (fromDisk != null) {
                file.setLastModified(System.currentTimeMillis())
                return@withContext fromDisk.asImageBitmap().also { memory.put(key, it) }
            }
            val bitmap = gate.withPermit { download(url, bucket(targetPx)) }
            if (bitmap == null) {
                failed[url] = android.os.SystemClock.elapsedRealtime()
                return@withContext null
            }
            store(file, bitmap)
            bitmap.asImageBitmap().also { memory.put(key, it) }
        }
    }

    private fun download(url: String, targetPx: Int): Bitmap? = runCatching {
        val headers = MutableHeaders().apply { set("Accept", "image/avif,image/webp,image/*;q=0.8") }
        val request = Request(
            url = url,
            headers = headers,
            connectTimeout = 10L to TimeUnit.SECONDS,
            readTimeout = 20L to TimeUnit.SECONDS,
            redirect = Request.Redirect.FOLLOW,
            cookiePolicy = Request.CookiePolicy.OMIT,
        )
        val bytes = client.fetch(request).use { response ->
            if (response.status !in 200..299) return@runCatching null
            response.body.useStream { stream -> readCapped(stream, MAX_BYTES) }
        } ?: return@runCatching null
        decodeScaled(bytes, targetPx)
    }.getOrNull()

    /** Görseli genişliği en az [targetPx] kalacak biçimde küçültür (önce 2'nin katlarıyla, sonra tam boya). */
    private fun decodeScaled(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // Çok küçük görseller (izleme pikselleri, simgeler) habere görsel sayılmaz.
        if (bounds.outWidth < MIN_SIDE || bounds.outHeight < MIN_SIDE) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        if (decoded.width <= targetPx * 5 / 4) return decoded
        val height = (decoded.height.toLong() * targetPx / decoded.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(decoded, targetPx, height, true).also { if (it !== decoded) decoded.recycle() }
    }

    private fun store(file: File, bitmap: Bitmap) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.outputStream().use { out ->
                @Suppress("DEPRECATION")
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                bitmap.compress(format, 80, out)
            }
            tmp.renameTo(file)
            if (++writes % 20 == 1) trim()
        }
    }

    /** Disk önbelleği sınırı aşarsa en uzun süredir kullanılmayan görseller silinir. */
    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_BYTES) return
        for (file in files.sortedBy { it.lastModified() }) {
            total -= file.length()
            file.delete()
            if (total <= DISK_BYTES * 3 / 4) break
        }
    }

    /** "Okuma geçmişini sıfırla" ile görsel önbelleği de silinir. */
    suspend fun clear() {
        withContext(Dispatchers.IO) {
            memory.evictAll()
            failed.clear()
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun key(url: String, targetPx: Int) = "${bucket(targetPx)}|$url"

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val PARALLEL = 4
        const val KEPT_BYTES = 5 * 1024 * 1024
        const val RETRY_MS = 2 * 60_000L
        const val MAX_BYTES = 6 * 1024 * 1024
        const val DISK_BYTES = 30L * 1024 * 1024
        const val MIN_SIDE = 48

        /** Az sayıda boy: küçük resim ve büyük kart aynı görseli ayrı ayrı küçültüp saklamasın. */
        fun bucket(px: Int): Int = when {
            px <= 280 -> 280
            px <= 560 -> 560
            else -> 1080
        }

        fun readCapped(stream: java.io.InputStream, max: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > max) return null
            }
            return out.toByteArray()
        }
    }
}
