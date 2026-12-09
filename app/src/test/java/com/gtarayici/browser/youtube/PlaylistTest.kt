package com.gtarayici.browser.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTest {
    private fun video(h: Int, merge: Boolean = true) =
        YouTubeOption("v$h", "", "v", if (merge) "a" else null, "mp4", "video/mp4", h)

    private val options = listOf(
        video(1080), video(720), video(360, merge = false),
        YouTubeOption("ses", "", null, "a", "m4a", "audio/mp4"),
        YouTubeOption("ses", "", null, "o", "webm", "audio/webm"),
    )

    @Test fun picksClosestQuality() {
        assertEquals(720, BatchQuality.P720.pick(options)!!.height)
        assertEquals(720, BatchQuality.P1080.pick(options.filterNot { it.height == 1080 })!!.height)
        assertEquals(360, BatchQuality.P480.pick(options)!!.height)
        assertEquals(1080, BatchQuality.BEST.pick(options)!!.height)
        // İstenen kalitenin altında hiç yoksa en düşük olan.
        assertEquals(720, BatchQuality.P360.pick(options.filterNot { it.height == 360 })!!.height)
    }

    @Test fun picksAudio() {
        assertEquals("m4a", BatchQuality.AUDIO.pick(options)!!.extension)
        assertEquals("webm", BatchQuality.AUDIO.pick(options.filterNot { it.extension == "m4a" })!!.extension)
    }

    @Test fun playlistFromVideoUrl() {
        assertEquals("https://www.youtube.com/playlist?list=PL123", YouTubeDownloader.playlistUrl("https://m.youtube.com/watch?v=abcdefghijk&list=PL123&index=3"))
        assertEquals("https://music.youtube.com/playlist?list=OLAK5", YouTubeDownloader.playlistUrl("https://music.youtube.com/watch?v=abcdefghijk&list=OLAK5"))
        assertNull(YouTubeDownloader.playlistUrl("https://www.youtube.com/watch?v=abcdefghijk"))
    }

    @Test fun recognizesPlaylistPages() {
        assertTrue(YouTubeDownloader.isPlaylistPage("https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI"))
        assertTrue(YouTubeDownloader.isPlaylistPage("https://soundcloud.com/user/sets/my-set"))
        assertFalse(YouTubeDownloader.isPlaylistPage("https://example.com/list"))
    }

    @Test fun jobRoundTripKeepsBatchFields() {
        val job = YouTubeJob("yt-1", false, "https://youtube.com/watch?v=x", "Başlık", null, null, "m4a", "audio/mp4", 0, "AUDIO", "Liste", "Liste")
        val back = YouTubeJob.fromJson(job.toJson())!!
        assertTrue(back.unresolved)
        assertEquals("Liste", back.folder)
        assertEquals("AUDIO", back.quality)
    }
}
