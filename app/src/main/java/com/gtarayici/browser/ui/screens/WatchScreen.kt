package com.gtarayici.browser.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.watch.WatchedPage
import kotlinx.coroutines.launch

/** İzlenen sayfalar: son değer, son değişiklik, elle denetleme ve bırakma. */
@Composable
fun WatchScreen(onOpen: (WatchedPage) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val components = context.components
    val watcher = components.pageWatcher
    val profile by components.profiles.active.collectAsState()
    val all by watcher.pages.collectAsState()
    val pages = all.filter { it.profileId == profile.id }.sortedWith(compareByDescending<WatchedPage> { it.unseen }.thenByDescending { maxOf(it.changedAt, it.createdAt) })
    val scope = components.applicationScope
    var busy by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    // Arka plan denetimi kaydı başka süreçte değiştirir; ekrana her dönüşte yeniden okunur.
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { watcher.reload() } }
    OverlayScaffold(
        title = stringResource(R.string.watch_title),
        onBack = onBack,
        badge = pages.size.takeIf { it > 0 }?.toString(),
        actions = {
            if (pages.isNotEmpty()) {
                IconButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val ids = pages.map { it.id }.toSet()
                        val before = pages.associate { it.id to it.changedAt }
                        try {
                            watcher.checkNow(ids)
                        } finally {
                            busy = false
                        }
                        if (watcher.pages.value.none { it.id in ids && it.changedAt != before[it.id] }) {
                            components.messenger.info(UiText.res(R.string.watch_checked_same))
                        }
                    }
                }) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, stringResource(R.string.watch_check_now))
                }
            }
        },
    ) { modifier ->
        if (pages.isEmpty()) {
            EmptyState(stringResource(R.string.watch_empty), modifier, Icons.Rounded.NotificationsActive)
            return@OverlayScaffold
        }
        LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 48.dp)) {
            items(pages, key = { it.id }) { page ->
                ListRow(
                    headline = {
                        Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (page.unseen) FontWeight.SemiBold else null)
                    },
                    supporting = { Status(page) },
                    leading = { Favicon(page.url) },
                    trailing = {
                        IconButton(onClick = {
                            scope.launch { watcher.remove(page.id) }
                            components.messenger.undoable(UiText.res(R.string.watch_removed), "izle-${page.id}") { scope.launch { watcher.put(page) } }
                        }) { Icon(Icons.Rounded.Delete, stringResource(R.string.watch_stop)) }
                    },
                    modifier = Modifier.clickable { onOpen(page) }.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun Status(page: WatchedPage) {
    val colors = MaterialTheme.colorScheme
    Column {
        val main = when {
            page.change.isNotEmpty() -> (if (page.unseen) stringResource(R.string.watch_new) + " · " else "") + page.change
            page.mode == com.gtarayici.browser.watch.WatchMode.PAGE -> stringResource(R.string.watch_mode_page)
            else -> page.text.replace('\n', ' ')
        }
        Text(
            main,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            color = if (page.unseen) colors.primary else colors.onSurface,
        )
        Text(
            if (page.fails > 0) stringResource(R.string.watch_last_failed)
            else stringResource(R.string.watch_checked_at, checkedAgo(page.checkedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = if (page.fails > 0) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** "az önce" / "5 dakika önce": Android'in metni ilk dakikada "0 dakika önce" der. */
@Composable
private fun checkedAgo(at: Long): String {
    val now = System.currentTimeMillis()
    return if (now - at < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.closed_tabs_now)
    else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
}
