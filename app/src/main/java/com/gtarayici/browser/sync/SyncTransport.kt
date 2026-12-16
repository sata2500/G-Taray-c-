package com.gtarayici.browser.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Eşitleme sunucusunun verdiği, kullanıcıya anlatılabilen hatalar. */
class SyncException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        /** İnternet yok ya da sunucuya ulaşılamadı. */
        NETWORK,

        /** Bu anahtarla açılmış bir eşitleme yok (anahtar ya da sunucu yanlış). */
        NO_ACCOUNT,

        /** Sunucu anahtarı tanımadı (başka bir anahtarla açılmış). */
        UNAUTHORIZED,

        /** Sunucudaki hesap sınırı dolu. */
        FULL,

        /** Sunucu kurulumu eksik (veritabanı bağlanmamış) ya da beklenmedik yanıt verdi. */
        SERVER,
    }
}

/** Eşitleme sunucusuyla HTTPS üzerinden konuşur (bkz. tools/sync-server). İstekler VPN açıksa VPN'den gider. */
class HttpSyncTransport(
    private val server: String,
    private val keys: SyncKeys,
    private val proxy: () -> Proxy = { Proxy.NO_PROXY },
    private val clientName: String = "G-Tarayici",
) : SyncTransport {

    /** Hesabı açar ([create]) ya da var olduğunu denetler. */
    suspend fun account(create: Boolean) {
        request(if (create) "PUT" else "GET", "/v1/account", null)
    }

    suspend fun deleteAccount() {
        request("DELETE", "/v1/account", null)
    }

    override suspend fun pull(since: Long): RemotePage {
        val json = request("GET", "/v1/records?since=$since", null)
        val list = json.optJSONArray("records") ?: JSONArray()
        val records = (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            RemoteRecord(o.optString("c"), o.optString("id"), o.optString("d"), o.optLong("s"))
        }
        return RemotePage(records, json.optBoolean("more"), json.optLong("seq", since))
    }

    override suspend fun push(records: List<OutgoingRecord>): Long {
        val body = JSONObject().put(
            "records",
            JSONArray(records.map { JSONObject().put("c", it.collection).put("id", it.id).put("d", it.data) }),
        )
        return request("POST", "/v1/records", body.toString()).optLong("seq")
    }

    private suspend fun request(method: String, path: String, body: String?): JSONObject = withContext(Dispatchers.IO) {
        val connection = try {
            (URL(server + path).openConnection(proxy()) as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer ${keys.account}.${keys.token}")
                setRequestProperty("X-GT-Client", clientName)
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
        } catch (e: IOException) {
            throw SyncException(SyncException.Reason.NETWORK, e)
        }
        try {
            val code = try {
                connection.responseCode
            } catch (e: IOException) {
                throw SyncException(SyncException.Reason.NETWORK, e)
            }
            val text = runCatching {
                (if (code < 400) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }
            }.getOrNull().orEmpty()
            when (code) {
                in 200..299 -> runCatching { JSONObject(text) }.getOrElse { throw SyncException(SyncException.Reason.SERVER, it) }
                401, 409 -> throw SyncException(SyncException.Reason.UNAUTHORIZED)
                403 -> throw SyncException(SyncException.Reason.FULL)
                404 -> throw SyncException(
                    if (text.contains("no_account")) SyncException.Reason.NO_ACCOUNT else SyncException.Reason.SERVER,
                )
                else -> throw SyncException(SyncException.Reason.SERVER)
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT = 20_000
    }
}
