package com.gtarayici.browser.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.VpnKey
import com.gtarayici.browser.data.Profile
import com.gtarayici.browser.ui.screens.ProfileAvatar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.graphics.Color
import com.gtarayici.browser.ui.designsystem.GlassColors
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.glass
import com.gtarayici.browser.ui.designsystem.glassColors
import com.gtarayici.browser.R

data class ToolbarState(
    val displayUrl: String,
    val loading: Boolean,
    val progress: Int,
    val secure: Boolean?,
    val tabCount: Int,
    val private: Boolean,
    val profile: Profile? = null,
    val vpn: VpnIndicator = VpnIndicator.OFF,
    val reader: ReaderIndicator = ReaderIndicator.NONE,
    /** Sayfada geri gidilebilir mi (soldaki geri düğmesi). */
    val canGoBack: Boolean = false,
    /** Sayfanın tam adresi: adres alanındaki site simgesi için. */
    val pageUrl: String = "",
    /** Adres alanının sonundaki, kullanıcının seçtiği düğme. */
    val button: com.gtarayici.browser.settings.ToolbarButton = com.gtarayici.browser.settings.ToolbarButton.NONE,
    val bookmarked: Boolean = false,
)

/** Okuma görünümü düğmesi: sayfa okunabilir değilse gizli, okuma görünümündeyken vurgulu. */
enum class ReaderIndicator { NONE, AVAILABLE, ACTIVE }

enum class VpnIndicator { OFF, ON, ERROR }

/**
 * Tek elle kullanım için ekranın altında yüzen cam adres çubuğu.
 * Solda geri (ana sayfada yeni sekme), ortada site simgesi ve alan adı (ana sayfada kısayollar), sağda sekmeler ve menü.
 */
@Composable
fun BottomToolbar(
    state: ToolbarState,
    onUrlClick: () -> Unit,
    onReloadOrStop: () -> Unit,
    onTabsClick: () -> Unit,
    onMenuClick: () -> Unit,
    onProfileClick: () -> Unit = {},
    onVpnClick: () -> Unit = {},
    onReaderClick: () -> Unit = {},
    actions: ToolbarActions = ToolbarActions(),
) {
    val haptics = LocalHapticFeedback.current
    val swipe = actions.tabSwipe
    val glass = glassColors(GlassLevel.OverPage)
    val shape = RoundedCornerShape(28.dp)
    val isHome = state.displayUrl.isEmpty()
    Box(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        // Yan çevrilmiş telefonda çubuk ortada toplanır, düğmeler uçlara dağılmaz.
        Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().glass(shape, glass, elevation = 8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    // Araç çubuğunu yana kaydırmak komşu sekmeye geçer.
                    .then(
                        if (swipe == null) Modifier else Modifier.pointerInput(swipe) {
                            val velocity = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    velocity.resetTracking()
                                    swipe.start()
                                },
                                onDragEnd = { swipe.end(velocity.calculateVelocity().x) },
                                onDragCancel = { swipe.cancel() },
                            ) { change, amount ->
                                change.consume()
                                velocity.addPosition(change.uptimeMillis, change.position)
                                if (swipe.drag(amount)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Sol düğme: sayfadayken geri, ana sayfada yeni sekme.
                if (isHome) {
                    IconButton(onClick = { actions.onNewTab(state.private) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = stringResource(
                                if (state.private) R.string.menu_new_private_tab else R.string.menu_new_tab,
                            ),
                        )
                    }
                } else {
                    IconButton(onClick = actions.onBack, enabled = state.canGoBack, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
                if (isHome) {
                    // Ana sayfada adres yoktur ve arama kutusu yukarıdadır: çubukta en sık gidilen yerler, ortada arama.
                    HomeKeys(state, onUrlClick, onVpnClick, actions, Modifier.weight(1f))
                } else {
                    UrlPill(
                        state,
                        onUrlClick,
                        onReloadOrStop,
                        onReaderClick,
                        onVpnClick,
                        actions,
                        glass,
                        Modifier.weight(1f).graphicsLayer {
                            // Adres alanı sayfayla birlikte kayar ve geçiş noktasına yaklaştıkça soluklaşır.
                            // Konum çizim aşamasında okunur; kaydırma sırasında araç çubuğu yeniden oluşturulmaz.
                            val shift = swipe?.shift ?: 0f
                            translationX = shift * 0.5f
                            alpha = 1f - (abs(shift) / size.width.coerceAtLeast(1f)).coerceAtMost(0.6f)
                        },
                    )
                }
                val tabsMotion = com.gtarayici.browser.ui.navigation.LocalTabsMotion.current
                val screen = LocalView.current
                Box(
                    Modifier.onGloballyPositioned {
                        val center = it.boundsInRoot().center
                        // Çubuk gizliyken konum ekranın dışındadır; son görünen yer kalır.
                        if (it.isAttached && center.y < screen.height) {
                            tabsMotion.counterAt(center, IntSize(screen.width, screen.height))
                        }
                    },
                ) {
                    TabCounter(state.tabCount, !isHome, onTabsClick, actions, state.profile, onProfileClick)
                }
                // Dalga efekti yok: menü ayrı bir pencerede açılır; efekt arkadaki pencereyi de her karede çizdirip menüyü bekletiyordu.
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalRippleConfiguration provides null) {
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.action_menu))
                    }
                }
            }
            // Yükleme çizgisi: camın alt kenarında ince bir şerit.
            if (state.loading) {
                LinearProgressIndicator(
                    progress = { (state.progress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp)
                        .height(2.dp)
                        .clip(CircleShape),
                    trackColor = Color.Transparent,
                    drawStopIndicator = {},
                )
            }
        }
    }
}

