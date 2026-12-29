package com.gtarayici.browser.search

import com.gtarayici.browser.data.Bookmark
import com.gtarayici.browser.data.HistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryIndexTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L

    private fun visit(url: String, title: String, visits: Int, daysAgo: Int) = HistoryEntry("default", url, title, now - daysAgo * day, visits)

    private fun index(vararg history: HistoryEntry, bookmarks: List<Bookmark> = emptyList()) = HistoryIndex.build(history.toList(), bookmarks, now)

    @Test
    fun recentHabitBeatsOldOne() {
        val index = index(
            visit("https://eski.com/haber", "Haber", 12, daysAgo = 300),
            visit("https://yeni.com/haber", "Haber", 5, daysAgo = 1),
        )
        assertEquals("https://yeni.com/haber", index.search("haber").first().url)
    }

    @Test
    fun siteNameBeatsWordInsideTitle() {
        val index = index(
            visit("https://blog.com/a", "Neden youtube izliyoruz", 3, daysAgo = 1),
            visit("https://www.youtube.com/", "Ana sayfa", 3, daysAgo = 1),
        )
        assertEquals("https://www.youtube.com/", index.search("you").first().url)
    }

    @Test
    fun everyWordMustMatchSomewhere() {
        val index = index(
            visit("https://www.youtube.com/watch?v=1", "Kedi videoları", 1, daysAgo = 1),
            visit("https://www.youtube.com/watch?v=2", "Köpek videoları", 1, daysAgo = 1),
        )
        assertEquals(listOf("https://www.youtube.com/watch?v=1"), index.search("kedi youtube").map { it.url })
        assertTrue(index.search("kedi ankara").isEmpty())
        assertTrue(index.search("  ").isEmpty())
    }

    @Test
    fun bookmarkAndHistoryOfSamePageAppearOnce() {
        val index = index(
            visit("https://a.com/x", "Tarif", 4, daysAgo = 2),
            bookmarks = listOf(Bookmark(url = "https://a.com/x", title = "Tarif", createdAt = now - 90 * day)),
        )
        val hits = index.search("tarif")
        assertEquals(1, hits.size)
        assertTrue(hits.single().bookmark)
    }

    @Test
    fun completesOnlyFamiliarSiteNames() {
        val index = index(
            visit("https://www.youtube.com/watch?v=1", "Video", 9, daysAgo = 1),
            visit("https://yokus.com/", "Bir kez", 1, daysAgo = 1),
            visit("http://modem.yerel/", "Modem", 5, daysAgo = 1),
        )
        assertEquals(HistoryIndex.Completion("tube.com", "https://www.youtube.com/"), index.complete("you"))
        assertEquals("tube.com", index.complete("YOU")?.suffix)
        assertEquals("http://modem.yerel/", index.complete("mod")?.url)
        assertNull(index.complete("yok"))
        assertNull(index.complete("y"))
        assertNull(index.complete("youtube.com"))
        assertNull(index.complete("you tube"))
        assertNull(index.complete("youtube.com/w"))
    }
}
