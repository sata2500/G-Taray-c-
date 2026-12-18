package com.gtarayici.browser.ui.screens

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.feed.FeedCatalog
import com.gtarayici.browser.feed.FeedImageMode
import com.gtarayici.browser.feed.FeedItem
import com.gtarayici.browser.feed.FeedTopic
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/**
 * Ana sayfanın altındaki isteğe bağlı haber akışı (Google Discover benzeri). Kapalıyken bir kez "açılsın mı?"
 * kartı görünür; kart kapatılırsa akış yalnızca ayarlardan açılır. Gizli sekmede hiç çağrılmaz.
 *
 * Kart biçimi görsel kipine göre değişir ([FeedImageMode]): normalde her haber büyük görselli karttır; veri
 * tasarrufunda ilk haber büyük, diğerleri küçük resimli; görseller kapalıysa yalnızca metin. Görseller kart ekrana
 * yaklaşınca indirilir, akışın altındaki haberler için boşuna veri harcanmaz.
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
        val mode by feed.imageMode.collectAsState()
        LaunchedEffect(Unit) { feed.refresh() }

        Row(Modifier.fillMaxWidth().padding(start = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.feed_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = { feed.refresh(force = true) }) {
                        Icon(Icons.Rounded.Refresh, stringResource(R.string.feed_refresh), modifier = Modifier.size(20.dp))
                    }
                }
            }
            IconButton(onClick = { settings = true }) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.feed_settings), modifier = Modifier.size(20.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FeedTopic.entries.forEach { topic ->
                FilterChip(
                    selected = state.topic == topic,
                    onClick = { feed.select(topic) },
                    label = { Text(topic.label()) },
                    shape = AppShape.full,
                )
            }
        }

        when {
            state.items.isEmpty() && state.loading -> FeedSkeleton(mode)
            state.items.isEmpty() && state.failed -> FeedMessage(stringResource(R.string.feed_failed)) {
                TextButton(onClick = { feed.refresh(force = true) }) { Text(stringResource(R.string.feed_retry)) }
            }
            state.items.isEmpty() -> FeedMessage(stringResource(R.string.feed_empty))
            else -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.md), modifier = Modifier.fillMaxWidth()) {
                state.items.forEachIndexed { index, item ->
                    // Anahtar: konu değişince kartlar (ve görsel durumları) yeniden kurulur.
                    key(item.link) {
                        FeedCard(
                            item = item,
                            style = cardStyle(mode, index),
                            onOpen = { feed.opened(item); onOpen(item.link) },
                            onOpenInNewTab = { feed.opened(item); onOpenInNewTab(item.link) },
                            onHideSource = { feed.hideSource(item.sourceId) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Spacing.xl))
    }
    if (settings) FeedSettingsSheet(onDismiss = { settings = false })
}

/** Kart biçimleri: büyük görselli (ilki manşet), küçük resimli ve yalnızca metin. */
private enum class CardStyle { HERO, LARGE, COMPACT, TEXT }

private fun cardStyle(mode: FeedImageMode, index: Int): CardStyle = when (mode) {
    FeedImageMode.FULL -> if (index == 0) CardStyle.HERO else CardStyle.LARGE
    FeedImageMode.SAVER -> if (index == 0) CardStyle.HERO else CardStyle.COMPACT
    FeedImageMode.OFF -> CardStyle.TEXT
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
    style: CardStyle,
    onOpen: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onHideSource: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val loader = context.components.feedImages
    var menu by remember { mutableStateOf(false) }
    val image = item.image.takeIf { style != CardStyle.TEXT }
    // Görsel inmezse (bozuk adres, 404) kart boş bir kutuyla kalmaz, metin kartına döner.
    var imageFailed by remember(image) { mutableStateOf(image != null && loader.hasFailed(image)) }
    val shown = image?.takeIf { !imageFailed }
    val effective = when {
        shown == null -> CardStyle.TEXT
        else -> style
    }
    val onFailed = { imageFailed = true }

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
            when (effective) {
                CardStyle.HERO, CardStyle.LARGE -> Column {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        FeedImage(
                            url = shown!!,
                            width = maxWidth,
                            onFailed = onFailed,
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (effective == CardStyle.HERO) 16f / 10f else 16f / 9f),
                        )
                    }
                    Column(Modifier.padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.md)) {
                        Text(
                            item.title,
                            style = if (effective == CardStyle.HERO) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = Spacing.md),
                        )
                        if (effective == CardStyle.HERO && item.summary.isNotEmpty()) {
                            Spacer(Modifier.height(Spacing.xs))
                            Text(
                                item.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = Spacing.md),
                            )
                        }
                        SourceRow(item, menu, { menu = it }, onOpenInNewTab, onHideSource)
                    }
                }
                CardStyle.COMPACT -> Row(Modifier.padding(start = Spacing.lg, top = Spacing.md, end = Spacing.md, bottom = Spacing.xs)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        SourceRow(item, menu, { menu = it }, onOpenInNewTab, onHideSource)
                    }
                    Spacer(Modifier.width(Spacing.md))
                    FeedImage(
                        url = shown!!,
                        width = THUMB,
                        onFailed = onFailed,
                        modifier = Modifier.padding(bottom = Spacing.sm).size(THUMB).clip(AppShape.md),
                    )
                }
                CardStyle.TEXT -> Column(Modifier.padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.md)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = Spacing.md),
                    )
                    if (item.summary.isNotEmpty() && style != CardStyle.COMPACT) {
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            item.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = Spacing.md),
                        )
                    }
                    SourceRow(item, menu, { menu = it }, onOpenInNewTab, onHideSource)
                }
            }
        }
    }
}

