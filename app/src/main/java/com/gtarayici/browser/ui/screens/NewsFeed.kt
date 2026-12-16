package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.feed.FeedCatalog
import com.gtarayici.browser.feed.FeedItem
import com.gtarayici.browser.feed.FeedTopic
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/**
 * Ana sayfanın altındaki isteğe bağlı haber akışı (Google Discover benzeri). Kapalıyken bir kez "açılsın mı?"
 * kartı görünür; kart kapatılırsa akış yalnızca ayarlardan açılır. Gizli sekmede hiç çağrılmaz.
 */
@Composable
fun NewsFeedSection(onOpen: (String) -> Unit, onOpenInNewTab: (String) -> Unit) {
    val components = LocalContext.current.components
    val feed = components.feed
    val enabled by feed.prefs.enabled.collectAsState()
    val promptDismissed by feed.prefs.promptDismissed.collectAsState()
    var settings by remember { mutableStateOf(false) }

    if (!enabled) {
        if (!promptDismissed) FeedPrompt(onEnable = { feed.setEnabled(true) }, onLater = { feed.prefs.dismissPrompt() })
    } else {
        val state by feed.state.collectAsState()
        val dataSaver by components.dataSaver.active.collectAsState()
        LaunchedEffect(Unit) { feed.refresh() }

        Row(Modifier.fillMaxWidth().padding(start = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.feed_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { feed.refresh(force = true) }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.feed_refresh), modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = { settings = true }) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.feed_settings), modifier = Modifier.size(20.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FeedTopic.entries.forEach { topic ->
                FilterChip(
                    selected = state.topic == topic,
                    onClick = { feed.select(topic) },
                    label = { Text(topic.label()) },
                )
            }
        }

        when {
            state.items.isEmpty() && state.loading -> FeedMessage(stringResource(R.string.feed_loading))
            state.items.isEmpty() && state.failed -> FeedMessage(stringResource(R.string.feed_failed)) {
                TextButton(onClick = { feed.refresh(force = true) }) { Text(stringResource(R.string.feed_retry)) }
            }
            state.items.isEmpty() -> FeedMessage(stringResource(R.string.feed_empty))
            else -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.fillMaxWidth()) {
                state.items.forEachIndexed { index, item ->
                    FeedCard(
                        item = item,
                        large = index == 0,
                        images = !dataSaver,
                        onOpen = { feed.opened(item); onOpen(item.link) },
                        onOpenInNewTab = { feed.opened(item); onOpenInNewTab(item.link) },
                        onHideSource = { feed.hideSource(item.sourceId) },
                    )
                }
            }
        }
        Spacer(Modifier.height(Spacing.xl))
    }
    if (settings) FeedSettingsSheet(onDismiss = { settings = false })
}

@Composable
private fun FeedPrompt(onEnable: () -> Unit, onLater: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Newspaper, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(Spacing.md))
                Text(stringResource(R.string.feed_prompt_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(
                stringResource(R.string.feed_prompt_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.md))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onLater) { Text(stringResource(R.string.feed_prompt_later)) }
                Spacer(Modifier.width(Spacing.sm))
                FilledTonalButton(onClick = onEnable) { Text(stringResource(R.string.feed_prompt_on)) }
            }
        }
    }
    Spacer(Modifier.height(Spacing.xl))
}

