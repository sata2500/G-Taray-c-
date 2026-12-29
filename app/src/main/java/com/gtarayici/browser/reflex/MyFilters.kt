package com.gtarayici.browser.reflex

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.privateTabs
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.lib.state.ext.flow
import org.json.JSONArray
import org.json.JSONObject

/** Listedeki bir filtre. */
data class MyFilter(val text: String, val on: Boolean = true)

/** Eklenen satırların sonucu: [bad] kullanılamayan ilk satır ve nedeni. */
data class AddedFilters(val added: List<String>, val duplicates: Int, val bad: List<Pair<String, FilterProblem>>)

/**
 * Kullanıcının kendi filtreleri (Reflex → Filtrelerim).
 *
 * Gizli sekmede gizlenen bölümler hangi siteye girildiğini ele vereceği için diske yazılmaz: [session] içinde durur,
 * son gizli sekme kapanınca silinir. Kullanıcı isterse kalıcı yapabilir.
 */
class MyFilters(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_filters", Context.MODE_PRIVATE)

    private val _saved = MutableStateFlow(load())
    val saved: StateFlow<List<MyFilter>> = _saved.asStateFlow()

    private val _session = MutableStateFlow<List<String>>(emptyList())
    val session: StateFlow<List<String>> = _session.asStateFlow()

    fun start(store: BrowserStore, scope: CoroutineScope) {
        scope.launch {
            store.flow().map { it.privateTabs.isEmpty() }.distinctUntilChanged().collect { none -> if (none) _session.value = emptyList() }
        }
    }

    /** Satırları ekler; kullanılamayanlar eklenmez, nedenleriyle döner. */
    fun add(lines: List<String>): AddedFilters {
        val known = _saved.value.mapTo(HashSet()) { it.text }
        val added = mutableListOf<String>()
        val bad = mutableListOf<Pair<String, FilterProblem>>()
        var duplicates = 0
        lines.forEach { line ->
            when (val parsed = FilterRules.parse(line)) {
                ParsedFilter.Nothing -> Unit
                is ParsedFilter.Invalid -> bad += line.trim() to parsed.problem
                is ParsedFilter.Valid -> if (known.add(line.trim())) added += line.trim() else duplicates++
            }
        }
        if (added.isNotEmpty()) change { list -> list + added.map { MyFilter(it) } }
        return AddedFilters(added, duplicates, bad)
    }

    fun addToSession(lines: List<String>) = _session.update { (it + lines).distinct() }

    /** Gizli oturumdaki filtreleri kalıcı listeye taşır. */
    fun keep(lines: List<String>) {
        add(lines)
        removeFromSession(lines)
    }

    fun removeFromSession(lines: List<String>) = _session.update { it - lines.toSet() }

    fun setOn(text: String, on: Boolean) = change { list -> list.map { if (it.text == text) it.copy(on = on) else it } }

    /** Siler ve geri almak için önceki listeyi döner. */
    fun remove(lines: Collection<String>): List<MyFilter> {
        val before = _saved.value
        val gone = lines.toSet()
        change { list -> list.filterNot { it.text in gone } }
        return before
    }

    fun restore(list: List<MyFilter>) = change { list }

    /** Yedekten gelenler: var olanlara dokunulmaz, yalnız yenileri eklenir. */
    fun import(json: JSONArray?): Int {
        val known = _saved.value.mapTo(HashSet()) { it.text }
        val fresh = parse(json).filter { FilterRules.parse(it.text) is ParsedFilter.Valid && known.add(it.text) }
        if (fresh.isNotEmpty()) change { it + fresh }
        return fresh.size
    }

    fun export(): JSONArray = toJson(_saved.value)

    private fun change(edit: (List<MyFilter>) -> List<MyFilter>) {
        _saved.update { edit(it).take(MAX) }
        prefs.edit { putString(KEY, toJson(_saved.value).toString()) }
    }

    private fun load(): List<MyFilter> = parse(runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrNull())

    private fun toJson(list: List<MyFilter>) = JSONArray(list.map { JSONObject().put("text", it.text).put("on", it.on) })

    private fun parse(json: JSONArray?): List<MyFilter> =
        (0 until (json?.length() ?: 0)).mapNotNull { json?.optJSONObject(it) }
            .map { MyFilter(it.optString("text"), it.optBoolean("on", true)) }
            .filter { it.text.isNotEmpty() }

    private companion object {
        const val KEY = "filters"
        const val MAX = 3_000
    }
}
