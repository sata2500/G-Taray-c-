package com.gtarayici.browser.reflex

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.TrackingProtectionAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.lib.state.Middleware

/** Reflex sayaçları: yalnızca sayılar tutulur, hangi sitede olduğu tutulmaz. */
class ReflexStats(context: Context, private val scope: CoroutineScope) {
    data class Totals(val trackers: Long, val warnings: Long)

    private val prefs = context.getSharedPreferences("gtarayici_reflex", Context.MODE_PRIVATE)
    private val _totals = MutableStateFlow(Totals(prefs.getLong(TRACKERS, 0), prefs.getLong(WARNINGS, 0)))
    val totals: StateFlow<Totals> = _totals.asStateFlow()
    private var saving: Job? = null

    val middleware: Middleware<BrowserState, BrowserAction> = { _, next, action ->
        next(action)
        if (action is TrackingProtectionAction.TrackerBlockedAction) {
            _totals.update { it.copy(trackers = it.trackers + 1) }
            save()
        }
    }

    /** Reklam engelleme motorunun topluca bildirdiği istekler. */
    fun blocked(count: Int) {
        if (count <= 0) return
        _totals.update { it.copy(trackers = it.trackers + count) }
        save()
    }

    fun warned() {
        _totals.update { it.copy(warnings = it.warnings + 1) }
        save()
    }

    /** Bir sayfada onlarca izleyici olabilir: sayılar topluca yazılır. */
    private fun save() {
        if (saving?.isActive == true) return
        saving = scope.launch {
            delay(SAVE_DELAY_MS)
            val now = _totals.value
            prefs.edit { putLong(TRACKERS, now.trackers); putLong(WARNINGS, now.warnings) }
        }
    }

    private companion object {
        const val TRACKERS = "trackers"
        const val WARNINGS = "warnings"
        const val SAVE_DELAY_MS = 3_000L
    }
}
