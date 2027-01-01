package com.gtarayici.browser.autofill

import mozilla.components.concept.storage.Address
import mozilla.components.concept.storage.CreditCardEntry
import org.mozilla.geckoview.Autocomplete

/** Kayıtlar ile motorun adres ve kart türleri arasındaki çeviri. */
internal object FormMapping {
    fun card(entry: CreditCardEntry): SavedCard? {
        val year = CardNumbers.fullYear(entry.expiryYear) ?: return null
        val month = entry.expiryMonth.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        return SavedCard(entry.guid.orEmpty(), entry.name.trim(), CardNumbers.digits(entry.number), month, year)
    }

    fun card(entry: Autocomplete.CreditCard): SavedCard? {
        val year = CardNumbers.fullYear(entry.expirationYear) ?: return null
        val month = entry.expirationMonth.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        return SavedCard(entry.guid.orEmpty(), entry.name.trim(), CardNumbers.digits(entry.number), month, year)
    }

    fun address(entry: Address) = SavedAddress(
        name = entry.name.trim(),
        organization = entry.organization.trim(),
        street = entry.streetAddress.trim(),
        city = entry.addressLevel2.trim(),
        region = entry.addressLevel1.trim(),
        postalCode = entry.postalCode.trim(),
        country = entry.country.ifBlank { "TR" },
        phone = entry.tel.trim(),
        email = entry.email.trim(),
    )

    fun toEngine(card: SavedCard): Autocomplete.CreditCard = Autocomplete.CreditCard.Builder()
        .guid(card.guid)
        .name(card.holder)
        .number(card.number)
        .expirationMonth(card.month.toString().padStart(2, '0'))
        .expirationYear(card.year.toString())
        .build()

    fun toEngine(address: SavedAddress): Autocomplete.Address {
        val names = address.name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return Autocomplete.Address.Builder()
            .guid(address.guid)
            .name(address.name)
            .givenName(if (names.size > 1) names.dropLast(1).joinToString(" ") else address.name)
            .familyName(if (names.size > 1) names.last() else "")
            .additionalName("")
            .organization(address.organization)
            .streetAddress(address.street)
            .addressLevel1(address.region)
            .addressLevel2(address.city)
            .addressLevel3("")
            .postalCode(address.postalCode)
            .country(address.country)
            .tel(address.phone)
            .email(address.email)
            .build()
    }
}
