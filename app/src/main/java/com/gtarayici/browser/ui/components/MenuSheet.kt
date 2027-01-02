package com.gtarayici.browser.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocalLibrary
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.collectAsState
import com.gtarayici.browser.components
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.HighlightAlt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.BrowserController
import com.gtarayici.browser.ui.Overlay
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.glassColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.gtarayici.browser.ui.screens.ExtensionActionIcon
import mozilla.components.concept.engine.webextension.Action

data class MenuState(
    val hasPage: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val loading: Boolean,
    val bookmarked: Boolean,
    val desktopMode: Boolean,
    val isYouTubeVideo: Boolean,
    /** Sayfada oynatılan/oynatılabilir bir video var (YouTube dışındaki siteler). */
    val hasVideo: Boolean = false,
    /** Uygulamanın oynatıcısı ayarlardan açık. */
    val ownPlayer: Boolean = false,
    /** Sayfa bir oynatma listesiyse (ya da listedeki bir videoysa) listenin adresi. */
    val playlistUrl: String? = null,
    val installableWebApp: Boolean,
    val readerActive: Boolean = false,
    val canTranslate: Boolean = false,
    /** Sayfa yabancı dilde (ya da çevrilmiş): "Çevir" öne çıkar. */
    val offerTranslate: Boolean = false,
    val extensionActions: List<Pair<String, Action>>,
    val url: String = "",
    val title: String = "",
    val private: Boolean = false,
    /** Sayfanın türü: işe yarayan araçlar buna göre öne çıkar. */
    val kind: PageKind = PageKind.OTHER,
    /** Bu sayfayı açabilen bir uygulama yüklü. */
    val hasApp: Boolean = false,
    /** Saklanmış bir sayfanın kopyası açık. */
    val saved: Boolean = false,
)

/** Menü bölümleri: bu sayfa, hızlı erişim, sekmeler ve araçlar, daha fazla işlem. */
internal enum class MenuGroup(val title: Int) {
    PAGE(R.string.menu_group_page),
    QUICK(R.string.menu_group_quick),
    TOOLS(R.string.menu_group_tabs_tools),
    MORE(R.string.menu_group_more_actions),
}

/** Menüdeki bir kutucuk. [highlighted]: o an öne çıkan (ör. videoyu indir); [active]: açık bir anahtar (masaüstü). */
internal class MenuItem(
    val id: String,
    val icon: ImageVector,
    val label: Int,
    val page: Boolean,
    val highlighted: Boolean = false,
    val active: Boolean = false,
    val group: MenuGroup = if (page) MenuGroup.PAGE else MenuGroup.MORE,
    val onClick: () -> Unit,
)

