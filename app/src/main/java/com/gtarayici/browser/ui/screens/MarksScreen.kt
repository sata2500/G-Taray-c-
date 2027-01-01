package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.data.PageMark
import com.gtarayici.browser.marks.MarkColor
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.components.QuoteText
import com.gtarayici.browser.ui.components.shareMarks
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.designsystem.Spacing

/** Bütün vurgular ve notlar, sayfa sayfa. Dokununca sayfa açılır ve vurguya kaydırılır. */
@Composable
fun MarksScreen(onOpen: (PageMark) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val marks = context.components.pageMarks
    val profile by context.components.profiles.active.collectAsState()
    val all by remember(profile.id) { marks.all(profile.id) }.collectAsState(initial = null)
    var query by rememberSaveable { mutableStateOf("") }
    val shown = all.orEmpty().filter { query.isBlank() || TextMatch.containsAny(query, it.quote, it.note, it.title, it.page) }
    OverlayScaffold(
        title = stringResource(R.string.marks_title),
        onBack = onBack,
        badge = all?.size?.takeIf { it > 0 }?.toString(),
        actions = {
            if (shown.isNotEmpty()) {
                IconButton(onClick = { context.shareMarks(shown) }) { Icon(Icons.Rounded.Share, stringResource(R.string.marks_share_all)) }
            }
        },
    ) { modifier ->
        val list = all ?: return@OverlayScaffold
        if (list.isEmpty()) {
            EmptyState(stringResource(R.string.marks_empty), modifier, Icons.Rounded.BorderColor)
            return@OverlayScaffold
        }
        LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 48.dp)) {
            item { FilterField(query) { query = it } }
            shown.groupBy { it.page }.forEach { (page, group) ->
                item(key = "sayfa-$page") {
                    val count = pluralStringResource(R.plurals.marks_count, group.size, group.size)
                    Row(
                        Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.xl, bottom = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        Favicon(group.first().url)
                        Column(Modifier.weight(1f)) {
                            Text(group.first().title.ifBlank { page }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${page.substringBefore('/')} · $count",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                items(group.sortedBy { it.createdAt }, key = { it.id }) { mark ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(mark) }.padding(start = Spacing.lg, top = Spacing.sm, bottom = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            QuoteText(mark.quote, MarkColor.of(mark.color), maxLines = 3)
                            if (mark.note.isNotBlank()) {
                                Text(
                                    mark.note,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 16.dp, top = 2.dp),
                                )
                            }
                        }
                        IconButton(onClick = { marks.open(mark) }) { Icon(Icons.Rounded.Edit, stringResource(R.string.action_edit)) }
                    }
                }
            }
        }
    }
}