/**
 * Kısa video akışında gizlenen çubuğun yerinde kalan küçük tutamak: videonun başlığını kapatmaz, dokununca çubuk gelir.
 * [bottom]: sitenin altta sabit duran düğmelerinin yüksekliği; tutamak onların üstünde durur.
 */
@Composable
fun FeedHandle(onClick: () -> Unit, modifier: Modifier = Modifier, bottom: Dp = 0.dp) {
    val label = stringResource(R.string.toolbar_show)
    Box(
        modifier
            .padding(bottom = bottom)
            .size(width = 72.dp, height = 28.dp)
            .clickable(interactionSource = null, indication = null, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Icon(
            Icons.Rounded.KeyboardArrowUp,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier
                .padding(bottom = 3.dp)
                .size(width = 40.dp, height = 16.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape),
        )
    }
}

/** Ana sayfada adres alanının yerindeki düğmeler: yer imleri, arama (uzun basınca panodakini açar), indirilenler. */
@Composable
private fun HomeKeys(state: ToolbarState, onSearch: () -> Unit, onVpnClick: () -> Unit, actions: ToolbarActions, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val private = state.private
    val label = stringResource(if (private) R.string.private_search_hint else R.string.search_hint)
    Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.onBookmarks, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Bookmarks, stringResource(R.string.menu_bookmarks), modifier = Modifier.size(22.dp))
        }
        Box(
            Modifier
                .size(width = 64.dp, height = 44.dp)
                .clip(CircleShape)
                .background(if (private) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary)
                .combinedClickable(
                    onClickLabel = label,
                    onClick = onSearch,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (private) Icons.Rounded.VisibilityOff else Icons.Rounded.Search,
                label,
                tint = if (private) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary,
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.toolbar_paste_and_go)) },
                    leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) },
                    onClick = { menu = false; actions.onPasteAndGo() },
                )
            }
        }
        IconButton(onClick = actions.onDownloads, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Download, stringResource(R.string.menu_downloads), modifier = Modifier.size(22.dp))
        }
        if (state.vpn != VpnIndicator.OFF) VpnMark(state.vpn, onVpnClick)
    }
}

