package com.gtarayici.browser.downloads.manager

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.runBlocking
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Sorunlu sunucularda indirme: bağlantı sınırı, kopma, susma ve tek yavaş bağlantı. */
class ConnectionsTest {
    private val url = "https://e.org/v.mp4"
    private val file = Random(3).nextBytes(12 * 1024 * 1024 + 77)

    /** Aralık destekleyen sunucu; [behave] her isteğin (sıra numarası, açık bağlantı) davranışını seçer. */
    private inner class Server(val behave: (number: Int, open: Int) -> Mode) : Client() {
        val count = AtomicInteger()
        val open = AtomicInteger()
        val sent = AtomicLong()

        override fun fetch(request: Request): Response {
            val range = request.headers?.get("Range")
            if (range == "bytes=0-0") return reply(request, 0, 0, Mode.Fine)
            val mode = behave(count.incrementAndGet(), open.incrementAndGet())
            if (mode is Mode.Refuse) {
                open.decrementAndGet()
                return Response(request.url, mode.status, MutableHeaders(), Response.Body(ByteArray(0).inputStream()))
            }
            val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
            val end = range?.substringAfter('-')?.toIntOrNull() ?: (file.size - 1)
            return reply(request, start, end, mode)
        }

        private fun reply(request: Request, start: Int, end: Int, mode: Mode): Response {
            val headers = MutableHeaders("Content-Range" to "bytes $start-$end/${file.size}", "Content-Length" to "${end - start + 1}", "ETag" to "\"a\"")
            return Response(request.url, 206, headers, Response.Body(Body(start, end, mode)))
        }

        private inner class Body(var at: Int, val end: Int, val mode: Mode) : InputStream() {
            private var given = 0
            private var closed = false
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (at > end) return -1
                Thread.sleep(if (mode is Mode.Slow) 200 else 4)
                if (mode is Mode.Cut && given >= mode.after) throw IOException("Connection reset")
                // Gerçek motor gibi: kapatmak bekleyen okumayı uyandırmaz.
                if (mode is Mode.Silent && given >= mode.after) { Thread.sleep(20_000); throw IOException("Timed out") }
                val length = minOf(len, end - at + 1, if (mode is Mode.Slow) 2048 else 32 * 1024)
                System.arraycopy(file, at, b, off, length)
                at += length
                given += length
                sent.addAndGet(length.toLong())
                return length
            }
            override fun close() {
                if (!closed && end > 0) open.decrementAndGet()
                closed = true
            }
        }
    }

    private sealed interface Mode {
        data object Fine : Mode
        data object Slow : Mode
        data class Cut(val after: Int) : Mode
        data class Silent(val after: Int) : Mode
        data class Refuse(val status: Int) : Mode
    }

    private fun direct(server: Client, stats: TransferStats = TransferStats()) = runBlocking {
        val downloader = SegmentedDownloader(server, stats = stats, silentMs = 2_000)
        val parts = java.util.concurrent.CopyOnWriteArrayList(SegmentPlanner.plan(file.size.toLong(), 8, true).map(::SegmentProgress))
        val sink = MemorySink(file.size)
        downloader.download(url, RequestContext(), parts.toList(), sink, parallel = 8, dynamic = true, onNewPart = { parts += it }) {}
        assertArrayEquals(file, sink.data)
    }

    private fun stream(server: Client, stats: TransferStats = TransferStats()): Long = runBlocking {
        val piece = 1024L * 1024
        val segments = (0 until file.size step piece.toInt()).mapIndexed { i, start ->
            HlsSegment(url, i.toLong(), null, ByteRange(start.toLong(), minOf(piece, file.size.toLong() - start)))
        }
        val media = HlsPlaylist.Media(segments, null, live = false, unsupportedEncryption = null, duration = 10.0)
        val out = ByteArrayOutputStream()
        var live = 0L
        HlsDownloader(server, stats, silentMs = 2_000).download(media, RequestContext(), out, parallel = 4, onLive = { live = it }) { _, _ -> }
        assertArrayEquals(file, out.toByteArray())
        live
    }

    @Test
    fun serverAllowingThreeConnectionsDoesNotStopTheDownload() {
        listOf(503, 429, 403).forEach { status ->
            val stats = TransferStats()
            direct(Server { _, open -> if (open > 3) Mode.Refuse(status) else Mode.Fine }, stats)
            assertTrue(stats.fewest.get() <= 3)
            stream(Server { _, open -> if (open > 2) Mode.Refuse(status) else Mode.Fine })
        }
    }

    @Test
    fun permanentRefusalStillFails() {
        listOf(403, 404).forEach { status ->
            val server = Server { number, _ -> if (number > 3) Mode.Refuse(status) else Mode.Fine }
            listOf<() -> Unit>({ direct(server) }, { stream(server) }).forEach { run ->
                try {
                    run()
                    fail()
                } catch (e: SegmentedDownloader.HttpStatusException) {
                    assertEquals(status, e.status)
                }
            }
        }
    }

    @Test
    fun cutConnectionsContinueFromTheSameByte() {
        val server = Server { number, _ -> if (number % 2 == 0) Mode.Cut(400_000) else Mode.Fine }
        val live = stream(server)
        assertEquals(file.size.toLong(), live)
        // Kopan parçalar baştan inmedi.
        assertEquals(file.size.toLong(), server.sent.get())
        direct(Server { _, _ -> Mode.Cut(300_000) })
    }

    @Test
    fun silentConnectionIsReplaced() {
        val stats = TransferStats()
        val millis = measureTimeMillis {
            direct(Server { number, _ -> if (number == 2) Mode.Silent(100_000) else Mode.Fine }, stats)
            stream(Server { number, _ -> if (number == 2) Mode.Silent(100_000) else Mode.Fine }, stats)
        }
        assertTrue("$millis ms", millis < 14_000)
        assertTrue(stats.silent.get() + stats.slow.get() >= 2)
    }

    @Test
    fun slowConnectionDoesNotHoldTheOthers() {
        val millis = measureTimeMillis { stream(Server { number, _ -> if (number == 1) Mode.Slow else Mode.Fine }) }
        // Yavaş bağlantıyla 1 MB tek başına ~100 saniye sürerdi.
        assertTrue("$millis ms", millis < 8_000)
    }

    /**
     * Canlı testteki sunucunun benzeri: aynı anda 6 yanıt (fazlası sırada bekler), bağlantı başına ~1 MB/sn, her 4. yanıt
     * kesilir, her 5. yanıt ~130 KB/sn. Yavaş yanıtların tek başına bitmesi beklenirse ~16 saniye sürer.
     */
    @Test
    fun roughServerStaysFast() {
        val file = file + file
        val slots = java.util.concurrent.Semaphore(6)
        val number = AtomicInteger()
        val server = object : Client() {
            override fun fetch(request: Request): Response {
                val (start, end) = request.headers!!["Range"]!!.removePrefix("bytes=").split('-').map { it.toInt() }
                val n = number.incrementAndGet()
                slots.acquire()
                val body = object : InputStream() {
                    private var at = start
                    private val closed = java.util.concurrent.atomic.AtomicBoolean()
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (at > end) return -1
                        if (n % 4 == 0 && at - start > 1_200_000 || closed.get()) throw IOException("Connection reset")
                        Thread.sleep(if (n % 5 == 0) 240 else 30)
                        val length = minOf(len, end - at + 1, 32 * 1024)
                        System.arraycopy(file, at, b, off, length)
                        at += length
                        return length
                    }
                    override fun close() { if (closed.compareAndSet(false, true)) slots.release() }
                }
                val headers = MutableHeaders("Content-Range" to "bytes $start-$end/${file.size}", "Content-Length" to "${end - start + 1}")
                return Response(request.url, 206, headers, Response.Body(body))
            }
        }
        val stats = TransferStats()
        val millis = measureTimeMillis {
            runBlocking {
                val piece = 2 * 1024 * 1024
                val segments = (0 until file.size step piece).mapIndexed { i, start ->
                    HlsSegment(url, i.toLong(), null, ByteRange(start.toLong(), minOf(piece, file.size - start).toLong()))
                }
                val out = ByteArrayOutputStream()
                HlsDownloader(server, stats).download(HlsPlaylist.Media(segments, null, live = false, unsupportedEncryption = null), RequestContext(), out, parallel = 8) { _, _ -> }
                assertArrayEquals(file, out.toByteArray())
            }
        }
        println("OLCUM $millis ms ${stats.summary(8, file.size.toLong(), millis)}")
        assertTrue("$millis ms", millis < 11_000)
    }

    /** Az sayıda büyük parçadan oluşan yayın bölümlere ayrılır; toplamı yine aynı dosyadır. */
    @Test
    fun largeRangedSegmentsAreSplit() = runBlocking {
        val half = file.size / 2
        val list = "#EXTM3U\n#EXTINF:9,\n#EXT-X-BYTERANGE:$half@0\nv.mp4\n#EXTINF:9,\n#EXT-X-BYTERANGE:${file.size - half}@$half\nv.mp4\n#EXT-X-ENDLIST"
        val hls = HlsDownloader(FakeServer(mapOf("https://e.org/a.m3u8" to list.toByteArray(), url to file)))
        val media = hls.resolve("https://e.org/a.m3u8", RequestContext()).media
        assertTrue(media.segments.size >= 6)
        val out = ByteArrayOutputStream()
        hls.download(media, RequestContext(), out, parallel = 4) { _, _ -> }
        assertArrayEquals(file, out.toByteArray())
    }

    @Test
    fun summaryHasNoAddress() {
        val stats = TransferStats().apply { cuts.set(2); fewest.set(3) }
        assertEquals("24 MB, 8 sn, 3.0 MB/sn · bağlantı 8→3 · kopan 2, susan 0, yavaş 0, geri çevrilen 0", stats.summary(8, 24_000_000, 8_000))
    }
}
