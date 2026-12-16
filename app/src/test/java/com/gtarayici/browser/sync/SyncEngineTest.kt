package com.gtarayici.browser.sync

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** İki "cihaz", sahte bir sunucu üzerinden eşitlenir. */
class SyncEngineTest {

    /** Sunucunun basit kopyası: her yazılan kayıt yeni bir sıra numarası alır. */
    private class FakeServer : SyncTransport {
        val records = LinkedHashMap<String, RemoteRecord>()
        var seq = 0L
        var pageSize = 500

        override suspend fun pull(since: Long): RemotePage {
            val all = records.values.filter { it.seq > since }.sortedBy { it.seq }
            val page = all.take(pageSize)
            return RemotePage(page, more = all.size > page.size, seq = page.lastOrNull()?.seq ?: seq)
        }

        override suspend fun push(records: List<OutgoingRecord>): Long {
            for (r in records) {
                seq++
                this.records["${r.collection}/${r.id}"] = RemoteRecord(r.collection, r.id, r.data, seq)
            }
            return seq
        }
    }

    /** Bellekte duran bir koleksiyon; [order] uygulama sırasını kaydeder. */
    private class FakeCollection(
        override val name: String,
        override val syncsDeletes: Boolean = true,
        val order: MutableList<String> = mutableListOf(),
    ) : SyncCollection {
        val items = LinkedHashMap<String, SyncItem>()
        var refuse = false

        fun put(key: String, title: String, modified: Long) {
            items[key] = SyncItem(key, JSONObject().put("t", title), modified)
        }

        fun title(key: String): String? = items[key]?.body?.optString("t")

        override suspend fun snapshot() = items.values.toList()

        override suspend fun apply(item: SyncItem): Boolean {
            if (refuse) return false
            order += "$name:${item.key}"
            items[item.key] = item
            return true
        }

        override suspend fun remove(key: String) {
            items.remove(key)
        }
    }

    private class Device(server: FakeServer, keys: SyncKeys, var now: Long = 1_000) {
        val order = mutableListOf<String>()
        val profiles = FakeCollection(SyncEngine.PROFILES, syncsDeletes = false, order = order)
        val bookmarks = FakeCollection(SyncEngine.BOOKMARKS, order = order)
        var state = SyncState(keys.account, 0, true)
        private val engine = SyncEngine(SyncCrypto(keys), server) { now }

        fun sync(): SyncResult = runBlocking {
            val result = engine.sync(listOf(profiles, bookmarks), state)
            // Her seferinde diske yazılıp okunmuş gibi.
            state = SyncState.fromJson(state.toJson())
            result
        }
    }

    private val server = FakeServer()
    private val keys = SyncKey.generate().derive()
    private val phone = Device(server, keys)
    private val tablet = Device(server, keys)

    @Test
    fun firstSyncJoinsBothSides() {
        phone.bookmarks.put("default\na", "A", 10)
        tablet.bookmarks.put("default\nb", "B", 20)
        phone.sync()
        tablet.sync()
        phone.sync()
        assertEquals(setOf("default\na", "default\nb"), phone.bookmarks.items.keys)
        assertEquals(setOf("default\na", "default\nb"), tablet.bookmarks.items.keys)
        // Değişiklik yoksa hiçbir şey gönderilmez.
        assertEquals(0, phone.sync().sent)
        assertEquals(0, tablet.sync().sent)
    }

    @Test
    fun serverNeverSeesPlainText() {
        phone.bookmarks.put("default\nhttps://gizli.ornek", "Gizli başlık", 10)
        phone.sync()
        val raw = server.records.values.joinToString { it.id + it.data }
        assertFalse(raw.contains("gizli"))
        assertFalse(raw.contains("Gizli"))
    }

    @Test
    fun editsTravel() {
        phone.bookmarks.put("default\na", "A", 10)
        phone.sync()
        tablet.sync()
        tablet.bookmarks.put("default\na", "A yeni", 30)
        tablet.sync()
        phone.sync()
        assertEquals("A yeni", phone.bookmarks.title("default\na"))
    }

    @Test
    fun localDeleteRemovesEverywhere() {
        phone.bookmarks.put("default\na", "A", 10)
        phone.sync()
        tablet.sync()
        phone.bookmarks.items.remove("default\na")
        phone.now = 50
        phone.sync()
        tablet.sync()
        assertNull(tablet.bookmarks.items["default\na"])
        // Silinen kayıt geri gelmez.
        phone.sync()
        assertNull(phone.bookmarks.items["default\na"])
    }

    @Test
    fun editNewerThanRemoteDeleteSurvives() {
        phone.bookmarks.put("default\na", "A", 10)
        phone.sync()
        tablet.sync()
        phone.bookmarks.items.remove("default\na")
        phone.now = 50
        phone.sync()
        tablet.bookmarks.put("default\na", "A düzenlendi", 80)
        tablet.sync()
        phone.sync()
        assertEquals("A düzenlendi", tablet.bookmarks.title("default\na"))
        assertEquals("A düzenlendi", phone.bookmarks.title("default\na"))
    }

    @Test
    fun conflictsGoToTheNewerChange() {
        phone.bookmarks.put("default\na", "A", 10)
        phone.sync()
        tablet.sync()
        phone.bookmarks.put("default\na", "telefon", 40)
        tablet.bookmarks.put("default\na", "tablet", 60)
        phone.sync()
        tablet.sync()
        phone.sync()
        assertEquals("tablet", phone.bookmarks.title("default\na"))
        assertEquals("tablet", tablet.bookmarks.title("default\na"))
    }

    @Test
    fun profilesAreAppliedFirst() {
        phone.bookmarks.put("work\na", "A", 10)
        phone.profiles.put("work", "İş", 5)
        phone.sync()
        tablet.sync()
        assertEquals("p:work", tablet.order.first())
        assertTrue(tablet.order.contains("b:work\na"))
    }

    @Test
    fun profileDeletesAreNotSent() {
        phone.profiles.put("work", "İş", 5)
        phone.sync()
        tablet.sync()
        phone.profiles.items.remove("work")
        assertEquals(0, phone.sync().sent)
        tablet.sync()
        assertEquals("İş", tablet.profiles.title("work"))
    }

    @Test
    fun failedApplyRetriesFromTheStart() {
        phone.bookmarks.put("default\na", "A", 10)
        phone.sync()
        tablet.bookmarks.refuse = true
        tablet.sync()
        assertTrue(tablet.state.fullPull)
        tablet.bookmarks.refuse = false
        tablet.sync()
        assertEquals("A", tablet.bookmarks.title("default\na"))
        assertFalse(tablet.state.fullPull)
    }

    @Test
    fun pagesAreFollowed() {
        server.pageSize = 3
        repeat(10) { phone.bookmarks.put("default\n$it", "B$it", 10L + it) }
        phone.sync()
        tablet.sync()
        assertEquals(10, tablet.bookmarks.items.size)
        assertEquals(server.seq, tablet.state.lastSeq)
    }

    @Test
    fun recordsFromAnotherKeyAreSkipped() {
        val stranger = Device(server, SyncKey.generate().derive())
        stranger.bookmarks.put("default\nx", "X", 10)
        stranger.sync()
        val result = tablet.sync()
        assertEquals(1, result.skipped)
        assertTrue(tablet.bookmarks.items.isEmpty())
    }
}
