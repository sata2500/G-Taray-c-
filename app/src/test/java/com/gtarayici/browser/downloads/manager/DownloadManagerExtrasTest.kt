package com.gtarayici.browser.downloads.manager

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kategoriler, sürdürme kaydı, dinamik bölme ve bağlantı bekleme. */
class DownloadManagerExtrasTest {

    @Test
    fun categoriesFollowFileNameAndType() {
        assertEquals(DownloadCategory.VIDEO, DownloadCategories.of("film.mp4", null))
        assertEquals(DownloadCategory.MUSIC, DownloadCategories.of("şarkı.mp3", null))
        assertEquals(DownloadCategory.DOCUMENT, DownloadCategories.of("rapor.pdf", null))
        assertEquals(DownloadCategory.ARCHIVE, DownloadCategories.of("yedek.zip", null))
        assertEquals(DownloadCategory.APP, DownloadCategories.of("uygulama.apk", null))
        assertEquals(DownloadCategory.IMAGE, DownloadCategories.of("foto", "image/png"))
        assertEquals(DownloadCategory.OTHER, DownloadCategories.of("bilinmeyen", null))
        assertEquals(DownloadCategory.OTHER, DownloadCategories.of(null, null))
    }

    @Test
    fun foldersLiveUnderAppFolderInDownloads() {
        assertEquals("G-Tarayıcı/Videolar", DownloadCategories.folder(DownloadCategory.VIDEO))
        assertEquals(DownloadCategory.MUSIC, DownloadCategories.fromDirectory("/storage/emulated/0/Download/G-Tarayıcı/Müzik"))
        assertEquals(DownloadCategory.VIDEO, DownloadCategories.fromDirectory("/storage/emulated/0/Download/G-Tarayıcı/Videolar/Oynatma listesi/"))
        assertNull(DownloadCategories.fromDirectory("/storage/emulated/0/Download"))
        assertNull(DownloadCategories.fromDirectory(null))
    }