/**
 * Tarayıcı menüsü. Üstte profil, güvenlik durumu ve ayarlar; sayfa açıksa site kartı ve gezinme düğmeleri.
 * Altında o an işe yarayanlar (videoyu indir, çevir) ve kullanıcının seçtikleri iki sade kartta durur; "Daha fazla" tüm
 * öğeleri bölüm bölüm gösterir. "Menüyü düzenle" ya da uzun basmak öğeyi ana görünüme ekler/çıkarır.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(state: MenuState, controller: BrowserController) {
    val components = androidx.compose.ui.platform.LocalContext.current.components
    val pinsText by components.settings.menuPins.collectAsState()
    val pins = remember(pinsText) { pinsText.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }

    val all = (if (state.hasPage) pageItems(state, controller) else emptyList()) + torItems(state, components, controller) + appItems(controller)
    val auto by components.settings.menuAuto.collectAsState()
    val usageText by components.settings.menuUsage.collectAsState()
    val kind = if (auto && state.hasPage && !state.readerActive) state.kind else PageKind.OTHER
    val pagePins = pins.filter { id -> all.any { it.id == id && it.page } }
    // Menü açıkken sıra değişmesin: kullanım, açıldığı andaki hâliyle okunur.
    val usage = remember { MenuUsage.parse(usageText) }
    val ordered = MenuUsage.order(kind, if (auto) usage else emptyMap(), pagePins, all.filter { it.page && !it.highlighted }.map { it.id }.toSet())
    // Videosu, listesi olan sayfada geniş düğmeler onlarındır; yer kalırsa türün en işe yarayan araçları gelir.
    val urgent = all.filter { it.highlighted }
    val lifted = ordered.take((kind.wide - urgent.size).coerceAtLeast(0))
    val contextual = urgent + lifted.mapNotNull { id -> all.firstOrNull { it.id == id } }

    fun togglePin(item: MenuItem) {
        val updated = if (item.id in pins) pins - item.id else pins + item.id
        components.settings.setMenuPins(updated)
        if (!editing) {
            components.messenger.info(
                com.gtarayici.browser.ui.feedback.UiText.res(if (item.id in pins) R.string.menu_unpinned else R.string.menu_pinned),
            )
        }
    }
    fun run(item: MenuItem) {
        // Hangi türde neyin kullanıldığı gizli sekmede yazılmaz.
        if (auto && item.page && !state.private && state.hasPage) components.settings.setMenuUsage(MenuUsage.add(usageText, kind, item.id))
        item.onClick()
    }
    val tap: (MenuItem) -> Unit = { item -> if (editing) togglePin(item) else run(item) }

    // Yüzen menü: kenarlardan içeride, yuvarlak köşeli. Zemin doludur; saydamken sayfanın yazıları arkadan okunuyordu.
    val glass = glassColors(GlassLevel.Dense)
    val sheetShape = RoundedCornerShape(30.dp)
    ModalBottomSheet(
        onDismissRequest = { controller.menuOpen = false },
        sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState(),
        containerColor = glass.fill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = sheetShape,
        modifier = Modifier.padding(horizontal = 8.dp),
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(width = 36.dp, height = 4.dp) },
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = Spacing.screen, end = Spacing.screen, bottom = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            TopBar(state, controller)
            if (state.hasPage) PageCard(state, controller)
            // O an işe yarayanlar (videoyu indir, çevir…) kutucuk değil geniş düğmedir: ilk bakışta görünür, adı kısalmaz.
            contextual.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    row.forEach { item -> ContextButton(item, Modifier.weight(1f).fillMaxHeight()) { run(item) } }
                }
            }

            if (expanded || editing) {
                // Tümü: bölüm bölüm, seçilenler önde.
                MenuGroup.entries.forEach { group ->
                    val shown = all.filter { it.group == group && !it.highlighted }
                        .sortedBy { item -> pins.indexOf(item.id).let { if (it < 0) Int.MAX_VALUE else it } }
                    if (shown.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            GroupLabel(group.title)
                            MenuGrid(shown, editing, pinnedIds = pins, onTap = tap, onLongPress = ::togglePin)
                        }
                    }
                }
            } else {
                // Sade görünüm: yalnızca seçilenler, iki kartta: bu sayfa ve tarayıcı.
                val chosen = pins.mapNotNull { id -> all.firstOrNull { it.id == id && !it.highlighted } }
                val forPage = (ordered - lifted.toSet()).take(maxOf(GRID_COLUMNS, pagePins.size)).mapNotNull { id -> all.firstOrNull { it.id == id } }
                listOf(kind.title to forPage, R.string.menu_group_browser to chosen.filter { !it.page }).filter { it.second.isNotEmpty() }.forEach { (title, items) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = Spacing.sm).semantics { heading() },
                    )
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)) {
                        MenuGrid(items, editing, pinnedIds = pins, onTap = tap, onLongPress = ::togglePin, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                    }
                    }
                }
            }
            if (editing) {
                com.gtarayici.browser.ui.components.MenuAutoRow(auto, components.settings::setMenuAuto)
                Text(
                    stringResource(R.string.menu_edit_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(top = Spacing.xs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (editing) {
                    Pill(R.string.menu_edit_reset, null) { components.settings.setMenuPins(com.gtarayici.browser.settings.DEFAULT_MENU_PINS.split(',')) }
                    Pill(R.string.menu_edit_done, null, primary = true) { editing = false }
                } else {
                    Pill(if (expanded) R.string.menu_less else R.string.menu_more, if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore) {
                        expanded = !expanded
                    }
                    Pill(R.string.menu_edit, Icons.Rounded.Edit) { editing = true }
                }
            }
        }
    }
}

/** Menünün üst satırı: profil seçici, gizli gezinme işareti ve ayarlar. */
@Composable
private fun TopBar(state: MenuState, controller: BrowserController) {
    val components = androidx.compose.ui.platform.LocalContext.current.components
    val profile by components.profiles.active.collectAsState()
    val colors = MaterialTheme.colorScheme
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > LARGE_FONT
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = {
                controller.menuOpen = false
                controller.profileSwitcherOpen = true
            },
            shape = RoundedCornerShape(50),
            color = colors.onSurface.copy(alpha = 0.06f),
        ) {
            Row(Modifier.padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                com.gtarayici.browser.ui.screens.ProfileAvatar(profile, 28.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    profile.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp),
                )
                Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.profile_switch), modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        if (state.private) {
            val status = stringResource(R.string.menu_private_browsing)
            Icon(Icons.Rounded.VisibilityOff, status, tint = colors.primary, modifier = Modifier.size(20.dp))
            // Büyük yazıda profil adına yer kalsın.
            if (!large) Text(status, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics {})
            Spacer(Modifier.width(Spacing.sm))
        }
        IconButton(onClick = { controller.open(Overlay.SETTINGS) }) {
            Icon(Icons.Rounded.Settings, stringResource(R.string.menu_settings))
        }
    }
}

