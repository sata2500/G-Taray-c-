package com.gtarayici.browser.downloads.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsQualityTest {
    private val master = HlsParser.parse(
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
        low.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
        hd.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=4800000,RESOLUTION=1920x1080
        hd-yedek.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        mid.m3u8
        """.trimIndent(),
        "https://example.org/v/master.m3u8",
    ) as HlsPlaylist.Master

    @Test
    fun choicesAreSortedHighToLowWithoutDuplicates() {
        val choices = HlsParser.choices(master)
        assertEquals(listOf(1080, 720, 360), choices.map { it.height })
        // Aynı çözünürlüğün iki sürümünden yüksek bant genişlikli olan kalır.
        assertEquals("https://example.org/v/hd.m3u8", choices.first().url)
    }

    @Test
    fun estimatesSizeFromBandwidthAndDuration() {
        val variant = HlsPlaylist.Variant("x", bandwidth = 8_000_000, resolution = "1280x720")
        assertEquals(600_000_000L, variant.estimatedBytes(600.0))
        assertNull(variant.estimatedBytes(0.0))
        assertNull(HlsPlaylist.Variant("x", bandwidth = 0, resolution = null).estimatedBytes(60.0))
        assertNull(HlsPlaylist.Variant("x", bandwidth = 1, resolution = null).height)
    }

    @Test
    fun mediaPlaylistDurationIsSumOfSegments() {
        val media = HlsParser.parse(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            a.ts
            #EXTINF:9.5,
            b.ts
            #EXTINF:4,
            c.ts
            #EXT-X-ENDLIST
            """.trimIndent(),
            "https://example.org/v/index.m3u8",
        ) as HlsPlaylist.Media
        assertEquals(23.5, media.duration, 0.001)
    }
}
