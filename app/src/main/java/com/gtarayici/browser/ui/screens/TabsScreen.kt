package com.gtarayici.browser.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.glass
import com.gtarayici.browser.ui.designsystem.glassColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.ui.graphics.Color
import com.gtarayici.browser.tabs.TabGroup
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.gtarayici.browser.components
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.ui.designsystem.AddFab
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import mozilla.components.browser.state.state.TabSessionState

@Composable
fun TabsScreen(
    tabs: List<TabSessionState>,
    selectedTabId: String?,
    initialPrivate: Boolean,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onCloseAll: (private: Boolean) -> Unit,
    /** Birden çok sekmeyi tek seferde kapatır (tek "Geri al" ile geri gelir). */
    onCloseMany: (List<String>) -> Unit = { ids -> ids.forEach(onClose) },
    onNewTab: (private: Boolean) -> Unit,
    onNewTabInGroup: (groupId: String) -> Unit,
    onBack: () -> Unit,
    /** Son kapatılanlardan seçilen sayfayı yeni sekmede açar. */
    onReopen: (String) -> Unit = {},
    /** Gizli sekmeler kilitliyse bölümün içeriği (sayı, önizleme, adlar) gösterilmez. */
    privateLocked: Boolean = false,
    onUnlockPrivate: () -> Unit = {},
    /** Gizli bölüm görünür ya da görünmez oldu. */
    onPrivateSection: (Boolean) -> Unit = {},
) {
    val tabGroups = LocalContext.current.components.tabGroups
    val allGroups by tabGroups.groups.collectAsState()
    var showPrivate by remember { mutableStateOf(initialPrivate) }
    val locked = showPrivate && privateLocked
    androidx.compose.runtime.DisposableEffect(showPrivate) {
        onPrivateSection(showPrivate)
        onDispose { onPrivateSection(false) }
    }
    // Gizli bölüme geçince kilit kendiliğinden sorulur.
    LaunchedEffect(locked) { if (locked) onUnlockPrivate() }
    val visible = if (locked) emptyList() else tabs.filter { it.content.private == showPrivate }
    val visibleIds = visible.map { it.id }.toSet()
    // Bu profilde ve bu sekmede (normal/gizli) görünen sekmeleri olan gruplar
    val groups = allGroups.filter { group -> group.tabIds.any { it in visibleIds } }
    val grouped = groups.flatMap { it.tabIds }.toSet()
    // Uzun süredir açılmayanlar listenin sonunda, kapalı bir bölümde durur.
    val (inactive, ungrouped) = visible.filter { it.id !in grouped }.partition { !showPrivate && it.id != selectedTabId && isInactive(it) }
    var showInactive by remember { mutableStateOf(false) }
    var groupTarget by remember { mutableStateOf<TabSessionState?>(null) }
    var editGroup by remember { mutableStateOf<TabGroup?>(null) }
    // Arama ve seçim kipi
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var groupPicked by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val closedTabs by com.gtarayici.browser.ui.components.rememberClosedTabs()
    var showClosed by remember { mutableStateOf(false) }
    val canReopen = !showPrivate && !closedTabs.isNullOrEmpty()
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var revealGroup by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = picked != null || searching) {
        if (picked != null) picked = null else { searching = false; query = "" }
    }
    LaunchedEffect(showPrivate) { picked = null }
    val selectionMode = picked != null
    val tapCard: (String) -> Unit = { id ->
        val current = picked
        if (current != null) picked = if (id in current) current - id else current + id else onSelect(id)
    }
    val oldTabs = visible.filter { System.currentTimeMillis() - it.lastAccess > OLD_TAB_MS && it.id != selectedTabId && it.lastAccess > 0 }
    val filtered = if (query.isBlank()) null else visible.filter {
        com.gtarayici.browser.search.TextMatch.matches(query, it.content.title, it.content.url)
    }

    OverlayScaffold(
        title = stringResource(R.string.action_tabs),
        onBack = onBack,
        backdrop = true,
        actions = {
            val chosen = picked
            if (chosen != null) {
                Text(
                    pluralStringResource(R.plurals.tabs_selected, chosen.size, chosen.size),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(end = 4.dp),
                )
                IconButton(onClick = { picked = visible.map { it.id }.toSet() }) {
                    Icon(Icons.Rounded.SelectAll, stringResource(R.string.tabs_select_all))
                }
                IconButton(onClick = { groupPicked = true }, enabled = chosen.isNotEmpty()) {
                    Icon(Icons.Rounded.CreateNewFolder, stringResource(R.string.tab_groups_add_to))
                }
                IconButton(onClick = { onCloseMany(chosen.toList()); picked = null }, enabled = chosen.isNotEmpty()) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.tabs_close_selected))
                }
            }
        },
        floatingActionButton = {
            // Tek elle kullanım: arama, yeni sekme ve öteki işlemler başparmağın altında, ekranın altında durur.
            if (!locked && !selectionMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (visible.isNotEmpty()) RoundKey(Icons.Rounded.Search, stringResource(R.string.tabs_search)) { searching = !searching; if (!searching) query = "" }
                    AddFab(stringResource(if (showPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab)) {
                        onNewTab(showPrivate)
                    }
                    if (visible.isNotEmpty() || canReopen) Box {
                        RoundKey(Icons.Rounded.MoreVert, stringResource(R.string.action_menu)) { overflow = true }
                        DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                        if (canReopen) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.closed_tabs)) },
                                leadingIcon = { Icon(Icons.Rounded.Restore, null) },
                                onClick = { overflow = false; showClosed = true },
                            )
                        }
                        if (visible.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.tabs_select)) },
                            leadingIcon = { Icon(Icons.Rounded.Checklist, null) },
                            onClick = { overflow = false; picked = emptySet() },
                        )
                        if (oldTabs.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(pluralStringResource(R.plurals.tabs_close_old, oldTabs.size, oldTabs.size)) },
                                leadingIcon = { Icon(Icons.Rounded.History, null) },
                                onClick = { overflow = false; onCloseMany(oldTabs.map { it.id }) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.tabs_close_all)) },
                            leadingIcon = { Icon(Icons.Rounded.ClearAll, null) },
                            onClick = { overflow = false; onCloseAll(showPrivate) },
                        )
                        }
                    }
                    }
                }
            }
        },
        floatingActionButtonPosition = androidx.compose.material3.FabPosition.Center,
    ) { modifier ->
        if (showClosed) com.gtarayici.browser.ui.components.ClosedTabsSheet(onOpen = onReopen, onDismiss = { showClosed = false })
        Column(modifier) {
            // Normal / gizli sekmeler: cam zemin üstünde iki bölümlü seçici.
            SegmentedSwitch(
                showPrivate = showPrivate,
                normalLabel = "${stringResource(R.string.tabs_normal)} (${tabs.count { !it.content.private }})",
                privateLabel = if (privateLocked) {
                    stringResource(R.string.tabs_private)
                } else {
                    val privateCount = tabs.count { it.content.private }
                    if (privateCount == 0) stringResource(R.string.tabs_private)
                    else "${stringResource(R.string.tabs_private)} ($privateCount)"
                },
                onSelect = { showPrivate = it },
            )
            if (showPrivate && !locked) PrivateKeepRow()
            if (searching && !locked) FilterField(query, autoFocus = true) { query = it }
            if (locked) {
                LockScreen(
                    stringResource(R.string.lock_title_private),
                    com.gtarayici.browser.security.AppLock.PRIVATE,
                    background = Color.Transparent,
                    body = stringResource(R.string.tabs_private_locked_body),
                    onBiometric = onUnlockPrivate,
                )
            } else if (filtered != null) {
                if (filtered.isEmpty()) {
                    EmptyState(stringResource(R.string.tabs_search_empty), icon = Icons.Rounded.SearchOff)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 104.dp),
                    ) {
                        items(filtered, key = { it.id }) { tab ->
                            TabCard(
                                tab,
                                selected = tab.id == selectedTabId,
                                groupColor = null,
                                onSelect = tapCard,
                                onClose = onClose,
                                onAddToGroup = { groupTarget = tab },
                                onRemoveFromGroup = null,
                                checked = picked?.contains(tab.id),
                                onStartSelection = { picked = setOf(tab.id) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            } else if (visible.isEmpty()) {
                EmptyState(
                    stringResource(if (showPrivate) R.string.tabs_private_empty else R.string.tabs_empty),
                    icon = Icons.Rounded.Tab,
                    actionLabel = stringResource(if (showPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab),
                    onAction = { onNewTab(showPrivate) },
                )
            } else {
                val byId = visible.associateBy { it.id }
                // Yeni oluşturulan grup görünür olsun: başlığına kaydırılır.
                LaunchedEffect(revealGroup, groups) {
                    val target = revealGroup ?: return@LaunchedEffect
                    var index = 0
                    for (group in groups) {
                        if (group.id == target) {
                            gridState.animateScrollToItem(index)
                            revealGroup = null
                            break
                        }
                        index += 1 + if (group.collapsed) 0 else group.tabIds.count { it in byId }
                    }
                }
                // Açılışta (ve Gizli ile normal sekmeler arasında geçince) seçili sekme görünür olsun:
                // kalabalık listede kullanıcı kendi sekmesini aramasın.
                LaunchedEffect(showPrivate) {
                    val target = selectedTabId ?: return@LaunchedEffect
                    var index = 0
                    for (group in groups) {
                        val members = group.tabIds.filter { it in byId }
                        if (target in members) {
                            gridState.scrollToItem(if (group.collapsed) index else index + 1 + members.indexOf(target))
                            return@LaunchedEffect
                        }
                        index += 1 + if (group.collapsed) 0 else members.size
                    }
                    val at = ungrouped.indexOfFirst { it.id == target }
                    if (at < 0) return@LaunchedEffect
                    if (groups.isNotEmpty()) index += 1
                    gridState.scrollToItem(index + at)
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 104.dp),
                ) {
                    groups.forEach { group ->
                        val members = group.tabIds.mapNotNull { byId[it] }
                        item(key = "group-" + group.id, span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.animateItem()) { GroupHeader(
                                group = group,
                                count = members.size,
                                onToggle = { tabGroups.toggleCollapsed(group.id) },
                                onEdit = { editGroup = group },
                                onNewTab = { onNewTabInGroup(group.id) },
                                onUngroup = { tabGroups.ungroup(group.id) },
                                onCloseGroup = { members.forEach { onClose(it.id) } },
                            ) }
                        }
                        if (!group.collapsed) {
                            items(members, key = { it.id }) { tab ->
                                TabCard(
                                    tab,
                                    selected = tab.id == selectedTabId,
                                    groupColor = Color(group.color),
                                    onSelect = tapCard,
                                    onClose = onClose,
                                    onAddToGroup = { groupTarget = tab },
                                    onRemoveFromGroup = { tabGroups.removeTab(tab.id) },
                                    checked = picked?.contains(tab.id),
                                    onStartSelection = { picked = setOf(tab.id) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                    if (groups.isNotEmpty() && ungrouped.isNotEmpty()) {
                        item(key = "ungrouped", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                stringResource(R.string.tab_groups_other),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                            )
                        }
                    }
                    items(ungrouped, key = { it.id }) { tab ->
                        TabCard(
                            tab,
                            selected = tab.id == selectedTabId,
                            groupColor = null,
                            onSelect = tapCard,
                            onClose = onClose,
                            onAddToGroup = { groupTarget = tab },
                            onRemoveFromGroup = null,
                            checked = picked?.contains(tab.id),
                            onStartSelection = { picked = setOf(tab.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                    if (inactive.isNotEmpty()) {
                        item(key = "inactive", span = { GridItemSpan(maxLineSpan) }) {
                            InactiveHeader(inactive.size, showInactive, { showInactive = !showInactive }) { onCloseMany(inactive.map { it.id }) }
                        }
                    }
                    if (showInactive) {
                        items(inactive, key = { it.id }) { tab ->
                            TabCard(
                                tab,
                                selected = tab.id == selectedTabId,
                                groupColor = null,
                                onSelect = tapCard,
                                onClose = onClose,
                                onAddToGroup = { groupTarget = tab },
                                onRemoveFromGroup = null,
                                checked = picked?.contains(tab.id),
                                onStartSelection = { picked = setOf(tab.id) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }

    if (groupPicked) {
        val chosen = visible.filter { it.id in picked.orEmpty() }
        val first = chosen.firstOrNull()
        if (first == null) {
            groupPicked = false
        } else {
            AddToGroupDialog(
                groups = allGroups.filter { it.contextId == first.contextId },
                onPick = { group -> chosen.forEach { tabGroups.addTab(group.id, it.id) }; groupPicked = false; picked = null },
                onCreate = { name, color ->
                    val group = tabGroups.create(name, color, first)
                    chosen.drop(1).forEach { tabGroups.addTab(group.id, it.id) }
                    revealGroup = group.id
                    groupPicked = false
                    picked = null
                },
                onDismiss = { groupPicked = false },
            )
        }
    }

    groupTarget?.let { tab ->
        val candidates = allGroups.filter { it.contextId == tab.contextId && tab.id !in it.tabIds }
        AddToGroupDialog(
            groups = candidates,
            onPick = { tabGroups.addTab(it.id, tab.id); groupTarget = null },
            onCreate = { name, color -> revealGroup = tabGroups.create(name, color, tab).id; groupTarget = null },
            onDismiss = { groupTarget = null },
        )
    }
    editGroup?.let { group ->
        GroupEditorDialog(
            title = stringResource(R.string.tab_groups_edit),
            initialName = group.name,
            initialColor = group.color,
            onSave = { name, color ->
                tabGroups.rename(group.id, name)
                tabGroups.setColor(group.id, color)
                editGroup = null
            },
            onDismiss = { editGroup = null },
        )
    }
}

/** Uzun süredir açılmayan sekmelerin bölümü; dokununca açılır, hepsi birden kapatılabilir. */
@Composable
private fun InactiveHeader(count: Int, open: Boolean, onToggle: () -> Unit, onCloseAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(CircleShape).clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, stringResource(if (open) R.string.tabs_inactive_hide else R.string.tabs_inactive_show))
            Column(Modifier.padding(start = 8.dp)) {
                Text(pluralStringResource(R.plurals.tabs_inactive, count, count), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.tabs_inactive_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        androidx.compose.material3.TextButton(onClick = onCloseAll) { Text(stringResource(R.string.tabs_inactive_close)) }
    }
}

/** Normal ve gizli sekmeler arasında geçiş: cam hap içinde iki bölüm, seçili olan dolu. */
@Composable
private fun SegmentedSwitch(
    showPrivate: Boolean,
    normalLabel: String,
    privateLabel: String,
    onSelect: (Boolean) -> Unit,
) {
    val glass = glassColors(GlassLevel.OverBackdrop)
    // Seçili bölümün dolgusu bir bölümden ötekine kayar.
    val position by animateFloatAsState(if (showPrivate) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "bölüm")
    val fill = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(52.dp)
            .glass(CircleShape, glass)
            .padding(5.dp)
            .drawBehind {
                val half = size.width / 2
                drawRoundRect(
                    fill,
                    topLeft = Offset(half * position.coerceIn(0f, 1f), 0f),
                    size = Size(half, size.height),
                    cornerRadius = CornerRadius(size.height / 2),
                )
            }
            .selectableGroup(),
    ) {
        listOf(false to normalLabel, true to privateLabel).forEach { (private, label) ->
            val selected = showPrivate == private
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(private) }),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint by animateColorAsState(
                    if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    label = "bölüm yazısı",
                )
                if (private) {
                    Icon(Icons.Rounded.VisibilityOff, null, tint = tint, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                    color = tint,
                    maxLines = 1,
                )
            }
        }
    }
}

private const val INACTIVE_TAB_MS = 14L * 24 * 60 * 60 * 1000

private fun isInactive(tab: TabSessionState) = System.currentTimeMillis() - maxOf(tab.lastAccess, tab.createdAt) > INACTIVE_TAB_MS

/** Bu süredir açılmamış sekmeler "eski" sayılır (7 gün). */
private const val OLD_TAB_MS = 7L * 24 * 60 * 60 * 1000

/** Gizli sekmelerin ne zaman kapanacağını söyler; dokununca değiştirilir. */
@Composable
private fun PrivateKeepRow() {
    val settings = LocalContext.current.components.settings
    val keep by settings.privateTabsKeep.collectAsState()
    var open by remember { mutableStateOf(false) }
    androidx.compose.material3.TextButton(onClick = { open = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Icon(Icons.Rounded.Timer, null, Modifier.size(18.dp))
        Text(
            stringResource(R.string.private_keep_row, com.gtarayici.browser.ui.screens.settings.privateKeepLabel(keep)),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    if (open) com.gtarayici.browser.ui.screens.settings.PrivateKeepDialog(settings) { open = false }
}

/** Alt çubuktaki yuvarlak cam düğme (arama, diğer işlemler). */
@Composable
private fun RoundKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val glass = com.gtarayici.browser.ui.designsystem.glassColors(com.gtarayici.browser.ui.designsystem.GlassLevel.Dense)
    androidx.compose.material3.SmallFloatingActionButton(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.CircleShape,
        containerColor = glass.fill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(48.dp),
    ) { Icon(icon, label) }
}