/** Sitenin kartı: simge, başlık, adres, eklenti rozetleri ve gezinme düğmeleri. */
@Composable
private fun PageCard(state: MenuState, controller: BrowserController) {
    Column {
        Column(Modifier.padding(start = Spacing.xs, top = Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Favicon(state.url, size = 28.dp, private = state.private)
                Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                    Text(
                        state.title.ifBlank { UrlInput.host(state.url) },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        UrlInput.host(state.url) + if (state.url.startsWith("https://")) " · " + stringResource(R.string.menu_secure) else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.extensionActions.forEach { (_, action) -> ExtensionBadge(action, controller) }
                IconButton(onClick = { controller.menuOpen = false }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.action_close), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // Dört yuvarlak eylem: geri adres çubuğunda olduğu için burada ileri, yenile, kaydet, paylaş.
        Row(Modifier.fillMaxWidth().padding(top = Spacing.md), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundAction(Icons.AutoMirrored.Rounded.ArrowForward, R.string.action_forward, enabled = state.canGoForward) { controller.goForward() }
            if (state.loading) {
                RoundAction(Icons.Rounded.Close, R.string.action_stop) { controller.reloadOrStop() }
            } else {
                RoundAction(Icons.Rounded.Refresh, R.string.action_reload) { controller.reloadOrStop() }
            }
            RoundAction(
                if (state.bookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                if (state.bookmarked) R.string.menu_remove_bookmark else R.string.menu_add_bookmark,
                caption = R.string.menu_save_short,
                primary = true,
            ) { controller.toggleBookmark(state.bookmarked) }
            RoundAction(Icons.Rounded.Share, R.string.action_share) { controller.share() }
        }
    }
}

/** Menünün üstündeki yuvarlak eylem düğmesi: simge dairesi ve altında kısa ad. */
@Composable
internal fun RoundAction(
    icon: ImageVector,
    label: Int,
    enabled: Boolean = true,
    primary: Boolean = false,
    caption: Int = label,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val container = if (primary) colors.primary else colors.onSurface.copy(alpha = 0.07f)
    val content = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        primary -> colors.onPrimary
        else -> colors.onSurface
    }
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = null, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(container),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, stringResource(label), tint = content, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(caption),
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.38f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 72.dp).clearAndSetSemantics {},
        )
    }
}

/** Eklenti düğmesi (ör. uBlock Origin): yalnızca simge ve sayaç rozeti; dokununca eklentinin paneli açılır. */
@Composable
private fun ExtensionBadge(action: Action, controller: BrowserController) {
    IconButton(
        onClick = {
            controller.menuOpen = false
            action.onClick()
        },
        modifier = Modifier.semantics { action.title?.let { contentDescription = it } },
    ) {
        BadgedBox(badge = {
            action.badgeText?.takeIf { it.isNotBlank() }?.let { Badge { Text(it) } }
        }) { ExtensionActionIcon(action.loadIcon) }
    }
}

