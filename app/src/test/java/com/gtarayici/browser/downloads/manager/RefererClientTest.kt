package com.gtarayici.browser.downloads.manager

import java.io.ByteArrayInputStream
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RefererClientTest {
    private class Recorder(val answer: (Request) -> Pair<Int, String?>) : Client() {
        val seen = mutableListOf<Request>()
        override fun fetch(request: Request): Response {
            seen += request
            val (status, location) = answer(request)
            val headers = MutableHeaders().also { h -> location?.let { h.set("Location", it) } }
            return Response(request.url, status, headers, Response.Body(ByteArrayInputStream(ByteArray(0))))
        }
    }

    private fun request(url: String, referer: String) =
        Request(url, headers = MutableHeaders("Referer" to referer, "Cookie" to "k=1"))

    @Test
    fun retriesWithExactRefererAndRemembersHost() {
        val engine = Recorder { 403 to null }
        val direct = Recorder { 200 to null }
        val client = RefererClient(engine, direct) { "UA" }
        assertEquals(200, client.fetch(request("https://c.com/a", "https://s.com/izle/5")).status)
        assertEquals(200, client.fetch(request("https://c.com/b", "https://s.com/izle/5")).status)
        assertEquals(1, engine.seen.size)
        assertEquals("https://s.com/izle/5", direct.seen.last().headers!!["Referer"])
        assertEquals("UA", direct.seen.last().headers!!["User-Agent"])
    }

    @Test
    fun keepsEngineAnswerWhenRefererIsNotTheReason() {
        val direct = Recorder { 403 to null }
        val client = RefererClient(Recorder { 403 to null }, direct) { null }
        assertEquals(403, client.fetch(request("https://c.com/a", "https://s.com/")).status)
        assertEquals(0, direct.seen.size)
        assertEquals(403, client.fetch(request("https://c.com/a", "https://s.com/x")).status)
    }

    @Test
    fun cookiesDoNotFollowRedirectsToOtherHosts() {
        val direct = Recorder { if (it.url == "https://c.com/a") 302 to "https://d.net/f" else 200 to null }
        RefererClient(Recorder { 403 to null }, direct) { null }.fetch(request("https://c.com/a", "https://s.com/x"))
        assertEquals("k=1", direct.seen.first().headers!!["Cookie"])
        assertEquals("https://d.net/f", direct.seen.last().url)
        assertNull(direct.seen.last().headers!!["Cookie"])
    }
}
