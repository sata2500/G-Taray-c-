package com.gtarayici.browser.passwords

import java.security.SecureRandom

/** Güçlü parola üretir (saf; rastgelelik güvenli üreteçten). */
object PasswordMaker {
    // Karıştırılan karakterler yok (0/O, 1/l/I): parola başka cihazda elle de yazılabilsin.
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "-_!@#%*+=?."

    const val DEFAULT_LENGTH = 18
    val LENGTHS = 8..40

    fun create(length: Int = DEFAULT_LENGTH, symbols: Boolean = true, random: java.util.Random = SecureRandom()): String {
        val groups = listOfNotNull(LOWER, UPPER, DIGITS, SYMBOLS.takeIf { symbols })
        val all = groups.joinToString("")
        // Sitelerin "en az bir rakam, bir büyük harf" kuralları tutsun diye her türden en az bir tane bulunur.
        val chars = groups.map { it[random.nextInt(it.length)] }.toMutableList()
        while (chars.size < length.coerceIn(LENGTHS)) chars += all[random.nextInt(all.length)]
        chars.shuffle(random)
        return String(chars.toCharArray())
    }
}
