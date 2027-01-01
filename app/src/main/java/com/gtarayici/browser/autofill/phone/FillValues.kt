package com.gtarayici.browser.autofill.phone

import com.gtarayici.browser.autofill.SavedAddress
import com.gtarayici.browser.autofill.SavedCard
import com.gtarayici.browser.passwords.SavedLogin
import java.util.Locale

/** Kutuya yazılacak değerler: ilki tercih edilen, diğerleri açılır listede aranacak başka yazımlar (saf, test edilebilir). */
object FillValues {
    fun of(login: SavedLogin, kind: FieldKind): List<String> = when (kind) {
        FieldKind.USERNAME -> listOf(login.username)
        FieldKind.PASSWORD, FieldKind.NEW_PASSWORD -> listOf(login.password)
        else -> emptyList()
    }.filter { it.isNotEmpty() }

    /** [max]: kutunun aldığı en çok karakter (bilinmiyorsa 0). [month]: `type="month"` kutusu. */
    fun of(card: SavedCard, kind: FieldKind, max: Int = 0, month: Boolean = false): List<String> {
        val m = "%02d".format(Locale.ROOT, card.month)
        val yy = "%02d".format(Locale.ROOT, card.year % 100)
        return when (kind) {
            FieldKind.CARD_NUMBER -> listOf(card.number)
            FieldKind.CARD_HOLDER -> listOf(card.holder)
            FieldKind.CARD_EXPIRY -> listOf(if (month) "${card.year}-$m" else if (max == 4) m + yy else if (max == 7) "$m/${card.year}" else "$m/$yy")
            FieldKind.CARD_MONTH -> listOf(m, card.month.toString())
            FieldKind.CARD_YEAR -> if (max == 2) listOf(yy, card.year.toString()) else listOf(card.year.toString(), yy)
            else -> emptyList()
        }.filter { it.isNotEmpty() }
    }

    fun of(address: SavedAddress, kind: FieldKind): List<String> {
        val names = address.name.trim().split(Regex("\\s+"))
        return when (kind) {
            FieldKind.NAME -> listOf(address.name)
            FieldKind.GIVEN_NAME -> listOf(if (names.size > 1) names.dropLast(1).joinToString(" ") else address.name)
            FieldKind.FAMILY_NAME -> listOf(if (names.size > 1) names.last() else "")
            FieldKind.ORGANIZATION -> listOf(address.organization)
            FieldKind.STREET -> listOf(address.street)
            FieldKind.CITY -> listOf(address.city)
            FieldKind.REGION -> listOf(address.region)
            FieldKind.POSTAL_CODE -> listOf(address.postalCode)
            FieldKind.COUNTRY -> if (address.country.isBlank()) emptyList() else {
                val locale = Locale.Builder().setRegion(address.country).build()
                listOf(locale.getDisplayCountry(Locale.forLanguageTag("tr")), locale.getDisplayCountry(Locale.ENGLISH), address.country)
            }
            FieldKind.PHONE -> listOf(address.phone)
            FieldKind.EMAIL -> listOf(address.email)
            else -> emptyList()
        }.filter { it.isNotBlank() }
    }

    /** Açılır listede değerin sırası; harf büyüklüğü ve Türkçe harf farkı sayılmaz. Yoksa null. */
    fun pick(options: List<String>, values: List<String>): Int? = values.firstNotNullOfOrNull { value ->
        val wanted = com.gtarayici.browser.autofill.Provinces.plain(value)
        options.indexOfFirst { com.gtarayici.browser.autofill.Provinces.plain(it) == wanted }.takeIf { it >= 0 }
    }
}
