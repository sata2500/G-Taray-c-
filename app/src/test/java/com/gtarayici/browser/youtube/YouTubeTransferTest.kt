package com.gtarayici.browser.youtube

import com.gtarayici.browser.downloads.manager.FakeServer
import com.gtarayici.browser.downloads.manager.MemorySink
import com.gtarayici.browser.downloads.manager.RequestContext
import com.gtarayici.browser.downloads.manager.Segment
import com.gtarayici.browser.downloads.manager.SegmentPlanner
import com.gtarayici.browser.downloads.manager.SegmentProgress
import com.gtarayici.browser.downloads.manager.SegmentedDownloader
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTransferTest {
    private val stream = "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1765300000&itag=137&clen=734003200&mime=video%2Fmp4&c=VISIONOS"

    @Test
    fun neverOpensMoreConnectionsThanChosen() {
        for (n in 1..16) {
            assertEquals(listOf(n), YouTubeTransfer.share(n, 1))
            val shares = YouTubeTransfer.share(n, 2)
            assertTrue(shares.all { it >= 1 })
            assertEquals(if (YouTubeTransfer.oneByOne(n)) 1 else n, if (YouTubeTransfer.oneByOne(n)) shares.max() else shares.sum())
        }
        assertEquals(listOf(6, 2), YouTubeTransfer.share(8, 2))
    }

    @Test
    fun readsItagAndLengthFromStreamUrl() {
        assertEquals(137, YouTubeTransfer.itagOf(stream))
        assertEquals(734_003_200L, YouTubeTransfer.lengthOf(stream))
        assertNull(YouTubeTransfer.itagOf("https://example.org/video.mp4"))
        assertNull(YouTubeTransfer.lengthOf("https://example.org/v?clen=0"))
        assertNull(YouTubeTransfer.itagOf(null))
    }

    @Test
    fun piecesCoverTheWholeFileWithoutGaps() {
        val total = 734_003_200L
        val parts = SegmentPlanner.bySize(total, YouTubeTransfer.PIECE_BYTES)
        assertEquals(0L, parts.first().start)
        assertEquals(total - 1, parts.last().end)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.end + 1, b.start) }
        assertTrue(parts.all { it.length <= YouTubeTransfer.PIECE_BYTES })
        assertEquals(175, parts.size)
        // Boyut bilinmiyorsa tek, ucu açık parça.
        assertEquals(listOf(Segment(0, 0, -1)), SegmentPlanner.bySize(-1, YouTubeTransfer.PIECE_BYTES))
    }

    @Test
    fun overallProgressLeavesRoomForMerging() {
        assertEquals(0f, YouTubeTransfer.overall(0, 100, merged = true), 0.001f)
        val downloaded = YouTubeTransfer.overall(100, 100, merged = true)
        assertTrue("indirme bitince birleştirmeye yer kalmalı: $downloaded", downloaded < 0.95f)
        val merged = YouTubeTransfer.overall(100, 100, merged = true, mergeFraction = 1f)
        assertTrue(merged in 0.98f..0.995f)
        assertEquals(0.99f, YouTubeTransfer.overall(100, 100, merged = false), 0.001f)
        assertEquals(0f, YouTubeTransfer.overall(50, -1, merged = false), 0.001f)
    }

    @Test
    fun mergeAndSaveStepsShowTheirOwnProgress() {
        // Birleştirmenin yarısında çubuk %94'te değil, adımın kendi yüzdesinde durur.
        val merging = YouTubeLive(YouTubePhase.MERGING, YouTubeTransfer.overall(100, 100, true, 0.5f), stepFraction = 0.5f)
        assertEquals(0.5f, merging.shownFraction, 0.001f)
        val saving = YouTubeLive(YouTubePhase.SAVING, 0.99f, stepFraction = 0.25f)
        assertEquals(0.25f, saving.shownFraction, 0.001f)
        // İndirme sırasında genel ilerleme gösterilir.
        assertEquals(0.4f, YouTubeLive(YouTubePhase.DOWNLOADING, 0.4f).shownFraction, 0.001f)
    }

    @Test
    fun mergesLocallyOnlyWhenThereIsRoom() {
        val gb = 1024L * 1024 * 1024
        val episode = 527L * 1024 * 1024
        assertTrue(YouTubeTransfer.canMergeLocally(episode, 5 * gb))
        // Girdiler kadar yer var ama pay yok: doğrudan İndirilenler'e yazılır.
        assertTrue(!YouTubeTransfer.canMergeLocally(episode, episode + 10L * 1024 * 1024))
        // Çok büyük dosyada pay da büyür (%2).
        assertTrue(!YouTubeTransfer.canMergeLocally(10 * gb, 10 * gb + YouTubeTransfer.MERGE_SPARE_BYTES + 1))
        assertTrue(YouTubeTransfer.canMergeLocally(10 * gb, 10 * gb + 10 * gb / 50))
        // Boyut ya da boş yer bilinmiyorsa eski yol.
        assertTrue(!YouTubeTransfer.canMergeLocally(0, 5 * gb))
        assertTrue(!YouTubeTransfer.canMergeLocally(episode, 0))
    }

    @Test
    fun speedMeterSmoothsAndEstimatesRemainingTime() {
        val meter = YouTubeTransfer.SpeedMeter()
        assertEquals(0L, meter.update(0, 0))
        assertEquals(2_000_000L, meter.update(2_000_000, 1_000))
        // Anlık düşüş ortalamayı birden sıfırlamaz.
        val after = meter.update(2_000_000, 2_000)
        assertTrue(after in 1_000_000..2_000_000)
        assertEquals(10_000L, YouTubeTransfer.remainingMs(0, 20_000_000, 2_000_000))
        assertNull(YouTubeTransfer.remainingMs(0, 100, 0))
    }

    @Test
    fun jobSurvivesSaveAndLoadForRetry() {
        val job = YouTubeJob("yt-1", true, "https://m.youtube.com/watch?v=abc", "Payitaht 12. Bölüm", stream, null, "mp4", "video/mp4", 7301)
        val back = YouTubeJob.fromJson(job.toJson())!!
        assertEquals(job.copy(notificationId = 0), back)
        assertEquals("Payitaht 12. Bölüm.mp4", back.fileName)
        assertNull(YouTubeJob.fromJson("{bozuk"))
    }

    /** Uzun bir indirmede ara ara kopan bağlantı, ilerleme kaydedildiği sürece deneme hakkını tüketmemeli. */
    @Test
    fun repeatedCutsWithProgressDoNotExhaustRetries() = runBlocking {
        val url = "https://example.org/long.mp4"
        val file = Random(3).nextBytes(2 * 1024 * 1024)
        // 8 kez, her seferinde 200 KB sonra kopar; deneme hakkı yalnızca 2.
        val server = FakeServer(mapOf(url to file), cutAfter = 200 * 1024, cutCount = 8)
        val parts = listOf(SegmentProgress(Segment(0, 0, file.size - 1L)))
        val sink = MemorySink(file.size)
        SegmentedDownloader(server, retries = 2).download(url, RequestContext(), parts, sink) {}
        assertArrayEquals(file, sink.data)
    }
}