/** VPN: çubukta küçük bir işaret (bağlıyken sakin, hatada kırmızı). */
@Composable
private fun VpnMark(vpn: VpnIndicator, onClick: () -> Unit) {
    Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Rounded.VpnKey,
            contentDescription = stringResource(R.string.menu_vpn),
            tint = if (vpn == VpnIndicator.ON) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun UrlPill(
    state: ToolbarState,
    onClick: () -> Unit,
    onReloadOrStop: () -> Unit,
    onReaderClick: () -> Unit,
    onVpnClick: () -> Unit,
    actions: ToolbarActions,
    glass: GlassColors,
    modifier: Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(21.dp))
            .background(glass.tint)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = true
                },
            )
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Uzun basınca: bağlantıyı kopyala / panodakini yapıştırıp git
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_copy_link)) },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                onClick = { menu = false; actions.onCopyUrl() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.toolbar_paste_and_go)) },
                leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) },
                onClick = { menu = false; actions.onPasteAndGo() },
            )
        }
        // Reflex'in "bu sayfayı engelledim" sayfası motorun kendi adresindedir; adres yerine adı yazılır.
        val blocked = state.pageUrl.startsWith("moz-extension:") && "/document-blocked.html" in state.pageUrl
        val (icon, description, tint) = when {
            blocked -> Triple(Icons.Rounded.Shield, stringResource(R.string.reflex_blocked_page), MaterialTheme.colorScheme.primary)
            com.gtarayici.browser.reading.SavedPages.isSaved(state.pageUrl) ->
                Triple(Icons.Rounded.OfflinePin, stringResource(R.string.saved_page_mark), MaterialTheme.colorScheme.primary)
            state.secure == false -> Triple(
                Icons.Rounded.Warning,
                stringResource(R.string.insecure_connection),
                MaterialTheme.colorScheme.error,
            )
            // Güvenli bağlantı olağan durumdur: simge sakin; yalnızca güvensiz bağlantı renkle uyarır.
            else -> Triple(Icons.Rounded.Lock, stringResource(R.string.secure_connection), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Kilit simgesi: site bilgisi (bağlantı, izleyici koruması, izinler)
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable(onClick = actions.onSiteInfo),
            contentAlignment = Alignment.Center,
        ) {
            val siteInfoLabel = stringResource(R.string.site_info)
            if (state.secure != false && state.pageUrl.startsWith("http")) {
                // Güvenli bağlantıda kilit yerine sitenin kendi simgesi; dokununca yine site bilgisi açılır.
                Favicon(
                    state.pageUrl,
                    size = 18.dp,
                    private = state.private,
                    modifier = Modifier.semantics { contentDescription = siteInfoLabel },
                )
            } else {
                Icon(icon, contentDescription = "$siteInfoLabel, $description", tint = tint, modifier = Modifier.size(16.dp))
            }
        }
        Text(
            // Sade adres: yalnızca site adı (tam adres dokununca açılan arama alanında görünür).
            text = if (blocked) stringResource(R.string.reflex_blocked_page) else state.displayUrl.substringBefore('/').removePrefix("www.").ifBlank { state.displayUrl },
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        // Gizli sekme, renkler nasıl seçilmiş olursa olsun hep bu işaretle belli olur.
        if (state.private) {
            Icon(
                Icons.Rounded.VisibilityOff,
                contentDescription = stringResource(R.string.menu_tile_private_tab),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp).size(18.dp),
            )
        }
        if (state.vpn != VpnIndicator.OFF) VpnMark(state.vpn, onVpnClick)
        if (state.reader != ReaderIndicator.NONE) {
            IconButton(onClick = onReaderClick) {
                Icon(
                    Icons.AutoMirrored.Rounded.MenuBook,
                    contentDescription = stringResource(
                        if (state.reader == ReaderIndicator.ACTIVE) R.string.reader_close else R.string.reader_open,
                    ),
                    tint = if (state.reader == ReaderIndicator.ACTIVE) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // Yenileme: aşağı çekerek ya da menüden; yalnızca yüklenirken "durdur" düğmesi görünür.
        if (state.loading) {
            IconButton(onClick = onReloadOrStop) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_stop), modifier = Modifier.size(20.dp))
            }
        } else if (state.button != com.gtarayici.browser.settings.ToolbarButton.NONE) {
            val marked = state.bookmarked && state.button == com.gtarayici.browser.settings.ToolbarButton.BOOKMARK
            IconButton(onClick = { actions.onButton(state.button) }, modifier = Modifier.width(40.dp)) {
                Icon(
                    if (marked) Icons.Rounded.Star else state.button.icon,
                    contentDescription = stringResource(if (marked) R.string.toolbar_button_unbookmark else state.button.label),
                    tint = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(Modifier.width(14.dp))
        }
    }
}

@Composable
private fun TabCounter(
    count: Int,
    hasPage: Boolean,
    onClick: () -> Unit,
    actions: ToolbarActions,
    profile: Profile? = null,
    onProfileClick: () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val tabsLabel = stringResource(R.string.action_tabs) + ": " + count
    Box(
        Modifier
            .size(44.dp)
            .semantics(mergeDescendants = true) { contentDescription = tabsLabel }
            .clip(CircleShape)
            // Dalga efekti yok: sayfa zaten buradan büyür; efekt her karede fazladan bir çizim ekleyip hareketi takıyordu.
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = true
                },
                onClickLabel = stringResource(R.string.action_tabs),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Profil burada gösterilmez (üç nokta menüsünden ve uzun basınca seçilir); sayaç sade bir kutudur.
        Box(
            Modifier
                .size(23.dp)
                .border(1.6.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // Sayaç bir simgenin parçasıdır ve kutusu sabit boyutludur: rakam sistem yazı boyutuyla büyümez
            // (büyük yazıda iki basamak kutudan taşıyordu). Ekran okuyucu sayıyı yine okur.
            val digits = with(LocalDensity.current) { 11.dp.toSp() }
            // Sayı değişince yeni rakam yönüne göre kayarak gelir (artınca yukarıdan, azalınca aşağıdan).
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    val from = if (targetState > initialState) -1 else 1
                    ContentTransform(
                        slideInVertically(tween(220)) { it * from } + fadeIn(tween(160)),
                        slideOutVertically(tween(220)) { -it * from } + fadeOut(tween(120)),
                        sizeTransform = null,
                    )
                },
                contentAlignment = Alignment.Center,
                modifier = Modifier.clipToBounds(),
                label = "sekme sayısı",
            ) { shown ->
                Text(
                    text = if (shown > 99) ":D" else shown.toString(),
                    fontSize = digits,
                    lineHeight = digits,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        // Uzun basınca: yeni sekme, yeni gizli sekme, bu sekmeyi kapat, profil
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_new_tab)) },
                leadingIcon = { Icon(Icons.Rounded.Add, null) },
                onClick = { menu = false; actions.onNewTab(false) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_new_private_tab)) },
                leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                onClick = { menu = false; actions.onNewTab(true) },
            )
            if (hasPage) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.toolbar_close_tab)) },
                    leadingIcon = { Icon(Icons.Rounded.Close, null) },
                    onClick = { menu = false; actions.onCloseTab() },
                )
            }
            if (profile != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.toolbar_profile, profile.name)) },
                    leadingIcon = { com.gtarayici.browser.ui.screens.ProfileAvatar(profile, 24.dp) },
                    onClick = { menu = false; onProfileClick() },
                )
            }
        }
    }
}

/** Araç çubuğundaki hareket ve uzun basma işlemleri. */
data class ToolbarActions(
    /** Kaydırarak komşu sekmeye geçiş; null ise kaydırma kapalıdır. */
    val tabSwipe: TabSwipeState? = null,
    val onNewTab: (private: Boolean) -> Unit = {},
    val onCloseTab: () -> Unit = {},
    val onCopyUrl: () -> Unit = {},
    val onPasteAndGo: () -> Unit = {},
    val onSiteInfo: () -> Unit = {},
    /** Soldaki geri düğmesi. */
    val onBack: () -> Unit = {},
    /** Ana sayfadaki kısayollar. */
    val onBookmarks: () -> Unit = {},
    val onDownloads: () -> Unit = {},
    val onButton: (com.gtarayici.browser.settings.ToolbarButton) -> Unit = {},
)
