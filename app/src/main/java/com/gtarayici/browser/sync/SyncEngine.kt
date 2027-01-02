package com.gtarayici.browser.sync

import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** Eşitlenen tek kayıt: doğal anahtarı (ör. "profil\nadres"), içeriği ve çakışmada kullanılan değişiklik zamanı. */
class SyncItem(val key: String, val body: JSONObject, val modified: Long) {
    /** İçeriğin değişip değişmediğini anlamak için: anahtarlar sıralı yazılır, böylece her cihazda aynı çıkar. */
    val hash: String by lazy { sha256(key + "\n" + canonical(body)) }
}

/** Bir koleksiyonun bu cihazdaki tarafı (yer imleri, parolalar…). */
interface SyncCollection {
    /** Sunucudaki koleksiyon adı (kısa, şifrelenmez): p, b, l, h, f. */
    val name: String

    /** Silmeler eşitlenir mi? Profillerde hayır: bir cihazda silinen profil diğerlerinde kalır. */
    val syncsDeletes: Boolean get() = true

    suspend fun snapshot(): List<SyncItem>

    /** Uzak kaydı yerele yazar. Yazılamadıysa (ör. ait olduğu profil yoksa) false. */
    suspend fun apply(item: SyncItem): Boolean

    suspend fun remove(key: String)
}

class RemoteRecord(val collection: String, val id: String, val data: String, val seq: Long)

class RemotePage(val records: List<RemoteRecord>, val more: Boolean, val seq: Long)

class OutgoingRecord(val collection: String, val id: String, val data: String)

/** Sunucuyla konuşan taraf (HTTP; denemelerde sahte). */
interface SyncTransport {
    suspend fun pull(since: Long): RemotePage

    /** Yazar; sunucunun yeni sıra numarasını döner. */
    suspend fun push(records: List<OutgoingRecord>): Long
}

/**
 * Son eşitlemede her kaydın hangi halde olduğu ("ayna"). Yerelde neyin değiştiğini ve neyin silindiğini, veritabanına
 * dokunmadan, bu aynayla karşılaştırarak anlarız.
 */
class SyncState(
    var account: String = "",
    var lastSeq: Long = 0,
    /** Bir sonraki eşitleme sunucudaki her şeyi baştan çeksin mi (ör. bir koleksiyon yeniden açıldı). */
    var fullPull: Boolean = true,
    /** "koleksiyon/kimlik" → [özet, doğal anahtar]. */
    val mirror: MutableMap<String, Pair<String, String>> = mutableMapOf(),
) {
    fun forget(collection: String) {
        mirror.keys.removeAll { it.startsWith("$collection/") }
        fullPull = true
    }

    fun toJson(): JSONObject = JSONObject()
        .put("account", account)
        .put("lastSeq", lastSeq)
        .put("fullPull", fullPull)
        .put("mirror", JSONObject().also { m -> mirror.forEach { (k, v) -> m.put(k, JSONArray().put(v.first).put(v.second)) } })

    companion object {
        fun fromJson(json: JSONObject): SyncState {
            val state = SyncState(json.optString("account"), json.optLong("lastSeq"), json.optBoolean("fullPull", true))
            json.optJSONObject("mirror")?.let { m ->
                m.keys().forEach { k -> m.optJSONArray(k)?.let { a -> state.mirror[k] = a.optString(0) to a.optString(1) } }
            }
            return state
        }
    }
}

/** Bir eşitlemenin sonucu: bu cihaza gelen ve sunucuya giden değişiklik sayıları. */
data class SyncResult(val received: Int, val sent: Int, val skipped: Int)

/**
 * Eşitleme: önce sunucudaki yeni değişiklikler çekilir ve yerele uygulanır, sonra yereldeki değişiklikler gönderilir.
 *
 * Çakışma kuralları (aynı kayıt iki cihazda da değiştiyse):
 * - İkisi aynı içerikteyse hiçbir şey yapılmaz.
 * - Yerel kayıt son eşitlemeden beri değişmediyse uzaktaki kazanır.
 * - İkisi de değiştiyse değişiklik zamanı yeni olan kazanır; eşitlikte uzaktaki.
 * - Uzakta silinip yerelde değişen kayıt, yereldeki değişiklik silmeden yeniyse kalır.
 * - Yerelde silinip uzakta değişmeyen kayıt silinmiş kalır; uzakta değiştiyse geri gelir.
 */
class SyncEngine(private val crypto: SyncCrypto, private val transport: SyncTransport, private val clock: () -> Long = System::currentTimeMillis) {

