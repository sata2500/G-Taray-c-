package com.gtarayici.browser.media

import android.annotation.SuppressLint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException

/**
 * Ayrı indirilen görüntü ve ses izlerini yeniden kodlamadan tek bir MP4'te birleştirir.
 *
 * Örnekler zaman sırasına göre iç içe yazılır (önce tüm görüntü, sonra tüm ses değil): oynatıcılar dosyada ileri geri
 * atlamadan okur, birleştirme de ilerleme yüzdesi verebilir.
 *
 * MediaMuxer her örneği ayrı ayrı yazar. Çıktı uygulamanın kendi alanındaki bir dosyaysa ([File]) bu hızlıdır;
 * İndirilenler'deki bir MediaStore kaydına ([FileDescriptor]) yazmak her örnekte sistemin dosya hizmetinden geçtiği
 * için büyük videolarda dakikalar sürer. Bu yüzden İndirilenler'e gidecek dosyalar önce kendi alanda birleştirilir.
 */
object TrackMuxer {
    fun mux(videoFile: File, audioFile: File, output: File, onProgress: (Float) -> Unit = {}, isActive: () -> Boolean = { true }) =
        run(MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), videoFile, audioFile, onProgress, isActive)

    fun mux(videoFile: File, audioFile: File, output: FileDescriptor, onProgress: (Float) -> Unit = {}, isActive: () -> Boolean = { true }) =
        run(MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), videoFile, audioFile, onProgress, isActive)

    /** VP8/VP9 + Opus/Vorbis izleri (WebM) için. */
    fun muxWebm(videoFile: File, audioFile: File, output: File, onProgress: (Float) -> Unit = {}, isActive: () -> Boolean = { true }) =
        run(MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM), videoFile, audioFile, onProgress, isActive)

    /** Yeniden paketlenen dosya: görüntüsü var mı, süresi kaç saniye. */
    data class Remuxed(val hasVideo: Boolean, val seconds: Double)

    /**
     * Tek dosyadaki görüntü ve sesi yeniden kodlamadan düzgün bir MP4'e aktarır (parça parça birleştirilmiş .ts ya da
     * fMP4 dosyaları oynatıcılarda ileri sarılamayabilir). Desteklenmeyen bir iz varsa hata verir.
     */
    fun remux(input: File, output: File, isActive: () -> Boolean = { true }): Remuxed {
        val probe = MediaExtractor()
        val sources = try {
            probe.setDataSource(input.absolutePath)
            val types = (0 until probe.trackCount).map { probe.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
            listOf("video/", "audio/").filter { prefix -> types.any { it.startsWith(prefix) } }.map { input to it }
        } finally {
            probe.release()
        }
        if (sources.isEmpty()) error("Dosyada görüntü ya da ses yok")
        val end = run(MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), sources, {}, isActive)
        return Remuxed(sources.any { it.second == "video/" }, end / 1_000_000.0)
    }

    private class Track(val extractor: MediaExtractor, var output: Int = -1, var duration: Long = 0, var done: Boolean = false) {
        var adts = false
        var rate = 1
        var last = -1L
    }

    private const val IS_ADTS = "is-adts"

    /**
     * Android, TS akışındaki sesi birkaç kareyi bir arada ve ADTS başlıklarıyla verir. MP4'te her kare ayrı ve başlıksız
     * durur; olduğu gibi yazılırsa ses oynatıcılarda bozuk çıkar. Karelerin (başlangıç, uzunluk) yerleri; [data] ADTS
     * değilse boş.
     */
    internal fun adtsFrames(data: ByteArray, size: Int): List<Pair<Int, Int>> {
        val frames = mutableListOf<Pair<Int, Int>>()
        var at = 0
        while (at < size) {
            fun byte(i: Int) = data[at + i].toInt() and 0xFF
            if (at + 7 > size || byte(0) != 0xFF || byte(1) and 0xF6 != 0xF0) return emptyList()
            val length = (byte(3) and 3 shl 11) or (byte(4) shl 3) or (byte(5) shr 5)
            val header = if (byte(1) and 1 == 1) 7 else 9
            if (length <= header || at + length > size) return emptyList()
            frames += at + header to length - header
            at += length
        }
        return frames
    }

    private fun run(muxer: MediaMuxer, videoFile: File, audioFile: File, onProgress: (Float) -> Unit, isActive: () -> Boolean) {
        run(muxer, listOf(videoFile to "video/", audioFile to "audio/"), onProgress, isActive)
    }

    /** Yazılan izlerin uzunluğunu (mikrosaniye) döndürür. */
    @SuppressLint("WrongConstant")
    private fun run(muxer: MediaMuxer, sources: List<Pair<File, String>>, onProgress: (Float) -> Unit, isActive: () -> Boolean): Long {
        val tracks = mutableListOf<Track>()
        try {
            var bufferSize = 4 * 1024 * 1024
            sources.forEach { (file, prefix) ->
                val track = Track(MediaExtractor()).also { tracks += it }
                track.extractor.setDataSource(file.absolutePath)
                val index = (0 until track.extractor.trackCount).firstOrNull {
                    track.extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix)
                } ?: error("Dosyada ${prefix.trimEnd('/')} izi yok")
                track.extractor.selectTrack(index)
                // Sıfırdan önceki hazırlık kareleri (kodlayıcı gecikmesi) eksi zamanlıdır ve MP4'e yazılamaz: atlanır.
                while (track.extractor.sampleTrackIndex >= 0 && track.extractor.sampleTime < 0) {
                    if (!track.extractor.advance()) break
                }
                val format = track.extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_DURATION)) track.duration = format.getLong(MediaFormat.KEY_DURATION)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                if (format.containsKey(IS_ADTS) && format.getInteger(IS_ADTS) == 1) {
                    track.adts = true
                    format.setInteger(IS_ADTS, 0)
                    track.rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
                }
                track.output = muxer.addTrack(format)
            }
            muxer.start()
            val total = tracks.maxOf { it.duration }.coerceAtLeast(1)
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            var reported = -1
            var samples = 0
            var firstTime = Long.MAX_VALUE
            var lastTime = 0L
            while (true) {
                // Sıradaki örnek, zamanı en erken olan izden alınır.
                val next = tracks.filterNot { it.done }.minByOrNull { it.extractor.sampleTime } ?: break
                val time = next.extractor.sampleTime
                val size = if (time < 0) -1 else next.extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    next.done = true
                    continue
                }
                val flags = if (next.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                val frames = if (next.adts) adtsFrames(buffer.array(), size) else emptyList()
                if (next.adts && frames.isEmpty()) error("Ses kareleri ayrılamadı")
                if (frames.isEmpty()) {
                    info.set(0, size, time, flags)
                    muxer.writeSampleData(next.output, buffer, info)
                    next.last = time
                } else {
                    frames.forEachIndexed { i, (offset, length) ->
                        // Yuvarlama yüzünden iki paketin sınırında zaman geri gitmesin.
                        val at = maxOf(time + i * 1_024_000_000L / next.rate, next.last + 1)
                        info.set(offset, length, at, flags)
                        muxer.writeSampleData(next.output, buffer, info)
                        next.last = at
                    }
                }
                firstTime = minOf(firstTime, time)
                lastTime = maxOf(lastTime, time)
                next.extractor.advance()
                if (++samples % 200 == 0) {
                    if (!isActive()) throw CancellationException("Birleştirme durduruldu")
                    val percent = (time * 100 / total).toInt().coerceIn(0, 100)
                    if (percent != reported) {
                        reported = percent
                        onProgress(percent / 100f)
                    }
                }
            }
            // Bir iz boş kaldıysa (ör. ses hiç okunamadı) sessiz bir video "tamamlandı" sayılmaz.
            if (tracks.any { it.last < 0 }) error("İzlerden biri boş")
            muxer.stop()
            onProgress(1f)
            return (lastTime - firstTime).coerceAtLeast(0)
        } finally {
            tracks.forEach { runCatching { it.extractor.release() } }
            runCatching { muxer.release() }
        }
    }
}