/** Bu sayfaya ait işlemler. Videoyu indir ve çevir yalnızca işe yaradığında vardır ve hep en öndedir. */
private fun pageItems(state: MenuState, controller: BrowserController): List<MenuItem> = buildList {
    // Listeyi indir: oynatma listesi sayfalarında ve listeden açılan videolarda.
    state.playlistUrl?.let { url ->
        add(MenuItem("playlist", Icons.Rounded.PlaylistPlay, R.string.menu_tile_playlist, page = true, highlighted = true) { controller.openPlaylistDownload(url) })
    }
    // Videoyu indir: yalnızca sayfada video varken ve en önde. YouTube'da kalite seçimi, diğer sitelerde sayfadaki dosyalar.
    if (state.isYouTubeVideo) {
        add(MenuItem("video", Icons.Rounded.OndemandVideo, R.string.menu_tile_download_video, page = true, highlighted = true) { controller.openYouTubeDownload() })
    } else if (state.hasVideo) {
        add(MenuItem("video", Icons.Rounded.OndemandVideo, R.string.menu_tile_download_video, page = true, highlighted = true) {
            controller.menuOpen = false
            controller.openPlayingVideoDownload()
        })
    }
    // G Oynatıcı açıksa video elle de açılabilir (kendiliğinden açılma kapalıysa ya da sitede kullanılmıyorsa).
    if (state.ownPlayer && (state.isYouTubeVideo || state.hasVideo)) {
        add(MenuItem("own_player", Icons.Rounded.SmartDisplay, R.string.own_player_open, page = true, highlighted = true) {
            controller.selectedTab?.id?.let(controller::openInOwnPlayer)
        })
    }
    // Firefox Eklentileri sitesinde bir eklentinin sayfası: masaüstü eklentisi olsa da kurulabilir.
    if (com.gtarayici.browser.extensions.AmoLink.addonPageSlug(state.url) != null) {
        add(MenuItem("amo_install", Icons.Rounded.Extension, R.string.menu_tile_install_addon, page = true, highlighted = true) {
            controller.installAddon(state.url)
        })
    }
    if (state.canTranslate) add(MenuItem("translate", Icons.Rounded.Translate, R.string.menu_tile_translate, page = true, highlighted = state.offerTranslate) { controller.openTranslate() })
    if (state.readerActive) add(MenuItem("reader", Icons.Rounded.TextFields, R.string.menu_tile_reader_settings, page = true, highlighted = true) { controller.openReaderSettings() })
    add(MenuItem("find", Icons.Rounded.FindInPage, R.string.menu_tile_find, page = true) { controller.openFindInPage() })
    add(MenuItem("desktop", Icons.Rounded.DesktopWindows, R.string.menu_tile_desktop, page = true, active = state.desktopMode) { controller.toggleDesktopMode() })
    add(MenuItem("page_files", Icons.Rounded.FileDownload, R.string.menu_tile_page_downloads, page = true) {
        controller.menuOpen = false
        controller.pageDownloadsOpen = true
    })
    add(MenuItem("hide_part", Icons.Rounded.HighlightAlt, R.string.menu_tile_hide_part, page = true) { controller.picker.start() })
    if (state.hasApp) add(MenuItem("open_app", Icons.AutoMirrored.Rounded.Launch, R.string.menu_tile_open_app, page = true) { controller.openInApp(state.url) })
    if (!state.readerActive) add(MenuItem("save_later", Icons.Rounded.BookmarkAdd, R.string.menu_tile_save_later, page = true) { controller.reading.saveForLater() })
    if (!state.readerActive && !state.saved) add(MenuItem("save_page", Icons.Rounded.OfflinePin, R.string.menu_tile_save_page, page = true) { controller.reading.savePage() })
    if (!state.private && !state.saved) add(MenuItem("watch", Icons.Rounded.NotificationsActive, R.string.watch_tile, page = true) { controller.watch.openSheet() })
    if (!state.readerActive) add(MenuItem("read_aloud", Icons.Rounded.RecordVoiceOver, R.string.menu_tile_read_aloud, page = true) { controller.reading.readAloud() })
    if (!state.readerActive) add(MenuItem("highlights", Icons.Rounded.AutoAwesome, R.string.menu_tile_highlights, page = true) { controller.reading.showHighlights() })
    add(MenuItem("copy_link", Icons.Rounded.ContentCopy, R.string.menu_tile_copy_link, page = true) { controller.copyLink() })
    add(MenuItem("screenshot", Icons.Rounded.Screenshot, R.string.menu_tile_screenshot, page = true) { controller.reading.captureFullPage() })
    add(MenuItem("print", Icons.Rounded.Print, R.string.menu_tile_print, page = true) { controller.reading.print() })
    add(MenuItem("pdf", Icons.Rounded.PictureAsPdf, R.string.menu_tile_pdf, page = true) { controller.reading.saveAsPdf() })
    add(MenuItem("install", Icons.Rounded.InstallMobile, R.string.menu_tile_install, page = true) { controller.openInstallDialog() })
}

