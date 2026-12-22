package com.gtarayici.browser.downloads.manager

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DashTest {
    private val base = "https://cdn.example.org/v/film.mpd"

    private fun mpd(body: String, attrs: String = """type="static" mediaPresentationDuration="PT20S"""") =
        """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" $attrs><Period>$body</Period></MPD>"""

    @Test
    fun templateWithDurationNumbersSegments() {
        val m = DashParser.parse(
            mpd(
                """<AdaptationSet mimeType="video/mp4"><SegmentTemplate timescale="1000" duration="4000" startNumber="3" initialization="i-${'$'}RepresentationID${'$'}.mp4" media="s-${'$'}RepresentationID${'$'}-${'$'}Number%04d${'$'}.m4s"/>
                <Representation id="a" bandwidth="800000" width="640" height="360" codecs="avc1.4d"/>
                <Representation id="b" bandwidth="3000000" width="1920" height="1080" codecs="avc1.64"/></AdaptationSet>
                <AdaptationSet mimeType="audio/mp4" lang="tr"><SegmentTemplate timescale="1" duration="10" media="a${'$'}Number${'$'}.m4s"/><Representation id="s" bandwidth="128000" codecs="mp4a.40.2"/></AdaptationSet>""",
            ),
            base,
        )
        assertEquals(listOf(1080, 360), m.choices().map { it.height })
        val a = m.video.first().media
        assertEquals(5, a.segments.size)
        assertEquals("https://cdn.example.org/v/s-a-0003.m4s", a.segments.first().url)
        assertEquals("https://cdn.example.org/v/i-a.mp4", a.segments.first().init?.url)
        assertEquals(2, m.audioFor(m.video.first())!!.media.segments.size)
        assertEquals(20.0, m.seconds, 0.0)
    }

    @Test
    fun timelineRepeatsAndUsesTime() {
        val m = DashParser.parse(
            mpd(
                """<AdaptationSet contentType="video"><Representation id="v" mimeType="video/mp4" bandwidth="1" height="720"><BaseURL>hd/</BaseURL>
                <SegmentTemplate timescale="10" media="${'$'}Time${'$'}.m4s"><SegmentTimeline><S t="0" d="40" r="1"/><S d="60" r="-1"/></SegmentTimeline></SegmentTemplate></Representation></AdaptationSet>""",
            ),
            base,
        )
        assertEquals(listOf("0", "40", "80", "140").map { "https://cdn.example.org/v/hd/$it.m4s" }, m.video.single().media.segments.map { it.url })
    }

    @Test
    fun drmAndLiveAreRecognized() {
        val drm = DashParser.parse(mpd("""<AdaptationSet mimeType="video/mp4"><ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011"/><Representation id="v" bandwidth="1"><BaseURL>v.mp4</BaseURL></Representation></AdaptationSet>"""), base)
        assertTrue(drm.protectedOnly)
        assertTrue(drm.choices().isEmpty())
        assertTrue(DashParser.parse(mpd("", """type="dynamic""""), base).live)
    }

    @Test(expected = IOException::class)
    fun doctypeIsRejected() {
        DashParser.parse("""<!DOCTYPE x [<!ENTITY a "b">]><MPD></MPD>""", base)
    }

    @Test
    fun durations() {
        assertEquals(3723.5, DashParser.seconds("PT1H2M3.5S"), 0.0)
        assertEquals(0.0, DashParser.seconds(""), 0.0)
        assertEquals("a-7-$", DashParser.fill("a-\$Number\$-\$\$", "x", 1, 7, 0))
    }

    /** Tek dosyalık iz aralıklara bölünür ve bayt bayt aynı dosya çıkar. */
    @Test
    fun singleFileTracksAreSplitIntoRanges() = runBlocking {
        val video = ByteArray(5_000_000) { (it * 7).toByte() }
        val text = mpd(
            """<AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="1" height="720"><BaseURL>v.mp4</BaseURL><SegmentBase indexRange="100-200"/></Representation></AdaptationSet>""",
        )
        val hls = HlsDownloader(FakeServer(mapOf(base to text.toByteArray(), "https://cdn.example.org/v/v.mp4" to video)))
        val resolved = hls.resolve(base, RequestContext())
        assertEquals(3, resolved.media.segments.size)
        assertNull(resolved.audio)
        val out = ByteArrayOutputStream()
        hls.download(resolved.media, RequestContext(), out, parallel = 3) { _, _ -> }
        assertArrayEquals(video, out.toByteArray())
    }

    @Test
    fun protectedDashIsRefused() = runBlocking {
        val text = mpd("""<AdaptationSet mimeType="video/mp4"><ContentProtection/><Representation id="v" bandwidth="1"><BaseURL>v.mp4</BaseURL></Representation></AdaptationSet>""")
        try {
            HlsDownloader(FakeServer(mapOf(base to text.toByteArray()))).resolve(base, RequestContext())
            fail()
        } catch (e: UnsupportedStreamException) {
            assertEquals(UnsupportedStreamException.Reason.ENCRYPTED, e.reason)
        }
    }
}
