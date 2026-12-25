package com.gtarayici.browser.downloads.manager

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StreamWorkTest {
    private val dir = Files.createTempDirectory("akis").toFile()
    private val segments = (0 until 12).map { i -> ByteArray(500 + i) { (i + it).toByte() } }
    private val expected = segments.reduce { a, b -> a + b }

    /** Parça adresleri her liste isteğinde yeni bir imza alır; [valid] dışındaki imzalar 403 verir. */
    private inner class Signed(val breakAt: Int = -1, val expireAfter: Int = Int.MAX_VALUE) : Client() {
        var token = 0
        var served = 0
        var broken = true
        val hits = ConcurrentHashMap<Int, Int>()
        val seen = java.util.Collections.synchronizedList(mutableListOf<Request>())

        @Synchronized
        override fun fetch(request: Request): Response {
            seen += request
            fun reply(status: Int, body: ByteArray = ByteArray(0)) = Response(request.url, status, MutableHeaders(), Response.Body(ByteArrayInputStream(body)))
            if (request.url.contains(".m3u8")) {
                token++
                served = 0
                return reply(200, ("#EXTM3U\n" + segments.indices.joinToString("") { "#EXTINF:2,\ns$it.ts?t=$token\n" } + "#EXT-X-ENDLIST").toByteArray())
            }
            val index = Regex("s(\\d+)\\.ts").find(request.url)!!.groupValues[1].toInt()
            if (request.url.substringAfter("t=").toInt() != token || served >= expireAfter) return reply(403)
            if (index == breakAt && broken) return reply(404)
            served++
            hits.merge(index, 1, Int::plus)
            return reply(200, segments[index])
        }
    }

    @After fun clean() { dir.deleteRecursively() }

    private suspend fun StreamWork.run(client: Client, progress: (Float, Long) -> Unit = { _, _ -> }) =
        fetch(HlsDownloader(client), "https://e.org/a.m3u8", RequestContext(), null, null, 2, onProgress = progress)

    /** Ayarda "1" seçiliyken akışın parçaları da tek tek istenir. */
    @Test
    fun opensAsManyConnectionsAsChosen() = runBlocking {
        for (chosen in listOf(1, 3)) {
            val open = java.util.concurrent.atomic.AtomicInteger()
            val most = java.util.concurrent.atomic.AtomicInteger()
            val server = Signed()
            val counting = object : Client() {
                override fun fetch(request: Request): Response {
                    most.accumulateAndGet(open.incrementAndGet(), ::maxOf)
                    try {
                        Thread.sleep(20)
                        return server.fetch(request)
                    } finally {
                        open.decrementAndGet()
                    }
                }
            }
            val result = StreamWork(java.io.File(dir, "$chosen")).fetch(HlsDownloader(counting), "https://e.org/a.m3u8", RequestContext(), null, null, chosen) { _, _ -> }
            assertArrayEquals(expected, result.video.readBytes())
            assertEquals(chosen, most.get())
        }
    }

    @Test
    fun resumesFromLastWrittenSegment() = runBlocking {
        val server = Signed(breakAt = 7)
        val work = StreamWork(dir)
        try {
            work.run(server)
            fail()
        } catch (e: SegmentedDownloader.HttpStatusException) {
            assertEquals(404, e.status)
        }
        assertTrue(work.started)
        server.broken = false
        var first = -1f
        val result = StreamWork(dir).run(server) { fraction, _ -> if (first < 0) first = fraction }
        assertEquals(7f / 12, first, 0.001f)
        assertArrayEquals(expected, result.video.readBytes())
        assertEquals(1, server.hits[0])
        assertEquals(1, server.hits[5])
        work.clear()
        assertFalse(work.started)
    }

    @Test
    fun refreshesExpiredSegmentAddresses() = runBlocking {
        val server = Signed(expireAfter = 5)
        val result = StreamWork(dir).run(server)
        assertArrayEquals(expected, result.video.readBytes())
        assertTrue(server.token >= 3)
    }

    /** Sıradaki parçanın bağlantısı geç kalır; adreslerin süresi, öteki bağlantı ileriki parçaları alırken dolar. */
    @Test
    fun refreshesAgainWhenHeadSegmentWasLate() = runBlocking {
        val server = Signed(expireAfter = 5)
        val late = java.util.concurrent.atomic.AtomicBoolean(true)
        val client = object : Client() {
            override fun fetch(request: Request): Response {
                if (request.url.endsWith("s5.ts?t=2") && late.getAndSet(false)) Thread.sleep(400)
                return server.fetch(request)
            }
        }
        assertArrayEquals(expected, StreamWork(dir).run(client).video.readBytes())
    }

    @Test
    fun truncatesHalfWrittenTail() = runBlocking {
        val server = Signed(breakAt = 4)
        runCatching { StreamWork(dir).run(server) }
        java.io.File(dir, "video.ts").appendBytes(ByteArray(99))
        server.broken = false
        assertArrayEquals(expected, StreamWork(dir).run(server).video.readBytes())
    }

    @Test
    fun startsOverWhenStreamChanged() = runBlocking {
        val server = Signed(breakAt = 4)
        runCatching { StreamWork(dir).run(server) }
        val other = "#EXTM3U\n#EXTINF:3,\nx.ts\n#EXT-X-ENDLIST"
        val result = StreamWork(dir).run(FakeServer(mapOf("https://e.org/a.m3u8" to other.toByteArray(), "https://e.org/x.ts" to byteArrayOf(1, 2, 3)), ranges = false))
        assertArrayEquals(byteArrayOf(1, 2, 3), result.video.readBytes())
    }

    @Test
    fun headersStayWithTheirSite() {
        val context = RequestContext(
            headers = mapOf("Referer" to "https://p.com/x", "Authorization" to "Bearer z"),
            headersHost = "api.video.com", cookies = mapOf("cdn.video.com" to "k=1"),
        )
        assertEquals("Bearer z", context.headersFor("https://cdn.video.com/a")["Authorization"])
        assertEquals("k=1", context.headersFor("https://cdn.video.com/a")["Cookie"])
        val foreign = context.headersFor("https://baska.net/a")
        assertEquals(null, foreign["Authorization"])
        assertEquals(null, foreign["Cookie"])
        assertEquals("https://p.com/x", foreign["Referer"])
        assertEquals("ornek.com.tr", RequestContext.siteOf("a.b.ornek.com.tr"))
        assertEquals("10.0.2.2", RequestContext.siteOf("10.0.2.2:8099"))
    }

    @Test
    fun sniffedItemsCarryHeadersAndCookies() {
        val scan = PageScan.parse(
            org.json.JSONObject(
                """{"title":"T","cookies":{"c.com":"a=1"},"items":[
                {"url":"https://c.com/izle?id=4","type":"video","mime":"video/mp4","size":5000000,"ref":"https://f.com/","headers":{"X-A":"1"}},
                {"url":"https://c.com/liste","type":"dash","headers":{}},
                {"url":"https://c.com/izle?id=4","type":"video","w":1920,"h":1080}]}""",
            ),
        )
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.STREAM), scan.resources.map { it.kind })
        val video = scan.resources.first()
        assertEquals(1080, video.height)
        assertEquals(5_000_000L, video.size)
        val context = scan.contextFor(video, RequestContext(referer = "https://sayfa.com"))
        assertEquals("https://f.com/", context.referer)
        assertEquals("1", context.headersFor(video.url)["X-A"])
        assertEquals("a=1", context.headersFor(video.url)["Cookie"])
    }
}
