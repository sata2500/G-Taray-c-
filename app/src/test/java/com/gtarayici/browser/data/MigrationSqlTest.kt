package com.gtarayici.browser.data

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Veritabanı geçişleri gerçek SQLite'ta: eski sürümün verisi kaybolmamalı ve sonuç, Room'un o sürüm için yazdığı şemayla
 * aynı olmalı (Room uyuşmayan şemada uygulamayı açtırmaz).
 */
class MigrationSqlTest {
    private val schemas = File("schemas/com.gtarayici.browser.data.AppDatabase")
    private val latest = MIGRATION_SQL.keys.max() + 1

    private fun schema(version: Int) = JSONObject(File(schemas, "$version.json").readText()).getJSONObject("database")

    private fun create(version: Int): Connection = DriverManager.getConnection("jdbc:sqlite::memory:").also { db ->
        val entities = schema(version).getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.run(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) db.run(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }

    private fun Connection.run(sql: String) = createStatement().use { it.executeUpdate(sql) }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { result ->
            buildList { while (result.next()) add((1..result.metaData.columnCount).map { result.getObject(it) }) }
        }
    }

    private fun Connection.migrate(from: Int, to: Int) = (from until to).forEach { v -> MIGRATION_SQL.getValue(v).forEach { run(it) } }

    /** Tablolar, sütunlar (tür, zorunluluk, varsayılan, anahtar sırası) ve dizinler. */
    private fun Connection.shape(): Map<String, Any> =
        rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").associate { (table) ->
            val columns = rows("PRAGMA table_info(`$table`)").map { it.drop(1) }.toSet()
            val indices = rows("PRAGMA index_list(`$table`)").filter { it[3] == "c" }
                .map { index -> Triple(index[1], index[2], rows("PRAGMA index_info(`${index[1]}`)").map { it[2] }) }.toSet()
            table.toString() to (columns to indices)
        }

    @Test
    fun `her surumden sonrakine gecis Room semasini verir`() {
        (1 until latest).forEach { from ->
            val migrated = create(from).apply { migrate(from, from + 1) }.use { it.shape() }
            assertEquals("v$from → v${from + 1}", create(from + 1).use { it.shape() }, migrated)
        }
    }

    @Test
    fun `her gecisin komutlari ve semasi var`() {
        assertEquals((1 until latest).toSet(), MIGRATION_SQL.keys)
        assertEquals(latest, schema(latest).getInt("version"))
    }

    @Test
    fun `ilk surumden son surume gecmis ve yer imleri korunur`() {
        create(1).use { db ->
            db.run("INSERT INTO history (url, title, lastVisited, visitCount) VALUES ('https://example.com/', 'Örnek', 1000, 3)")
            db.run("INSERT INTO bookmarks (id, url, title, createdAt) VALUES (7, 'https://example.org/', 'Yer imi', 2000)")
            db.migrate(1, latest)
            assertEquals(listOf(listOf<Any?>(DEFAULT_PROFILE_ID, "https://example.com/", "Örnek", 1000, 3)), db.rows("SELECT profileId, url, title, lastVisited, visitCount FROM history"))
            assertEquals(listOf(listOf<Any?>(7, DEFAULT_PROFILE_ID, "https://example.org/", "Yer imi", "")), db.rows("SELECT id, profileId, url, title, folder FROM bookmarks"))
        }
    }

    @Test
    fun `dorduncu surumden gecince parolalar durur`() {
        create(4).use { db ->
            db.run("INSERT INTO logins VALUES ('g', 'default', 'https://a.example', 'a.example', NULL, NULL, '', '', 'sifreli-ad', 'sifreli-parola', 1, 2, 3, 4)")
            db.migrate(4, latest)
            assertEquals(listOf(listOf<Any?>("g", "sifreli-parola")), db.rows("SELECT guid, password FROM logins"))
            assertEquals(0, db.rows("SELECT * FROM closed_tabs").size)
        }
    }

    @Test
    fun `liste sinirini asan en eski kapatilan sekmeler silinir`() {
        create(latest).use { db ->
            (1..5).forEach { db.run("INSERT INTO closed_tabs VALUES ('t$it', 'default', 'https://a.example/$it', '', $it)") }
            db.run("INSERT INTO closed_tabs VALUES ('baska', 'is', 'https://a.example/', '', 0)")
            // ClosedTabDao.trim ile aynı komut.
            db.run("DELETE FROM closed_tabs WHERE profileId = 'default' AND tabId NOT IN (SELECT tabId FROM closed_tabs WHERE profileId = 'default' ORDER BY closedAt DESC LIMIT 2)")
            assertEquals(listOf("baska", "t4", "t5"), db.rows("SELECT tabId FROM closed_tabs ORDER BY tabId").map { it[0] })
        }
    }
}