    @Test
    fun journalSurvivesRoundTrip() {
        val dir = Files.createTempDirectory("journal").toFile()
        try {
            val journal = DownloadJournal(File(dir, "downloads/resume.json"))
            val entry = JournalEntry(
                id = "a1", url = "https://example.org/film.mp4", name = "film.mp4", mime = "video/mp4", kind = MediaKind.VIDEO,
                userAgent = "UA", referer = null, contextId = null, uri = "content://media/external/downloads/42", path = null,
                folder = "G-Tarayıcı/Videolar", total = 10_000_000, etag = "\"abc\"", lastModified = null,
                finalUrl = "https://cdn.example.org/film.mp4",
                parts = listOf(JournalEntry.SavedPart(0, 0, 4_999_999, 1_000), JournalEntry.SavedPart(1, 5_000_000, 9_999_999, 2_000)),
                paused = true, createdAt = 123,
            )
            journal.put(entry)
            journal.put(entry.copy(id = "b2", paused = false))
            assertEquals(listOf(entry, entry.copy(id = "b2", paused = false)), journal.load())
            assertEquals(3_000L, journal.load().first().doneBytes)
            journal.remove("a1")
            assertEquals(listOf("b2"), journal.load().map { it.id })
            journal.remove("b2")
            assertTrue(journal.load().isEmpty())
            assertFalse(File(dir, "downloads/resume.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun brokenJournalIsIgnored() {
        assertTrue(DownloadJournal.decode("[{\"id\":\"x\"}]").isEmpty())
        val dir = Files.createTempDirectory("journal").toFile()
        try {
            val file = File(dir, "resume.json").apply { writeText("bozuk {") }
            assertTrue(DownloadJournal(file).load().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun splitGivesSecondHalfOfWhatIsLeft() {
        val part = SegmentProgress(Segment(0, 0, 9_999_999))
        part.done.set(2_000_000)
        val piece = part.trySplit(5, minBytes = 1_000_000)!!
        assertEquals(5, piece.index)
        assertEquals(6_000_000L, piece.start)
        assertEquals(9_999_999L, piece.end)
        assertEquals(5_999_999L, part.end)
        assertEquals(4_000_000L, part.remaining)
        // Kalanı az olan bölünmez; boyutu bilinmeyen de.
        part.done.set(5_500_000)
        assertNull(part.trySplit(6, minBytes = 1_000_000))
        assertNull(SegmentProgress(Segment(0, 0, -1)).trySplit(1, minBytes = 1))
    }

    @Test
    fun dynamicSplittingReassemblesExactly() = runBlocking {
        val url = "https://example.org/big.bin"
        val file = Random(11).nextBytes(6 * 1024 * 1024 + 777)
        val server = FakeServer(mapOf(url to file), readDelayMs = 1)
        val downloader = SegmentedDownloader(server, retries = 3)
        // Tek parçayla başlanır; boşta kalan 3 bağlantı kalanı bölüşmeli.
        val parts = CopyOnWriteArrayList(listOf(SegmentProgress(Segment(0, 0, file.size - 1L))))
        val sink = MemorySink(file.size)
        val bytes = AtomicLong()
        downloader.download(url, RequestContext(), parts.toList(), sink, parallel = 4, dynamic = true, onNewPart = { parts.add(it) }) {
            bytes.addAndGet(it)
        }
        assertArrayEquals(file, sink.data)
        assertEquals(file.size.toLong(), bytes.get())
        assertTrue("parça bölünmedi", parts.size > 1)
        assertEquals(file.size.toLong(), parts.sumOf { it.done.get() })
        // Parçalar boşluksuz ve çakışmasız dosyayı kaplar.
        val sorted = parts.sortedBy { it.start }
        assertEquals(0L, sorted.first().start)
        assertEquals(file.size - 1L, sorted.last().end)
        sorted.zipWithNext().forEach { (a, b) -> assertEquals(a.end + 1, b.start) }
    }

    @Test
    fun changedFileOnServerIsDetected() {
        val probe = Probe(1000, true, null, null, "u", etag = "W/\"v1\"", lastModified = "Mon")
        assertTrue(probe.sameFileAs(1000, "\"v1\"", "Mon"))
        assertFalse(probe.sameFileAs(999, "\"v1\"", "Mon"))
        assertFalse(probe.sameFileAs(1000, "\"v2\"", "Mon"))
        assertFalse(Probe(1000, true, null, null, "u", lastModified = "Tue").sameFileAs(1000, null, "Mon"))
        assertTrue(Probe(1000, true, null, null, "u").sameFileAs(1000, null, null))
    }

    @Test
    fun waitingFollowsNetworkAndWifiSetting() {
        assertNull(NetworkState(connected = true, unmetered = false).blocker(wifiOnly = false))
        assertEquals(WaitReason.WIFI, NetworkState(connected = true, unmetered = false).blocker(wifiOnly = true))
        assertEquals(WaitReason.NETWORK, NetworkState(connected = false, unmetered = false).blocker(wifiOnly = false))
        assertNull(NetworkState(connected = true, unmetered = true).blocker(wifiOnly = true))
    }

    @Test
    fun onlyNetworkAndServerTroubleIsRetried() {
        assertTrue(DownloadQueue.isTransient(IOException("Connection reset")))
        assertTrue(DownloadQueue.isTransient(SegmentedDownloader.HttpStatusException(503)))
        assertTrue(DownloadQueue.isTransient(SegmentedDownloader.HttpStatusException(429)))
        assertFalse(DownloadQueue.isTransient(SegmentedDownloader.HttpStatusException(404)))
        assertFalse(DownloadQueue.isTransient(SegmentedDownloader.HttpStatusException(403)))
        assertFalse(DownloadQueue.isTransient(PageInsteadOfFileException()))
    }
}