/** Tor üzerinden açılmış gizli sekmede: bütün siteler için yeni çıkış adresi. */
private fun torItems(state: MenuState, components: com.gtarayici.browser.Components, controller: BrowserController): List<MenuItem> =
    if (!state.private || !components.tor.enabled) emptyList()
    else listOf(
        MenuItem("tor_circuit", Icons.Rounded.TravelExplore, R.string.menu_tile_new_circuit, page = true, highlighted = true) {
            controller.menuOpen = false
            components.tor.newCircuits()
            components.messenger.info(com.gtarayici.browser.ui.feedback.UiText.res(R.string.tor_new_circuit_done))
            if (state.hasPage) controller.reloadOrStop()
        },
    )

/** Uygulamanın bölümleri. */
private fun appItems(controller: BrowserController): List<MenuItem> = listOf(
    MenuItem("bookmarks", Icons.Rounded.Bookmarks, R.string.menu_bookmarks, page = false, group = MenuGroup.QUICK) { controller.open(Overlay.BOOKMARKS) },
    MenuItem("history", Icons.Rounded.History, R.string.menu_history, page = false, group = MenuGroup.QUICK) { controller.open(Overlay.HISTORY) },
    MenuItem("downloads", Icons.Rounded.Download, R.string.menu_downloads, page = false, group = MenuGroup.QUICK) { controller.open(Overlay.DOWNLOADS) },
    MenuItem("settings", Icons.Rounded.Settings, R.string.menu_settings, page = false, group = MenuGroup.TOOLS) { controller.open(Overlay.SETTINGS) },
    MenuItem("reflex", Icons.Rounded.Shield, R.string.reflex_title, page = false, group = MenuGroup.TOOLS) { controller.openReflex() },
    MenuItem("reading", Icons.Rounded.AutoStories, R.string.menu_tile_reading, page = false, group = MenuGroup.TOOLS) { controller.open(Overlay.READING) },
    MenuItem("vpn", Icons.Rounded.VpnKey, R.string.menu_vpn, page = false, group = MenuGroup.QUICK) { controller.open(Overlay.VPN) },
    MenuItem("new_tab", Icons.Rounded.Add, R.string.menu_tile_new_tab, page = false, group = MenuGroup.TOOLS) { controller.newTab(private = false) },
    MenuItem("private_tab", Icons.Rounded.VisibilityOff, R.string.menu_tile_private_tab, page = false, group = MenuGroup.TOOLS) { controller.newTab(private = true) },
    MenuItem("fire", Icons.Rounded.LocalFireDepartment, R.string.menu_tile_fire, page = false, group = MenuGroup.TOOLS) { controller.menuOpen = false; controller.fireOpen = true },
    MenuItem("extensions", Icons.Rounded.Extension, R.string.menu_extensions, page = false) { controller.open(Overlay.EXTENSIONS) },
    MenuItem("profiles", Icons.Rounded.ManageAccounts, R.string.menu_profiles, page = false) { controller.open(Overlay.PROFILES) },
    MenuItem("qr", Icons.Rounded.QrCodeScanner, R.string.menu_tile_qr, page = false) { controller.openQrScanner() },
    MenuItem("library", Icons.Rounded.LocalLibrary, R.string.menu_tile_library, page = false) { controller.open(Overlay.LIBRARY) },
    MenuItem("vault", Icons.Rounded.EnhancedEncryption, R.string.menu_tile_vault, page = false) { controller.openVault() },
    MenuItem("marks", Icons.Rounded.BorderColor, R.string.marks_tile, page = false) { controller.open(Overlay.MARKS) },
    MenuItem("watched", Icons.Rounded.NotificationsActive, R.string.watch_list_tile, page = false) { controller.open(Overlay.WATCH) },
    MenuItem("guide", Icons.Rounded.Lightbulb, R.string.menu_tile_guide, page = false) { controller.open(Overlay.GUIDE) },
    MenuItem("report", Icons.Rounded.BugReport, R.string.menu_tile_report, page = false) { controller.openReport() },
)

