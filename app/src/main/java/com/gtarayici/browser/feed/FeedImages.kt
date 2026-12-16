package com.gtarayici.browser.feed

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import java.util.concurrent.TimeUnit

/**
 * Haber görselleri için küçük yükleyici: bellekte en çok ~16 MB tutar, görseli gösterileceği boyuta küçülterek açar,
 * çerez göndermez. Diske yazmaz; uygulama kapanınca görseller yeniden indirilir.
 */
class FeedImages(private val client: Client) {
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val failed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    fun cached(url: String): ImageBitmap? = cache.get(url)

    suspend fun load(url: String, targetPx: Int): ImageBitmap? {
        cache.get(url)?.let { return it }
        if (url in failed) return null
        return withContext(Dispatchers.IO) {
            val bitmap = runCatching {
                val request = Request(
                    url = url,
                    connectTimeout = 10L to TimeUnit.SECONDS,
                    readTimeout = 15L to TimeUnit.SECONDS,
                    redirect = Request.Redirect.FOLLOW,
                    cookiePolicy = Request.CookiePolicy.OMIT,
                )
                val bytes = client.fetch(request).use { response ->
                    if (response.status !in 200..299) return@runCatching null
                    response.body.useStream { stream -> stream.readNBytesCompat(MAX_BYTES) }
                } ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()
            if (bitmap != null) cache.put(url, bitmap) else failed += url
            bitmap
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > max) return null
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
