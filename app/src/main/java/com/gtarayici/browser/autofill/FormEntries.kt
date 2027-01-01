package com.gtarayici.browser.autofill

import java.time.LocalDate
import org.json.JSONObject

/** Kayıtlı adres; alanlar motorun form doldurma alanlarıyla aynıdır. [region] il, [city] ilçe (ya da yabancı adreste şehir). */
data class SavedAddress(
    val guid: String = "",
    val name: String = "",
    val organization: String = "",
    val street: String = "",
    val city: String = "",
    val region: String = "",
    val postalCode: String = "",
    val country: String = "TR",
    val phone: String = "",
    val email: String = "",
) {
    val isEmpty: Boolean get() = listOf(name, street, city, region, phone, email).all { it.isBlank() }

    /** Listede ikinci satır: "Çiçek Sok. 5, Kadıköy, İstanbul". */
    val summary: String
        get() = listOf(street.replace(Regex("\\s*\\n\\s*"), " "), city, region).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { email.ifEmpty { phone } }

    fun toJson(): String = JSONObject()
        .put("name", name).put("organization", organization).put("street", street).put("city", city).put("region", region)
        .put("postalCode", postalCode).put("country", country).put("phone", phone).put("email", email).toString()

    /** Aynı kişinin aynı adresi mi? Büyük-küçük harf ve boşluk farkı sayılmaz. */
    fun sameAs(other: SavedAddress): Boolean =
        plain(name) == plain(other.name) && plain(street) == plain(other.street) && plain(postalCode) == plain(other.postalCode) &&
            (plain(street).isNotEmpty() || plain(email) == plain(other.email))

    private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    companion object {
        fun parse(guid: String, json: String): SavedAddress = JSONObject(json).let {
            SavedAddress(
                guid, it.optString("name"), it.optString("organization"), it.optString("street"), it.optString("city"), it.optString("region"),
                it.optString("postalCode"), it.optString("country"), it.optString("phone"), it.optString("email"),
            )
        }
    }
}

/** Kayıtlı kart. Güvenlik kodu (CVV) hiçbir zaman saklanmaz; kullanıcı her ödemede kendisi yazar. */
data class SavedCard(
    val guid: String = "",
    val holder: String = "",
    val number: String = "",
    val month: Int = 0,
    val year: Int = 0,
) {
    val masked: String get() = "•••• " + number.takeLast(4)
    val network: String get() = CardNumbers.network(number)
    val expiry: String get() = if (month in 1..12 && year > 0) "%02d/%02d".format(java.util.Locale.ROOT, month, year % 100) else ""

    fun expired(today: LocalDate = LocalDate.now()): Boolean = year > 0 && (year < today.year || (year == today.year && month < today.monthValue))

    fun toJson(): String = JSONObject().put("holder", holder).put("number", number).put("month", month).put("year", year).toString()

    companion object {
        fun parse(guid: String, json: String): SavedCard = JSONObject(json).let {
            SavedCard(guid, it.optString("holder"), it.optString("number"), it.optInt("month"), it.optInt("year"))
        }
    }
}

/** Kart numarası ve son kullanma tarihi kuralları (saf, test edilebilir). */
object CardNumbers {
    fun digits(text: String): String = text.filter { it in '0'..'9' }

    /** Uzunluk ve Luhn denetimi: yanlış yazılmış numara kaydedilmesin. */
    fun valid(text: String): Boolean {
        val number = digits(text)
        if (number.length !in 12..19) return false
        val sum = number.reversed().mapIndexed { index, c ->
            val digit = c - '0'
            if (index % 2 == 0) digit else (digit * 2).let { if (it > 9) it - 9 else it }
        }.sum()
        return sum % 10 == 0
    }

    fun network(number: String): String = when {
        number.startsWith("9792") -> "Troy"
        number.startsWith("4") -> "Visa"
        number.take(2).toIntOrNull() in 51..55 || number.take(4).toIntOrNull() in 2221..2720 -> "Mastercard"
        number.startsWith("34") || number.startsWith("37") -> "American Express"
        number.startsWith("6") -> "Maestro"
        else -> ""
    }

    /** "4111111111111111" → "4111 1111 1111 1111". */
    fun grouped(number: String): String = digits(number).chunked(4).joinToString(" ")

    /** "7/28", "07/2028", "0728" → (7, 2028); anlaşılmazsa null. */
    fun expiry(text: String): Pair<Int, Int>? {
        val parts = text.split('/', '-', '.', ' ').map(::digits).filter { it.isNotEmpty() }
        val (month, year) = when {
            parts.size == 2 -> parts[0] to parts[1]
            parts.size == 1 && parts[0].length in listOf(4, 6) -> parts[0].take(2) to parts[0].drop(2)
            else -> return null
        }
        val m = month.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        return fullYear(year)?.let { m to it }
    }

    /** Sitelerin iki ya da dört haneli yazdığı yıl. */
    fun fullYear(text: String): Int? = when (text.length) {
        2 -> text.toIntOrNull()?.plus(2000)
        4 -> text.toIntOrNull()?.takeIf { it in 2000..2099 }
        else -> null
    }
}
