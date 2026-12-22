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

    private class Track(val extractor: MediaExtractor, var output: Int = -1, var duration: Long = 0, var done: Boolean = false)

    private fun format0(e: MediaExtractor, i: Int) = e.getTrackFormat(i).toString().take(400)

    /** İzin ilk örneklerinin zamanları (dosya sırasıyla). */
    private fun firstTimes(file: File, index: Int): List<Long> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(index)
            buildList {
                while (size < 8 && extractor.sampleTime >= 0) {
                    add(extractor.sampleTime)
                    if (!extractor.advance()) break
                }
            }
        } finally {
            extractor.release()
        }
    }

    /**
     * Baştaki kaç örnek atlanmalı? Parçalı MP4'lerde sesin sıfırdan önceki hazırlık karelerini Android eksi zaman yerine
     * çok büyük bir sayı (2³² tik, 44,1 kHz'de 27 saat) olarak verir; bunlar yazılırsa dosyanın süresi 27 saat görünür.
     */
    internal fun primingSamples(times: List<Long>): Int {
        val real = times.minOrNull() ?: return 0
        return times.takeWhile { it - real > 3_600_000_000L }.size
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
                // Sesin eksi zamanlı hazırlık kareleri atlanır (bkz. primingSamples).
                android.util.Log.i("GTMUX", "$prefix ilk=${firstTimes(file, index)} ${format0(track.extractor, index)}")
                repeat(primingSamples(firstTimes(file, index))) { track.extractor.advance() }
                val format = track.extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_DURATION)) track.duration = format.getLong(MediaFormat.KEY_DURATION)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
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
                info.set(0, size, time, flags)
                muxer.writeSampleData(next.output, buffer, info)
                firstTime = minOf(firstTime, time)
                lastTime = maxOf(lastTime, time)
                if (samples < 12 || time > 19_500_000) android.util.Log.i("GTMUX", "iz ${next.output} t=$time boy=$size")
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
            muxer.stop()
            onProgress(1f)
            return (lastTime - firstTime).coerceAtLeast(0)
        } finally {
            tracks.forEach { runCatching { it.extractor.release() } }
            runCatching { muxer.release() }
        }
    }
}
