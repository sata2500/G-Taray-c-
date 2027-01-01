package com.gtarayici.browser.passwords

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.isSuccess

/**
 * Parolaların bilinen veri sızıntılarında geçip geçmediği (Have I Been Pwned, "Pwned Passwords"). Yalnızca kullanıcı isteyince
 * çalışır. Parola gönderilmez: özetinin 40 hanesinden ilk 5'i gider, dönen yüzlerce kayıt telefonda karşılaştırılır.
 */
class BreachCheck(private val client: () -> Client) {
    /** Sızmış kayıtların kimlikleri ve kaç kez görüldükleri. Ağ hatasında [java.io.IOException]. */
    suspend fun find(logins: List<SavedLogin>, progress: (Int, Int) -> Unit): Map<String, Long> = withContext(Dispatchers.IO) {
        val groups = logins.groupBy { PasswordCheck.hash(it.password) }
        val found = HashMap<String, Long>()
        groups.entries.forEachIndexed { index, (hash, same) ->
            ensureActive()
            val seen = PasswordCheck.seen(range(hash.first), hash.second)
            if (seen > 0) same.forEach { found[it.guid] = seen }
            progress(index + 1, groups.size)
        }
        found
    }

    private fun range(prefix: String): String {
        val request = Request(
            "https://api.pwnedpasswords.com/range/$prefix",
            // Dolgu: yanıtın boyundan hangi özetin sorulduğu anlaşılmasın.
            headers = MutableHeaders("Add-Padding" to "true"),
            connectTimeout = 15L to TimeUnit.SECONDS,
            readTimeout = 20L to TimeUnit.SECONDS,
            cookiePolicy = Request.CookiePolicy.OMIT,
            private = true,
        )
        return client().fetch(request).use { response ->
            if (!response.isSuccess) throw java.io.IOException("yanıt ${response.status}")
            response.body.string()
        }
    }
}
