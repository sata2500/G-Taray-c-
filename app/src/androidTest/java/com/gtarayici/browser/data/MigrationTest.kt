package com.gtarayici.browser.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Veritabanı göçleri gerçek SQLite üzerinde denenir: eski sürümden yükseltilen kullanıcının geçmişi ve yer imleri
 * kaybolmamalı, son şema da Room'un beklediğiyle birebir aynı olmalı.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    private val dbName = "migration-test"

    @Test
    fun surum1denSonSurumeVeriKorunur() {
        helper.createDatabase(dbName, 1).apply {
            execSQL("INSERT INTO history (url, title, lastVisited, visitCount) VALUES ('https://example.com/', 'Örnek', 1000, 3)")
            execSQL("INSERT INTO bookmarks (id, url, title, createdAt) VALUES (7, 'https://example.org/', 'Yer imi', 2000)")
            close()
        }

        val db = helper.runMigrationsAndValidate(
            dbName,
            4,
            true,
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
        )

        db.query("SELECT profileId, url, title, visitCount FROM history").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(DEFAULT_PROFILE_ID, c.getString(0))
            assertEquals("https://example.com/", c.getString(1))
            assertEquals("Örnek", c.getString(2))
            assertEquals(3, c.getInt(3))
        }
        db.query("SELECT id, profileId, url, folder FROM bookmarks").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(7L, c.getLong(0))
            assertEquals(DEFAULT_PROFILE_ID, c.getString(1))
            assertEquals("https://example.org/", c.getString(2))
            assertEquals("", c.getString(3))
        }
        db.close()
    }

    @Test
    fun surum3ten4eParolaTablosuEklenir() {
        helper.createDatabase(dbName, 3).close()
        helper.runMigrationsAndValidate(dbName, 4, true, AppDatabase.MIGRATION_3_4).use { db ->
            db.query("SELECT COUNT(*) FROM logins").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }
}
