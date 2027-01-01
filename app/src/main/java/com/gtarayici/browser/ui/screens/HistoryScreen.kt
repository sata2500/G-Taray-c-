package com.gtarayici.browser.ui.screens

import com.gtarayici.browser.ui.feedback.UiText
import android.text.format.DateUtils
import com.gtarayici.browser.data.HistoryEntry
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.gtarayici.browser.ui.designsystem.ListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.components.ClosedTabsSheet
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.components.rememberClosedTabs
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    /** Son kapatılanlardan seçilen sayfayı yeni sekmede açar. */
    onReopen: (String) -> Unit = onOpen,
) {
    val context = LocalContext.current
    val dao = context.components.database.history()
    val profileId = context.components.profiles.active.collectAsState().value.id
    var filter by remember { mutableStateOf("") }
    // Liste kaydırdıkça uzar; arama ise bütün geçmişte yapılır (eskiden ikisi de son 500 kayıtla sınırlıydı).
    var limit by remember(profileId) { mutableIntStateOf(PAGE) }
    val reach = if (filter.isBlank()) limit else Int.MAX_VALUE
    val shown by remember(profileId, reach, filter) {
        dao.recent(profileId, reach).map { all ->
            val visible = if (filter.isBlank()) all else all.filter { TextMatch.matches(filter, it.title, it.url) }
            HistoryPage(historyGroups(visible), total = all.size)
        }.flowOn(Dispatchers.Default)
    }.collectAsState(initial = null)
    // Yeni sonuç gelene dek önceki liste kalır; her harfte boş ekran görünmez.
    var page by remember(profileId) { mutableStateOf(HistoryPage(emptyList(), 0)) }
    shown?.let { page = it }
    val list = rememberLazyListState()
    LaunchedEffect(list, profileId) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, count) -> if (last != null && count >= limit && last > count - 60) limit += PAGE }
    }
    // Ekran kapansa da iş yarıda kalmaz (silme, içe aktarma, "Geri al").
    val scope = context.components.applicationScope
    var confirmClear by remember { mutableStateOf(false) }
    val closed by rememberClosedTabs()
    var showClosed by remember { mutableStateOf(false) }

    OverlayScaffold(
        title = stringResource(R.string.menu_history),
        onBack = onBack,
        actions = {
            if (page.total > 0) {
                IconButton(onClick = { confirmClear = true }) {
                    Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.history_clear_all))
                }
            }
        },
    ) { modifier ->
        Column(modifier) {
            if (page.total > 0 || filter.isNotBlank()) FilterField(filter) { filter = it }
            val count = closed.orEmpty().size
            if (count > 0 && filter.isBlank()) {
                NavRow(stringResource(R.string.closed_tabs), pluralStringResource(R.plurals.closed_tabs_count, count, count), Icons.Rounded.Restore) { showClosed = true }
            }
            if (page.groups.isEmpty()) {
                EmptyState(
                    stringResource(if (filter.isBlank()) R.string.history_empty else R.string.search_no_results),
                    icon = if (filter.isBlank()) Icons.Rounded.History else Icons.Rounded.SearchOff,
                )
            } else {
                LazyColumn(state = list) {
                    page.groups.forEach { (label, group) ->
                        item(key = "day-$label") { DayHeader(stringResource(label)) }
                        items(group, key = { it.url }) { entry ->
                        ListRow(
                            leading = { Favicon(entry.url) },
                            headline = {
                                Text(entry.title.ifBlank { entry.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supporting = {
                                Text(
                                    "${UrlInput.host(entry.url)} · " +
                                        DateUtils.formatDateTime(context, entry.lastVisited, DateUtils.FORMAT_SHOW_TIME),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailing = {
                                IconButton(onClick = {
                                    val app = context.components
                                    app.applicationScope.launch(Dispatchers.IO) { dao.delete(profileId, entry.url) }
                                    app.closedTabs.forgetPage(profileId, entry.url)
                                    app.messenger.undoable(UiText.res(R.string.history_entry_deleted), UNDO_HISTORY_KEY) {
                                        app.applicationScope.launch(Dispatchers.IO) { dao.upsert(entry) }
                                    }
                                }) {
                                    Icon(Icons.Rounded.Close, stringResource(R.string.action_delete))
                                }
                            },
                            modifier = Modifier.clickable { onOpen(entry.url) },
                        )
                        }
                    }
                }
            }
        }
    }

    if (showClosed) ClosedTabsSheet(onOpen = onReopen, onDismiss = { showClosed = false })

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = { Text(stringResource(R.string.history_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch(Dispatchers.IO) { dao.clear(profileId) }
                    context.components.closedTabs.clear(profileId)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}


private const val PAGE = 500

/** Ekrandaki liste: günlere ayrılmış kayıtlar ve (süzmeden önceki) kayıt sayısı. */
private class HistoryPage(val groups: List<Pair<Int, List<HistoryEntry>>>, val total: Int)

/** Geçmişi "Bugün / Dün / Bu hafta / Bu ay / Daha eski" gruplarına ayırır (sıra korunur). */
internal fun historyGroups(entries: List<HistoryEntry>, now: Long = System.currentTimeMillis()): List<Pair<Int, List<HistoryEntry>>> {
    val calendar = java.util.Calendar.getInstance().apply {
        timeInMillis = now
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val today = calendar.timeInMillis
    val day = 24L * 60 * 60 * 1000
    fun bucket(time: Long) = when {
        time >= today -> R.string.history_today
        time >= today - day -> R.string.history_yesterday
        time >= today - 6 * day -> R.string.history_this_week
        time >= today - 29 * day -> R.string.history_this_month
        else -> R.string.history_older
    }
    return entries.groupBy { bucket(it.lastVisited) }.toList()
}

@Composable
private fun DayHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}


private const val UNDO_HISTORY_KEY = "geri-al-gecmis"
