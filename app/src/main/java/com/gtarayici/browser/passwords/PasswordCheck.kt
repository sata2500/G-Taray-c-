package com.gtarayici.browser.passwords

import java.security.MessageDigest
import java.util.Locale

/** Parola denetiminin sonucu: bir kayıt birden çok listede olabilir. */
data class PasswordReport(val weak: List<SavedLogin>, val reused: List<List<SavedLogin>>) {
    /** Sorunlu kayıt sayısı (aynı kayıt bir kez sayılır). */
    val count: Int get() = (weak + reused.flatten()).distinctBy { it.guid }.size
}

/** Zayıf ve yinelenen parolaların bulunması (saf; hiçbir şey telefondan çıkmaz). */
object PasswordCheck {
    private val COMMON = setOf(
        "password", "parola", "sifre", "şifre", "qwerty", "qwertyuiop", "asdasd", "asdfgh", "abc", "admin", "welcome", "letmein", "iloveyou", "monkey", "dragon", "master",
        "login", "galatasaray", "fenerbahce", "fenerbahçe", "besiktas", "beşiktaş", "trabzonspor", "ataturk", "atatürk", "turkiye", "türkiye", "istanbul", "ankara", "izmir",
        "deneme", "test", "kullanici", "merhaba", "canim", "askim", "aşkım", "sevgi",
    )

    fun isWeak(password: String, username: String = ""): Boolean {
        val plain = password.lowercase(Locale.ROOT)
        val stem = plain.trim { !it.isLetter() }
        val name = username.substringBefore('@').lowercase(Locale.ROOT)
        val kinds = listOf(password.any(Char::isLowerCase), password.any(Char::isUpperCase), password.any(Char::isDigit), password.any { !it.isLetterOrDigit() }).count { it }
        return password.length < 8 ||
            password.toSet().size < 5 ||
            stem in COMMON ||
            (name.length >= 4 && stem == name.trim { !it.isLetter() }) ||
            (password.all(Char::isDigit) && password.length < 14) ||
            (kinds == 1 && password.length < 14) ||
            (kinds == 2 && password.length < 10)
    }

    fun report(logins: List<SavedLogin>): PasswordReport = PasswordReport(
        weak = logins.filter { isWeak(it.password, it.username) },
        // Aynı sitenin iki adresi (www., m.) yinelenen sayılmaz.
        reused = logins.groupBy { it.password }.values.filter { group -> group.map { it.host.removePrefix("m.") }.distinct().size > 1 }.sortedByDescending { it.size },
    )

    /** Sızıntı sorgusu için: özetin ilk 5 hanesi gönderilir, kalanı telefonda karşılaştırılır. */
    fun hash(password: String): Pair<String, String> =
        MessageDigest.getInstance("SHA-1").digest(password.toByteArray()).joinToString("") { "%02X".format(it) }.let { it.take(5) to it.drop(5) }

    /** Yanıttaki satırlar: "kalan özet:kaç kez görüldü". Dolgu satırlarının sayısı 0'dır. */
    fun seen(response: String, rest: String): Long = response.lineSequence()
        .map { it.trim().split(':') }.firstOrNull { it.size == 2 && it[0].equals(rest, ignoreCase = true) }?.get(1)?.toLongOrNull() ?: 0
}
