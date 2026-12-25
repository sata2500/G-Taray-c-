package com.gtarayici.browser.player

import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import org.json.JSONArray

/**
 * YouTube videolarında topluluğun işaretlediği sponsor bölümleri (SponsorBlock). Gizlilik için sunucuya video kimliği
 * değil, yalnızca SHA-256 özetinin ilk 4 karakteri gönderilir; video gelen listeden cihazda seçilir.
 */
object SponsorSegments {
    fun prefix(videoId: String): String =
        MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray()).joinToString("") { "%02x".format(it) }.take(4)

    fun fetch(client: Client, videoId: String): List<LongRange> = runCatching {
        val url = "https://sponsor.ajay.app/api/skipSegments/${prefix(videoId)}?categories=%5B%22sponsor%22%2C%22selfpromo%22%2C%22interaction%22%5D"
        client.fetch(Request(url, connectTimeout = 8L to TimeUnit.SECONDS, readTimeout = 8L to TimeUnit.SECONDS)).use { response ->
            if (response.status == 200) parse(response.body.string(), videoId) else emptyList()
        }
    }.getOrDefault(emptyList())

    fun parse(json: String, videoId: String): List<LongRange> {
        val list = JSONArray(json)
        val entry = (0 until list.length()).map(list::getJSONObject).firstOrNull { it.optString("videoID") == videoId } ?: return emptyList()
        val segments = entry.getJSONArray("segments")
        return (0 until segments.length()).map(segments::getJSONObject)
            .filter { it.optString("actionType", "skip") == "skip" }
            .map { it.getJSONArray("segment") }
            .map { (it.getDouble(0) * 1000).toLong()..(it.getDouble(1) * 1000).toLong() }
            .filter { it.last - it.first > 1000 }
    }

    /** Şu an bir bölümün içindeyse atlanacak konum. */
    fun skipTo(segments: List<LongRange>, positionMs: Long): Long? =
        segments.firstOrNull { positionMs >= it.first && positionMs < it.last - 500 }?.last
}