    suspend fun sync(collections: List<SyncCollection>, state: SyncState): SyncResult {
        val byName = collections.associateBy { it.name }
        // Yerel kayıtlar, kimlikleriyle.
        val local = collections.associate { c ->
            c.name to c.snapshot().associateBy { crypto.recordId(c.name, it.key) }.toMutableMap()
        }

        // 1) Çek: aynı kaydın birden çok değişikliği gelirse sonuncusu geçerlidir (sayfalar sıra numarasına göre).
        val remote = LinkedHashMap<String, Pair<String, Payload>>()
        var since = if (state.fullPull) 0L else state.lastSeq
        var skipped = 0
        while (true) {
            val page = transport.pull(since)
            for (r in page.records) {
                if (r.collection !in byName) continue
                val payload = runCatching { Payload.parse(crypto.open(r.collection, r.id, r.data)) }.getOrNull()
                if (payload == null) {
                    skipped++
                    continue
                }
                val slot = "${r.collection}/${r.id}"
                remote.remove(slot)
                remote[slot] = r.collection to payload
            }
            since = maxOf(since, page.seq)
            if (!page.more || page.records.isEmpty()) break
        }

        // Profiller önce uygulanır: diğer kayıtlar ait oldukları profile yazılır.
        val ordered = remote.entries.sortedBy { (_, v) -> if (v.first == PROFILES) 0 else 1 }
        var received = 0
        var failed = false
        for ((slot, value) in ordered) {
            val (name, payload) = value
            val collection = byName.getValue(name)
            val id = slot.substringAfter('/')
            val mirrored = state.mirror[slot]
            val mine = local.getValue(name)[id]
            if (payload.deletedAt != null) {
                if (!collection.syncsDeletes) continue
                when {
                    mine == null -> state.mirror.remove(slot)
                    mirrored?.first == mine.hash || mine.modified <= payload.deletedAt -> {
                        collection.remove(mine.key)
                        local.getValue(name).remove(id)
                        state.mirror.remove(slot)
                        received++
                    }
                    // Yerel değişiklik silmeden yeni: kayıt kalır ve aşağıda yeniden gönderilir.
                    else -> state.mirror.remove(slot)
                }
                continue
            }
            val theirs = payload.item!!
            val take = when {
                mine == null -> !(collection.syncsDeletes && mirrored?.first == theirs.hash)
                mine.hash == theirs.hash -> {
                    state.mirror[slot] = theirs.hash to theirs.key
                    false
                }
                mirrored?.first == mine.hash -> true
                else -> theirs.modified >= mine.modified
            }
            if (!take) continue
            if (collection.apply(theirs)) {
                local.getValue(name)[id] = theirs
                state.mirror[slot] = theirs.hash to theirs.key
                received++
            } else {
                failed = true
            }
        }

        // 2) Gönder: aynadakinden farklı olanlar ve yerelde silinenler.
        val outgoing = ArrayList<Pair<OutgoingRecord, () -> Unit>>()
        for (collection in collections) {
            val name = collection.name
            val items = local.getValue(name)
            for ((id, item) in items) {
                val slot = "$name/$id"
                if (state.mirror[slot]?.first == item.hash) continue
                val data = crypto.seal(name, id, Payload.item(item))
                outgoing += OutgoingRecord(name, id, data) to { state.mirror[slot] = item.hash to item.key }
            }
            if (!collection.syncsDeletes) continue
            val gone = state.mirror.entries.filter { it.key.startsWith("$name/") && it.key.substringAfter('/') !in items }
            for ((slot, value) in gone.map { it.key to it.value }) {
                val id = slot.substringAfter('/')
                val data = crypto.seal(name, id, Payload.deleted(value.second, clock()))
                outgoing += OutgoingRecord(name, id, data) to { state.mirror.remove(slot) }
            }
        }
        for (chunk in outgoing.chunked(PUSH_CHUNK)) {
            transport.push(chunk.map { it.first })
            chunk.forEach { it.second() }
        }

        state.lastSeq = since
        // Uygulanamayan kayıt varsa bir dahaki sefere her şey baştan çekilir (kayıt kaybolmasın).
        state.fullPull = failed
        return SyncResult(received = received, sent = outgoing.size, skipped = skipped)
    }

    /** Şifreli kutunun içi: {"v":1,"k":anahtar,"m":zaman,"b":içerik} ya da silme için {"v":1,"k":anahtar,"x":zaman}. */
    private class Payload(val item: SyncItem?, val deletedAt: Long?) {
        companion object {
            fun item(item: SyncItem): String =
                JSONObject().put("v", 1).put("k", item.key).put("m", item.modified).put("b", item.body).toString()

            fun deleted(key: String, at: Long): String = JSONObject().put("v", 1).put("k", key).put("x", at).toString()

            fun parse(text: String): Payload? {
                val json = JSONObject(text)
                if (json.optInt("v") != 1) return null
                val key = json.optString("k").takeIf { it.isNotEmpty() } ?: return null
                if (json.has("x")) return Payload(SyncItem(key, JSONObject(), 0), json.getLong("x"))
                val body = json.optJSONObject("b") ?: return null
                return Payload(SyncItem(key, body, json.optLong("m")), null)
            }
        }
    }

    companion object {
        const val PROFILES = "p"
        const val BOOKMARKS = "b"
        const val LOGINS = "l"
        const val HISTORY = "h"
        const val FORMS = "f"
        private const val PUSH_CHUNK = 200
    }
}

internal fun canonical(json: JSONObject): String =
    json.keys().asSequence().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canonicalValue(json.get(k)) }

private fun canonicalValue(v: Any?): String = when (v) {
    is JSONObject -> canonical(v)
    is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonicalValue(v.get(it)) }
    is String -> JSONObject.quote(v)
    null, JSONObject.NULL -> "null"
    else -> v.toString()
}

private fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
