package com.gtarayici.browser.ui.screens

import com.gtarayici.browser.ui.designsystem.NavRow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.ui.platform.LocalWindowInfo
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
import com.gtarayici.browser.ui.designsystem.AppChip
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.feed.FeedCatalog
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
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
/** Akışın ekranda gösterilmesi için toplanan durum ([rememberFeedUi]). */
class FeedUi(
    val enabled: Boolean,
    val promptDismissed: Boolean,
    val state: com.gtarayici.browser.feed.FeedState,
    val mode: FeedImageMode,
    val visible: Int,
    /** Konu çipleri ekranın üstüne yapıştı mı (başlık kaydırılıp çıktı)? */
    val pinned: State<Boolean>,
)

/**
 * Akışın durumunu toplar ve sonsuz kaydırmayı yönetir: liste sonuna yaklaşıldıkça bir sonraki parça gösterilir,
 * gösterilecek haber kalmadıysa akış diğer kaynaklarla genişletilir.
 */
@Composable
fun rememberFeedUi(list: LazyListState): FeedUi {
    val feed = LocalContext.current.components.feed
    val enabled by feed.prefs.enabled.collectAsState()
    val promptDismissed by feed.prefs.promptDismissed.collectAsState()
    val state by feed.state.collectAsState()
    val mode by feed.imageMode.collectAsState()
    val pinned = remember(list) {
        derivedStateOf { list.layoutInfo.visibleItemsInfo.let { items -> items.none { it.key == FEED_TITLE } && items.any { it.key == FEED_TOPICS } } }
    }
    var visible by rememberSaveable(state.topic) { mutableIntStateOf(PAGE) }
    LaunchedEffect(enabled) { if (enabled) feed.refresh() }
    val latestItems by rememberUpdatedState(state.items.size)
    val latestExpand by rememberUpdatedState(state.canExpand)
    val latestLoading by rememberUpdatedState(state.loading)
    LaunchedEffect(list, enabled, state.topic) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - PREFETCH_ROWS
        }.collect { nearEnd ->
            if (!nearEnd || latestItems == 0) return@collect
            if (visible < latestItems) {
                visible = (visible + PAGE).coerceAtMost(latestItems)
                feed.lookupImages(visible + PAGE / 2)
            } else if (latestExpand && !latestLoading) {
                feed.loadMore()
            }
        }
    }
    // Genişletme yeni haber getirdiyse kullanıcı zaten sondaysa bir parça daha gösterilir.
    LaunchedEffect(state.items.size) {
        if (visible >= state.items.size) return@LaunchedEffect
        val info = list.layoutInfo
        if ((info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - PREFETCH_ROWS) {
            visible = (visible + PAGE).coerceAtMost(state.items.size)
        }
    }
    return FeedUi(enabled, promptDismissed, state, mode, visible.coerceAtMost(maxOf(state.items.size, PAGE)), pinned)
}

private const val FEED_TITLE = "feed-title"
private const val FEED_TOPICS = "feed-topics"

private const val PAGE = 18
private const val PREFETCH_ROWS = 4

/** İçeriği, kapsayıcının yan boşluğu kadar iki yana genişletir. */
private fun Modifier.bleed(side: Dp) = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val wide = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/**
 * Ana sayfanın altındaki isteğe bağlı haber akışı (Google Discover benzeri), tembel listenin parçası olarak.
 * Kapalıyken bir kez "açılsın mı?" kartı görünür. Konu çipleri kaydırırken üstte kalır. İlk haber görselin
 * üstünde başlıklı manşettir; sonra iki sütunlu kartlar, büyük kartlar ve küçük resimli kartlar sırayla gelir.
 */
