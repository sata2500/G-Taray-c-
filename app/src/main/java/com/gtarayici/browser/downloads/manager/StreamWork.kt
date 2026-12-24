package com.gtarayici.browser.downloads.manager

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Bir akış indirmesinin çalışma klasörü. Parçalar geldikçe izin dosyasına eklenir ve nereye kadar yazıldığı yanına not
 * edilir; duraklatma, bağlantı kopması ya da uygulamanın kapanması yalnızca o an inmekte olan parçaları kaybettirir.
 *
 * Akışların adresleri çoğu zaman imzalıdır ve bir süre sonra geçersiz olur. Parça "izin yok/bulunamadı" derse liste
 * asıl adresinden yeniden alınır ve taze parça adresleriyle kaldığı yerden sürülür.
 */
class StreamWork(val dir: File) {
    data class Result(val video: File, val audio: File?, val resolved: HlsDownloader.Resolved)

    private data class Mark(val signature: String, val segments: Int, val bytes: Long)

    /** Sürdürülecek bir şey var mı? */
    val started: Boolean get() = File(dir, "video.durum").exists()

    fun clear() {
        dir.deleteRecursively()
    }

    suspend fun fetch(
        hls: HlsDownloader,
        url: String,
        context: RequestContext,
        wanted: String?,
        wantedHeight: Int?,
        parallel: Int,
        /** Tamamlanmamış parçalarla birlikte inen bayt. */
        onLive: (Long) -> Unit = {},
        onProgress: (fraction: Float, bytes: Long) -> Unit,
    ): Result {
        dir.mkdirs()
        var last = -1L
        var idle = 0
        while (true) {
            val resolved = hls.resolve(url, context, wanted, wantedHeight)
            val video = File(dir, "video.${extension(resolved.media, resolved.webm)}")
            val audio = resolved.audio?.let { File(dir, "audio.${extension(it, resolved.webm)}") }
            val total = resolved.media.segments.size + (resolved.audio?.segments?.size ?: 0)
            var bytes = 0L
            val lines = if (idle == MAX_IDLE - 1) 1 else parallel
            try {
                val videoBytes = track(hls, resolved.media, resolved.variant, context, video, "video", lines, onLive) { done, size ->
                    bytes = size
                    onProgress(done.toFloat() / total, size)
                }
                val sound = resolved.audio
                if (audio != null && sound != null) {
                    track(hls, sound, null, context, audio, "audio", lines, { onLive(videoBytes + it) }) { done, size ->
                        bytes = videoBytes + size
                        onProgress((resolved.media.segments.size + done).toFloat() / total, bytes)
                    }
                }
                return Result(video, audio, resolved)
            } catch (e: SegmentedDownloader.HttpStatusException) {
                if (e.status !in EXPIRED) throw e
                // Sıradaki parçanın bağlantısı geç kalıp ötekiler ileriki parçaları alırken de süre dolabilir. Bu yüzden
                // ilerleme olmayınca hemen vazgeçilmez; son deneme tek bağlantıyladır, onda ilk istek hep sıradaki parçadır.
                // O da ilerlemiyorsa sorun adresin süresi değildir.
                if (bytes > last) idle = 0 else if (++idle >= MAX_IDLE) throw e
                last = maxOf(last, bytes)
            }
        }
    }

    private suspend fun track(
        hls: HlsDownloader,
        media: HlsPlaylist.Media,
        variant: HlsPlaylist.Variant?,
        context: RequestContext,
        file: File,
        name: String,
        parallel: Int,
        onLive: (Long) -> Unit,
        onSegment: (Int, Long) -> Unit,
    ): Long {
        val note = File(dir, "$name.durum")
        val signature = "${media.segments.size}/${media.duration.toLong()}/${variant?.height}/${variant?.bandwidth}/${file.name}"
        val saved = read(note)?.takeIf { it.signature == signature && it.segments <= media.segments.size && file.length() >= it.bytes }
        if (saved == null) note.delete()
        RandomAccessFile(file, "rw").use { it.setLength(saved?.bytes ?: 0) }
        val from = saved?.segments ?: 0
        var bytes = saved?.bytes ?: 0
        onSegment(from, bytes)
        onLive(bytes)
        if (from >= media.segments.size) return bytes
        FileOutputStream(file, true).use { out ->
            hls.download(media, context, out, parallel, from, bytes, onLive) { done, size ->
                bytes = size
                // Tek büyük dosya akarken (done = 0) yarım parça sürdürülemez; not yalnızca biten parçalar içindir.
                if (done > 0) write(note, Mark(signature, done, size))
                onSegment(done, size)
            }
        }
        return bytes
    }

    private fun read(note: File): Mark? = runCatching {
        val lines = note.readLines()
        Mark(lines[0], lines[1].toInt(), lines[2].toLong())
    }.getOrNull()

    /** Not önce geçici dosyaya yazılır; yarıda kesilen yazma eski notu bozmaz. */
    private fun write(note: File, mark: Mark) {
        val temp = File(dir, note.name + ".tmp")
        temp.writeText("${mark.signature}\n${mark.segments}\n${mark.bytes}")
        if (!temp.renameTo(note)) throw IOException("Akışın durumu kaydedilemedi")
    }

    private fun extension(media: HlsPlaylist.Media, webm: Boolean) = when {
        webm -> "webm"
        media.initUrl != null || media.segments.any { it.range != null } && !media.segments.first().url.substringBefore('?').endsWith(".ts") || media.whole -> "mp4"
        else -> "ts"
    }

    private companion object {
        const val MAX_IDLE = 3
        val EXPIRED = setOf(401, 403, 404, 410)
    }
}
