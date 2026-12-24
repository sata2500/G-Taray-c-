package com.gtarayici.browser.player

import com.gtarayici.browser.downloads.manager.RequestContext
import java.io.ByteArrayInputStream
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RangeReaderTest {
    private val data = ByteArray((RangeReader.CHUNK * 2 + 1234).toInt()) { (it * 31).toByte() }

    private inner class Server(val ranges: Boolean = true, val status: Int? = null) : Client() {
        val asked = mutableListOf<String?>()
        override fun fetch(request: Request): Response {
            val range = request.headers?.get("Range")
            asked += range
            if (status != null) return Response(request.url, status, MutableHeaders(), Response.Body.empty())
            if (!ranges || range == null) {
                return Response(request.url, 200, MutableHeaders("Content-Length" to "${data.size}"), Response.Body(ByteArrayInputStream(data)))
            }
            val (a, b) = range.removePrefix("bytes=").split('-')
            val from = a.toInt()
            val to = minOf(b.toIntOrNull() ?: (data.size - 1), data.size - 1)
            return Response(
                request.url, 206, MutableHeaders("Content-Range" to "bytes $from-$to/${data.size}"),
                Response.Body(ByteArrayInputStream(data, from, to - from + 1)),
            )
        }
    }

    private fun readAll(source: RangeReader): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == -1) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    @Test
    fun `dosya parca parca istenir ve eksiksiz okunur`() {
        val server = Server()
        val source = RangeReader(server, RequestContext(), null, chunked = true)
        assertEquals(data.size.toLong(), source.open("https://a.com/v.mp4", 0, RangeReader.UNKNOWN))
        assertArrayEquals(data, readAll(source))
        assertEquals(3, server.asked.size)
    }

    @Test
    fun `istenen konumdan baslar`() {
        val source = RangeReader(Server(), RequestContext(), null, chunked = true)
        assertEquals(data.size - 1000L, source.open("https://a.com/v.mp4", 1000, RangeReader.UNKNOWN))
        assertArrayEquals(data.copyOfRange(1000, data.size), readAll(source))
    }

    @Test
    fun `aralik desteklemeyen sunucuda konuma kadar atlanir`() {
        val source = RangeReader(Server(ranges = false), RequestContext(), null, chunked = true)
        assertEquals(data.size - 5000L, source.open("https://a.com/v.mp4", 5000, RangeReader.UNKNOWN))
        assertArrayEquals(data.copyOfRange(5000, data.size), readAll(source))
    }

    @Test
    fun `sunucu hatasi oynaticiya durum koduyla iletilir`() {
        val source = RangeReader(Server(status = 403), RequestContext(), null, chunked = false)
        val error = assertThrows(RangeReader.StatusException::class.java) { source.open("https://a.com/v.mp4", 0, RangeReader.UNKNOWN) }
        assertEquals(403, error.status)
    }

    @Test
    fun `erken kopan baglanti dosya sonu sayilmaz`() {
        val client = object : Client() {
            override fun fetch(request: Request) =
                Response(request.url, 200, MutableHeaders("Content-Length" to "100"), Response.Body(ByteArrayInputStream(ByteArray(40))))
        }
        val source = RangeReader(client, RequestContext(), null, chunked = false)
        source.open("https://a.com/v.mp4", 0, RangeReader.UNKNOWN)
        assertThrows(java.io.IOException::class.java) { readAll(source) }
    }
}