@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.newsFeed(
    ui: FeedUi,
    onOpen: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onSettings: () -> Unit,
    onEnable: () -> Unit,
    onDismissPrompt: () -> Unit,
    onRefresh: () -> Unit,
    onTopic: (FeedTopic) -> Unit,
    onOpened: (FeedItem) -> Unit,
    onHideSource: (String) -> Unit,
) {
    if (!ui.enabled) {
        if (!ui.promptDismissed) item(key = "feed-prompt") { FeedPrompt(onEnable = onEnable, onLater = onDismissPrompt) }
        return
    }
    val state = ui.state
    item(key = FEED_TITLE) {
        Row(Modifier.fillMaxWidth().padding(start = Spacing.xs, top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.feed_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (state.loading && state.items.isNotEmpty()) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, stringResource(R.string.feed_refresh), modifier = Modifier.size(20.dp))
                    }
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.feed_settings), modifier = Modifier.size(20.dp))
            }
        }
    }
    stickyHeader(key = FEED_TOPICS) {
        // Zemin yalnızca çipler üste yapışınca belirir; yoksa sayfanın renkli zemininde köşeli bir kutu görünür.
        val backing by animateFloatAsState(if (ui.pinned.value) 1f else 0f, label = "feed-topics")
        val scheme = MaterialTheme.colorScheme
        Row(
            Modifier
                // Listenin yan boşluğuna da taşar: hem zemin köşeli bir kutu olmaz hem çipler ekranın kenarına dek kayar.
                .bleed(Spacing.screen)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to scheme.surface.copy(alpha = backing),
                        0.8f to scheme.surface.copy(alpha = 0.97f * backing),
                        1f to scheme.surface.copy(alpha = 0f),
                    ),
                )
                .horizontalScroll(rememberScrollState())
                .padding(start = Spacing.screen, end = Spacing.screen, top = Spacing.xs, bottom = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FeedTopic.entries.forEach { topic ->
                AppChip(
                    selected = state.topic == topic,
                    onClick = { onTopic(topic) },
                    label = { Text(topic.label()) },
                    shape = AppShape.full,
                )
            }
        }
    }
    when {
        state.items.isEmpty() && state.loading -> item(key = "feed-skeleton") { FeedSkeleton(ui.mode) }
        state.items.isEmpty() && state.failed -> item(key = "feed-failed") {
            FeedMessage(stringResource(R.string.feed_failed)) {
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.feed_retry)) }
            }
        }
        state.items.isEmpty() -> item(key = "feed-empty") { FeedMessage(stringResource(R.string.feed_empty)) }
        else -> {
            val blocks = feedBlocks(state.items.take(ui.visible), ui.mode)
            items(blocks, key = { "feed:" + it.items.first().link }, contentType = { it.kind }) { block ->
                val card = @Composable { item: FeedItem, style: CardStyle, modifier: Modifier ->
                    FeedCard(
                        item = item,
                        style = style,
                        onOpen = { onOpened(item); onOpen(item.link) },
                        onOpenInNewTab = { onOpened(item); onOpenInNewTab(item.link) },
                        onHideSource = { onHideSource(item.sourceId) },
                        modifier = modifier,
                    )
                }
                Box(Modifier.padding(bottom = Spacing.md)) {
                    if (block.kind == CardStyle.GRID) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                            block.items.forEach { card(it, CardStyle.GRID, Modifier.weight(1f).fillMaxHeight()) }
                            if (block.items.size == 1) Spacer(Modifier.weight(1f))
                        }
                    } else {
                        card(block.items.first(), block.kind, Modifier.fillMaxWidth())
                    }
                }
            }
            item(key = "feed-footer") {
                Box(Modifier.fillMaxWidth().padding(vertical = Spacing.lg), contentAlignment = Alignment.Center) {
                    if (ui.visible < state.items.size || state.canExpand || state.loading) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    } else {
                        TextButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Spacing.sm))
                            Text(stringResource(R.string.feed_end))
                        }
                    }
                }
            }
        }
    }
}

/** Akışta bir satır: tek kart ya da iki sütunlu kart çifti. */
private class FeedBlock(val kind: CardStyle, val items: List<FeedItem>)

/**
 * Haberleri satırlara böler. Tam görsel kipinde ilk haber manşettir; ardından iki sütunlu çift, büyük kart, iki
 * sütunlu çift ve iki küçük resimli kart sırayla tekrar eder (Discover'daki gibi tekdüze olmayan bir akış).
 */
private fun feedBlocks(items: List<FeedItem>, mode: FeedImageMode): List<FeedBlock> {
    if (items.isEmpty()) return emptyList()
    return when (mode) {
        FeedImageMode.OFF -> items.map { FeedBlock(CardStyle.TEXT, listOf(it)) }
        FeedImageMode.SAVER -> items.mapIndexed { index, item -> FeedBlock(if (index == 0) CardStyle.HERO else CardStyle.COMPACT, listOf(item)) }
        FeedImageMode.FULL -> {
            val result = mutableListOf(FeedBlock(CardStyle.HERO, listOf(items.first())))
            val pattern = listOf(CardStyle.GRID, CardStyle.LARGE, CardStyle.GRID, CardStyle.COMPACT, CardStyle.COMPACT)
            var index = 1
            var step = 0
            while (index < items.size) {
                val kind = pattern[step % pattern.size]
                step++
                // Görseli olmayan haber iki sütunlu karta konmaz: o satır küçük kartla doldurulur.
                if (kind == CardStyle.GRID && index + 1 < items.size && items[index].image != null && items[index + 1].image != null) {
                    result += FeedBlock(CardStyle.GRID, items.subList(index, index + 2).toList())
                    index += 2
                } else {
                    val single = if (kind == CardStyle.GRID) CardStyle.COMPACT else kind
                    result += FeedBlock(single, listOf(items[index]))
                    index++
                }
            }
            result
        }
    }
}