@Composable
internal fun MenuGrid(
    items: List<MenuItem>,
    editing: Boolean,
    pinnedIds: List<String>,
    onTap: (MenuItem) -> Unit,
    onLongPress: (MenuItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.chunked(GRID_COLUMNS).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { item ->
                    // Düzenlerken bağlama göre çıkan öğeler (videoyu indir, çevir) değiştirilemez.
                    val mark = when {
                        !editing || item.highlighted -> null
                        item.id in pinnedIds -> false
                        else -> true
                    }
                    MenuTile(item, Modifier.weight(1f), mark, onTap = { onTap(item) }, onLongPress = { if (!item.highlighted) onLongPress(item) })
                }
                repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ContextButton(item: MenuItem, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.heightIn(min = 52.dp),
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(item.icon, null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Spacing.sm))
            Text(stringResource(item.label), style = MaterialTheme.typography.labelLarge, maxLines = 2)
        }
    }
}

/** [addMark]: düzenlemede köşedeki işaret (true: ekle "+", false: çıkar "−", null: yok). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MenuTile(item: MenuItem, modifier: Modifier, addMark: Boolean?, onTap: () -> Unit, onLongPress: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = androidx.compose.foundation.isSystemInDarkTheme() || colors.surface.luminance() < 0.5f
    val hue = tileColor(item.id) ?: colors.primary
    val (container, content) = when {
        item.active -> colors.primary to colors.onPrimary
        item.highlighted -> colors.primaryContainer to colors.onPrimaryContainer
        else -> androidx.compose.ui.graphics.Color.Transparent to (if (dark) lerp(hue, androidx.compose.ui.graphics.Color.White, 0.25f) else hue)
    }
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .semantics {
                role = Role.Button
                if (item.active) selected = true
            }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            // Renk yalnızca simgededir; dolgu, açık ya da o an öne çıkan öğeyi gösterir.
            Surface(shape = RoundedCornerShape(16.dp), color = container, modifier = Modifier.size(width = 56.dp, height = 44.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(item.icon, null, tint = content, modifier = Modifier.size(24.dp)) }
            }
            if (addMark != null) {
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = if (addMark) colors.primary else colors.error,
                    modifier = Modifier.align(Alignment.TopEnd).size(20.dp),
                ) {
                    Icon(
                        if (addMark) Icons.Rounded.Add else Icons.Rounded.Remove,
                        contentDescription = stringResource(if (addMark) R.string.menu_pin else R.string.menu_unpin),
                        tint = if (addMark) colors.onPrimary else colors.onError,
                        modifier = Modifier.padding(2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        com.gtarayici.browser.ui.designsystem.TileLabel(stringResource(item.label), Modifier.heightIn(min = 20.dp))
    }
}

@Composable
private fun GroupLabel(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        modifier = Modifier.padding(start = Spacing.xs, top = Spacing.xs),
    )
}

/** Kutucukların renkleri: her öğe kendi tonunda (açık temada açık zemin, koyuda biraz daha parlak simge). */
private fun tileColor(id: String): androidx.compose.ui.graphics.Color? = when (id) {
    "bookmarks", "guide", "marks", "watch", "watched" -> 0xFFD8901C
    "history", "find", "copy_link" -> 0xFF3F72C9
    "downloads", "page_files" -> 0xFF23917F
    "vpn" -> 0xFF5562BE
    "new_tab", "save_later", "save_page", "install" -> 0xFF2F8A52
    "private_tab" -> 0xFF6B6894
    "reading", "read_aloud", "highlights" -> 0xFF4E8463
    "settings", "desktop", "print" -> 0xFF67707C
    "qr", "pdf", "report", "fire" -> 0xFFC9524B
    "extensions", "amo_install" -> 0xFF8E52BE
    "library", "screenshot", "translate" -> 0xFF2287AE
    "vault" -> 0xFF957148
    "profiles" -> 0xFFB84E8C
    else -> null
}?.let { androidx.compose.ui.graphics.Color(it) }

@Composable
private fun Pill(text: Int, icon: ImageVector?, primary: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(horizontal = Spacing.lg, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(text), style = MaterialTheme.typography.labelLarge)
            if (icon != null) {
                Spacer(Modifier.width(6.dp))
                Icon(icon, null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private const val GRID_COLUMNS = 4

/** Bu yazı ölçeğinden sonra yan yana duran metinler sıkışır. */
private const val LARGE_FONT = 1.3f

/** Menüyü düzenlerken: sayfanın türüne göre öneri açık mı. */
@Composable
internal fun MenuAutoRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(onClick = { onChange(!checked) }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md).semantics(mergeDescendants = true) { role = Role.Switch },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Spacing.md)) {
                Text(stringResource(R.string.menu_auto), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.menu_auto_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.Switch(checked = checked, onCheckedChange = null)
        }
    }
}
