package com.gtarayici.browser.network

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Akıllı önbelleğin sayaçları: yalnızca adet ve bayt; hangi sitede olduğu tutulmaz, gizli sekmeler sayılmaz. */
class CacheStats(context: Context) {
    /** [files]: istenen durağan dosyalar; [hits]: önbellekten gelenler; [bytes]: bu sayede indirilmeyen veri. */
    data class Totals(val files: Long = 0, val hits: Long = 0, val bytes: Long = 0) {
        val percent: Int get() = if (files <= 0) 0 else (hits * 100 / files).toInt().coerceIn(0, 100)

        operator fun plus(other: Totals) = Totals(files + other.files, hits + other.hits, bytes + other.bytes)
    }

    private val prefs = context.getSharedPreferences("gtarayici_cache", Context.MODE_PRIVATE)
    private val _totals = MutableStateFlow(Totals(prefs.getLong(FILES, 0), prefs.getLong(HITS, 0), prefs.getLong(BYTES, 0)))
    val totals: StateFlow<Totals> = _totals.asStateFlow()

    /** Eklenti sayıları zaten topluca gönderir (en sık 4 saniyede bir). */
    fun add(files: Int, hits: Int, bytes: Long) {
        if (files <= 0 || hits !in 0..files || bytes < 0) return
        _totals.update { it + Totals(files.toLong(), hits.toLong(), bytes) }
        save()
    }

    fun reset() {
        _totals.value = Totals()
        save()
    }

    private fun save() = _totals.value.let { now -> prefs.edit { putLong(FILES, now.files); putLong(HITS, now.hits); putLong(BYTES, now.bytes) } }

    private companion object {
        const val FILES = "files"
        const val HITS = "hits"
        const val BYTES = "bytes"
    }
}
