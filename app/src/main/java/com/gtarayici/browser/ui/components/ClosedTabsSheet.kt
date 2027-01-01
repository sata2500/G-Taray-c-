package com.gtarayici.browser.ui.components

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.data.ClosedTab
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** Etkin profilin son kapatılan sekmeleri; okunana dek null. */
@Composable
fun rememberClosedTabs(): State<List<ClosedTab>?> {
    val components = LocalContext.current.components
    val profileId = components.profiles.active.collectAsState().value.id
    return remember(profileId) { components.closedTabs.recent(profileId) }.collectAsState(initial = null)
}

/** Son kapatılan sekmeler: dokununca sekme yeniden açılır. Gizli sekmeler burada hiç görünmez. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClosedTabsSheet(onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val closedTabs = LocalContext.current.components.closedTabs
    val profileId = LocalContext.current.components.profiles.active.collectAsState().value.id
    val tabs by rememberClosedTabs()
    // Liste boşalınca (son satır silindi, tümü temizlendi) boş sayfa durmaz.
    LaunchedEffect(tabs) { if (tabs?.isEmpty() == true) onDismiss() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.xl, end = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.closed_tabs),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = { closedTabs.clear(profileId) }) { Text(stringResource(R.string.closed_tabs_clear)) }
            }
            LazyColumn(Modifier.padding(bottom = Spacing.sm)) {
                items(tabs.orEmpty(), key = { it.tabId }) { tab ->
                    ListRow(
                        leading = { Favicon(tab.url) },
                        headline = { Text(tab.title.ifBlank { tab.url }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = {
                            val now = System.currentTimeMillis()
                            val ago = if (now - tab.closedAt < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.closed_tabs_now)
                            else DateUtils.getRelativeTimeSpanString(tab.closedAt, now, DateUtils.MINUTE_IN_MILLIS)
                            Text("${UrlInput.host(tab.url)} · $ago", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        trailing = {
                            IconButton(onClick = { closedTabs.remove(tab) }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_delete)) }
                        },
                        modifier = Modifier.clickable {
                            closedTabs.remove(tab)
                            onDismiss()
                            onOpen(tab.url)
                        }.animateItem(),
                    )
                }
            }
        }
    }
}
