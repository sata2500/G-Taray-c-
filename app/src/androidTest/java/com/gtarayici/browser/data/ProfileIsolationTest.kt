package com.gtarayici.browser.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Profiller birbirinin geçmişini ve yer imlerini görmemeli; bir profili temizlemek diğerine dokunmamalı. */
@RunWith(AndroidJUnit4::class)
class ProfileIsolationTest {
    private lateinit var db: AppDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    }

    @After
    fun close() = db.close()

    @Test
    fun gecmisProfileGoreAyrilir() = runBlocking {
        db.history().upsert(HistoryEntry(DEFAULT_PROFILE_ID, "https://a.example/", "A", 1))
        db.history().upsert(HistoryEntry("is", "https://b.example/", "B", 2))

        assertEquals(listOf("https://a.example/"), db.history().candidates(DEFAULT_PROFILE_ID).map { it.url })
        assertNull(db.history().find("is", "https://a.example/"))

        db.history().clear("is")
        assertTrue(db.history().candidates("is").isEmpty())
        assertEquals(1, db.history().candidates(DEFAULT_PROFILE_ID).size)
    }

    @Test
    fun ayniAdresHerProfildeAyriYerImiOlur() = runBlocking {
        db.bookmarks().upsert(Bookmark(profileId = DEFAULT_PROFILE_ID, url = "https://c.example/", title = "C"))
        db.bookmarks().upsert(Bookmark(profileId = "is", url = "https://c.example/", title = "C iş"))

        assertEquals(1, db.bookmarks().list(DEFAULT_PROFILE_ID).size)
        assertEquals("C iş", db.bookmarks().list("is").single().title)

        db.bookmarks().clear(DEFAULT_PROFILE_ID)
        assertTrue(db.bookmarks().list(DEFAULT_PROFILE_ID).isEmpty())
        assertEquals(1, db.bookmarks().list("is").size)
    }
}