@Composable
private fun FeedMessage(text: String, action: (@Composable () -> Unit)? = null) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            action?.invoke()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedCard(
    item: FeedItem,
    large: Boolean,
    images: Boolean,
    onOpen: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onHideSource: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val source = FeedCatalog.byId(item.sourceId)?.name.orEmpty()
    val image = if (images) item.image else null
    Box {
        GlassCard(Modifier.fillMaxWidth()) {
            Box(
                Modifier.clip(AppShape.lg).combinedClickable(
                    onClick = onOpen,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                ),
            ) {
                if (large && image != null) {
                    Column {
                        FeedImage(image, Modifier.fillMaxWidth().aspectRatio(16f / 9f), 720.dp)
                        Column(Modifier.padding(Spacing.md)) {
                            Meta(source, item.published)
                            Spacer(Modifier.height(Spacing.xs))
                            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (item.summary.isNotEmpty()) {
                                Spacer(Modifier.height(Spacing.xs))
                                Text(
                                    item.summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else {
                    Row(Modifier.padding(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Meta(source, item.published)
                            Spacer(Modifier.height(Spacing.xs))
                            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        if (image != null) {
                            Spacer(Modifier.width(Spacing.md))
                            FeedImage(image, Modifier.size(76.dp).clip(AppShape.sm), 76.dp)
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.feed_open_new_tab)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { menu = false; onOpenInNewTab() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.feed_hide_source, source)) },
                leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                onClick = { menu = false; onHideSource() },
            )
        }
    }
}

@Composable
private fun Meta(source: String, published: Long) {
    Text(
        "$source · ${relativeTime(published)}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FeedImage(url: String, modifier: Modifier, width: Dp) {
    val loader = LocalContext.current.components.feedImages
    val px = with(LocalDensity.current) { width.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(loader.cached(url), url) { if (value == null) value = loader.load(url, px) }
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant) {
        bitmap?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
private fun relativeTime(published: Long): String {
    val minutes = ((System.currentTimeMillis() - published) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 2 -> stringResource(R.string.feed_time_now)
        minutes < 60 -> stringResource(R.string.feed_time_min, minutes.toInt())
        minutes < 24 * 60 -> stringResource(R.string.feed_time_hour, (minutes / 60).toInt())
        else -> stringResource(R.string.feed_time_day, (minutes / (24 * 60)).toInt())
    }
}

@Composable
private fun FeedTopic.label(): String = stringResource(
    when (this) {
        FeedTopic.FOR_YOU -> R.string.feed_topic_for_you
        FeedTopic.GUNDEM -> R.string.feed_topic_gundem
        FeedTopic.DUNYA -> R.string.feed_topic_dunya
        FeedTopic.EKONOMI -> R.string.feed_topic_ekonomi
        FeedTopic.TEKNOLOJI -> R.string.feed_topic_teknoloji
        FeedTopic.BILIM -> R.string.feed_topic_bilim
        FeedTopic.SPOR -> R.string.feed_topic_spor
    },
)

/** Akış ayarları: aç/kapat, Google Haberler, kaynaklar ve okuma geçmişini sıfırlama. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedSettingsSheet(onDismiss: () -> Unit) {
    val feed = LocalContext.current.components.feed
    val enabled by feed.prefs.enabled.collectAsState()
    val google by feed.prefs.google.collectAsState()
    val hidden by feed.prefs.hidden.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.feed_settings_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(Spacing.md))
            SectionCard(
                listOf(
                    {
                        SwitchRow(stringResource(R.string.feed_enable), stringResource(R.string.feed_enable_summary), enabled, Icons.Rounded.Newspaper) {
                            feed.setEnabled(it)
                        }
                    },
                    {
                        SwitchRow(stringResource(R.string.feed_google), stringResource(R.string.feed_google_summary), google) {
                            feed.setGoogle(it)
                        }
                    },
                    {
                        Row(
                            Modifier.fillMaxWidth().clickable { feed.clearData() }
                                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(Spacing.lg))
                            Column {
                                Text(stringResource(R.string.feed_clear), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    stringResource(R.string.feed_clear_summary),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                ),
            )
            SectionHeader(stringResource(R.string.feed_sources))
            SectionCard(
                FeedCatalog.ALL.filter { !it.optIn }.map { source ->
                    {
                        SwitchRow(
                            source.name,
                            source.topics.map { it.label() }.joinToString(" · "),
                            source.id !in hidden,
                        ) { on -> feed.setHidden(source.id, !on) }
                    }
                },
            )
            Text(
                stringResource(R.string.feed_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = Spacing.lg),
            )
        }
    }
}