/** Kart biçimleri: görselin üstünde başlıklı manşet, büyük görselli, iki sütunlu, küçük resimli ve yalnızca metin. */
private enum class CardStyle { HERO, LARGE, GRID, COMPACT, TEXT }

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

/** Uygulama penceresinin genişliği (bölünmüş ekranda telefonunkinden küçüktür). */
@Composable
private fun windowWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedCard(
    item: FeedItem,
    style: CardStyle,
    onOpen: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onHideSource: () -> Unit,
    modifier: Modifier = Modifier,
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

    GlassCard(modifier) {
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
                CardStyle.HERO -> Box(Modifier.fillMaxWidth().aspectRatio(4f / 3.4f)) {
                    // Manşet: görsel kartı doldurur, başlık alttaki koyu geçişin üstünde beyaz yazılır.
                    val width = windowWidth()
                    FeedImage(url = shown!!, width = width, onFailed = onFailed, modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                // Görselin kendi yazısı (ör. "Son dakika" kartları) başlığa karışmasın diye geçiş erken koyulaşır.
                                0.25f to androidx.compose.ui.graphics.Color.Transparent,
                                0.55f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f),
                                1f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.92f),
                            ),
                        ),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(start = Spacing.lg, end = Spacing.xs, bottom = Spacing.xs)) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color.White,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = Spacing.md),
                        )
                        SourceRow(item, menu, { menu = it }, onOpenInNewTab, onHideSource, onImage = true)
                    }
                }
                CardStyle.GRID -> Column(Modifier.fillMaxHeight()) {
                    val width = windowWidth() / 2
                    FeedImage(url = shown!!, width = width, onFailed = onFailed, modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = Spacing.md, end = Spacing.md, top = Spacing.sm).weight(1f, fill = true),
                    )
                    Box(Modifier.padding(start = Spacing.md)) {
                        SourceRow(item, menu, { menu = it }, onOpenInNewTab, onHideSource, compact = true)
                    }
                }
                CardStyle.LARGE -> Column {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        FeedImage(
                            url = shown!!,
                            width = maxWidth,
                            onFailed = onFailed,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        )
                    }
                    Column(Modifier.padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.md)) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = Spacing.md),
                        )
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
    /** Manşetteki gibi görselin üstünde: yazılar beyaz. */
    onImage: Boolean = false,
    /** İki sütunlu kartta: kaynak adı kısaltılmış, zaman kısa. */
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val source = FeedCatalog.byId(item.sourceId)
    val secondary = if (onImage) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
    val name = source?.name.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Favicon(siteOf(source?.url ?: item.link), size = 16.dp)
        Spacer(Modifier.width(Spacing.sm))
        Text(
            if (compact) relativeTime(item.published) else "$name · ${relativeTime(item.published)}",
            style = MaterialTheme.typography.labelMedium,
            color = secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(onClick = { setMenu(true) }) {
                Icon(
                    Icons.Rounded.MoreVert,
                    stringResource(R.string.feed_more),
                    tint = secondary,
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
    val weather = LocalContext.current.components.weather
    val weatherOn by weather.enabled.collectAsState()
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
                        SwitchRow(stringResource(R.string.feed_google), stringResource(R.string.feed_google_summary), google, Icons.Rounded.Public) {
                            feed.setGoogle(it)
                        }
                    },
                    {
                        SwitchRow(stringResource(R.string.weather_setting), stringResource(R.string.weather_setting_summary), weatherOn, Icons.Rounded.WbSunny) {
                            weather.setEnabled(it)
                        }
                    },
                    {
                        NavRow(
                            stringResource(R.string.feed_clear),
                            stringResource(R.string.feed_clear_summary),
                            Icons.Rounded.DeleteSweep,
                            showChevron = false,
                        ) { feed.clearData() }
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