private val THUMB = 92.dp

/** Kaynağın simgesi, adı ve zamanı; sağda haber menüsü (yeni sekmede aç, paylaş, kaynağı gizle). */
@Composable
private fun SourceRow(
    item: FeedItem,
    menu: Boolean,
    setMenu: (Boolean) -> Unit,
    onOpenInNewTab: () -> Unit,
    onHideSource: () -> Unit,
) {
    val context = LocalContext.current
    val source = FeedCatalog.byId(item.sourceId)
    val name = source?.name.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Favicon(siteOf(source?.url ?: item.link), size = 16.dp)
        Spacer(Modifier.width(Spacing.sm))
        Text(
            "$name · ${relativeTime(item.published)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(onClick = { setMenu(true) }) {
                Icon(
                    Icons.Rounded.MoreVert,
                    stringResource(R.string.feed_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { setMenu(false) }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.feed_open_new_tab)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                    onClick = { setMenu(false); onOpenInNewTab() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.feed_share)) },
                    leadingIcon = { Icon(Icons.Rounded.Share, null) },
                    onClick = {
                        setMenu(false)
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, item.title)
                            .putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.link}")
                        runCatching { context.startActivity(Intent.createChooser(send, null)) }
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.feed_hide_source, name)) },
                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                    onClick = { setMenu(false); onHideSource() },
                )
            }
        }
    }
}

/** Kaynağın ana sayfası (simgesi için): "https://www.ntv.com.tr/gundem.rss" → "https://www.ntv.com.tr/". */
private fun siteOf(url: String): String =
    runCatching { java.net.URI(url).let { "${it.scheme}://${it.host}/" } }.getOrDefault(url)

/**
 * Haber görseli. Kart ekrana yaklaşınca (bir ekran boyu önce) indirilir; gelince yumuşakça belirir.
 * İndirilene kadar sakin bir renk geçişi görünür.
 */
@Composable
private fun FeedImage(url: String, width: Dp, onFailed: () -> Unit, modifier: Modifier) {
    val loader = LocalContext.current.components.feedImages
    val px = with(LocalDensity.current) { width.roundToPx() }
    val view = LocalView.current
    var near by remember(url) { mutableStateOf(false) }
    var bitmap by remember(url, px) { mutableStateOf(loader.cached(url, px)) }
    LaunchedEffect(url, px, near) {
        if (bitmap != null || !near) return@LaunchedEffect
        val loaded = loader.load(url, px)
        if (loaded == null) onFailed() else bitmap = loaded
    }
    val alpha by animateFloatAsState(if (bitmap != null) 1f else 0f, animationSpec = tween(250), label = "feed-image")
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .background(Brush.linearGradient(listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)))
            .onGloballyPositioned { coordinates ->
                if (near) return@onGloballyPositioned
                val top = coordinates.positionInWindow().y
                val height = view.height.toFloat()
                if (top < height * 2 && top + coordinates.size.height > -height) near = true
            },
    ) {
        bitmap?.let {
            Image(
                it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
            )
        }
    }
}

/** İlk yüklemede boş alan yerine kartların iskeleti. */
@Composable
private fun FeedSkeleton(mode: FeedImageMode) {
    val transition = rememberInfiniteTransition(label = "feed-skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "feed-skeleton-pulse",
    )
    val block = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md), modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = pulse }) {
        repeat(3) { index ->
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    val style = cardStyle(mode, index)
                    if (style == CardStyle.HERO || style == CardStyle.LARGE) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(block))
                    }
                    Column(Modifier.padding(Spacing.lg)) {
                        Box(Modifier.fillMaxWidth(0.92f).height(16.dp).clip(AppShape.xs).background(block))
                        Spacer(Modifier.height(Spacing.sm))
                        Box(Modifier.fillMaxWidth(0.6f).height(16.dp).clip(AppShape.xs).background(block))
                        Spacer(Modifier.height(Spacing.md))
                        Box(Modifier.width(120.dp).height(10.dp).clip(AppShape.xs).background(block))
                    }
                }
            }
        }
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
    val images by feed.prefs.images.collectAsState()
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
                        SwitchRow(stringResource(R.string.feed_images), stringResource(R.string.feed_images_summary), images, Icons.Rounded.Image) {
                            feed.setImages(it)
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
                // Aynı sitenin konu beslemeleri tek satırda: site açılıp kapanınca tüm beslemeleri birlikte değişir.
                FeedCatalog.ALL.filter { !it.optIn }.groupBy { it.name }.map { (name, sources) ->
                    {
                        SwitchRow(
                            name,
                            sources.flatMap { it.topics }.distinct().map { it.label() }.joinToString(" · "),
                            sources.any { it.id !in hidden },
                        ) { on -> sources.forEach { feed.setHidden(it.id, !on) } }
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
