package com.gtarayici.browser.ui.screens

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.neverEqualPolicy
import kotlin.math.abs
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.gtarayici.browser.components
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.components.Favicon
import mozilla.components.browser.state.state.TabSessionState

@Composable
internal fun TabCard(
    tab: TabSessionState,
    selected: Boolean,
    groupColor: Color?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onAddToGroup: () -> Unit,
    onRemoveFromGroup: (() -> Unit)?,
    /** Seçim kipinde işaretli mi; null ise seçim kipi kapalıdır. */
    checked: Boolean? = null,
    onStartSelection: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(1) }
    // Seçilen karta yaklaşarak açılsın diye kartın ekrandaki yeri (yalnız dokununca okunur).
    val tabsMotion = com.gtarayici.browser.ui.navigation.LocalTabsMotion.current
    val screen = LocalView.current
    var place by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    val url = tab.content.url
    val isBlank = url.isBlank() || url == "about:blank"
    val title = tab.content.title.ifBlank {
        UrlInput.displayUrl(url).ifBlank { stringResource(R.string.tab_untitled) }
    }
    val thumbnails = LocalContext.current.components.tabThumbnails
    val stamps = thumbnails.stamps.collectAsState()
    // Yalnız bu sekmenin önizlemesi değişince yeniden yüklenir (her ekran görüntüsünde tüm kartlar yenilenmesin).
    val stamp by remember(tab.id) { androidx.compose.runtime.derivedStateOf { stamps.value[tab.id] ?: 0 } }
    val thumbnail by produceState(thumbnails.cached(tab.id), tab.id, stamp, isBlank) {
        value = if (isBlank) null else thumbnails.load(tab.id, tab.content.private)
    }

    val glass = com.gtarayici.browser.ui.designsystem.glassColors(com.gtarayici.browser.ui.designsystem.GlassLevel.OverBackdrop)
    val scheme = MaterialTheme.colorScheme
    val site = if (isBlank) stringResource(R.string.app_name) else UrlInput.host(url).removePrefix("www.").removePrefix("m.")
    // Konsept: büyük köşeli cam kart; üstte site simgesi, adı ve yuvarlak kapat düğmesi, ortada çerçeveli önizleme,
    // altta sayfa başlığı. Etkin sekme yeşil çerçeve ve "Aktif" etiketiyle belirgin.
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = glass.fill),
        border = when {
            selected -> BorderStroke(2.dp, scheme.primary)
            groupColor != null -> BorderStroke(2.dp, groupColor)
            else -> BorderStroke(1.dp, glass.edge)
        },
        modifier = modifier
            .padding(6.dp)
            .fillMaxWidth()
            .onGloballyPositioned { place = it }
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            // Yana kaydırınca sekme kapanır.
            .graphicsLayer {
                translationX = offset.value
                alpha = 1f - (abs(offset.value) / width).coerceIn(0f, 0.85f)
            }
            .draggable(
                enabled = checked == null,
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta -> scope.launch { offset.snapTo(offset.value + delta) } },
                onDragStopped = { velocity ->
                    val dismiss = abs(offset.value) > width * 0.35f || abs(velocity) > 2_500f
                    if (dismiss) {
                        val direction = if (offset.value + velocity * 0.1f < 0) -1 else 1
                        offset.animateTo(direction * width * 1.2f)
                        onClose(tab.id)
                    } else {
                        offset.animateTo(0f)
                    }
                },
            )
            .combinedClickable(
                onClick = {
                    if (checked == null) {
                        place?.takeIf { it.isAttached }?.let {
                            tabsMotion.cardChosen(it.boundsInRoot().center, IntSize(screen.width, screen.height))
                        }
                    }
                    onSelect(tab.id)
                },
                onLongClick = { if (checked == null) menu = true },
            ),
    ) {
        // Uzun basınca: gruba ekle / gruptan çıkar
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tabs_select)) },
                leadingIcon = { Icon(Icons.Rounded.Checklist, null) },
                onClick = { menu = false; onStartSelection() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tab_groups_add_to)) },
                leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) },
                onClick = { menu = false; onAddToGroup() },
            )
            if (onRemoveFromGroup != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tab_groups_remove)) },
                    leadingIcon = { Icon(Icons.Rounded.FolderOff, null) },
                    onClick = { menu = false; onRemoveFromGroup() },
                )
            }
        }
        Row(
            Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape).background(scheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                Favicon(url, size = 16.dp, private = tab.content.private)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                site,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Kapat düğmesiyle seçim kutusu aynı boyutta: seçim kipine geçince kartlar kaymasın.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp,
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    if (checked != null) {
                        val name = tab.content.title.ifBlank { tab.content.url }
                        androidx.compose.material3.Checkbox(
                            checked = checked,
                            onCheckedChange = { onSelect(tab.id) },
                            modifier = Modifier.semantics { contentDescription = name },
                        )
                    } else {
                        IconButton(
                            onClick = { onClose(tab.id) },
                            modifier = Modifier
                                .size(32.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(glass.tint),
                        ) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.action_close), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.86f)
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.surface)
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = thumbnail
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (isBlank) {
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.primary,
                        )
                    } else {
                        Favicon(url, size = 40.dp, private = tab.content.private)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            UrlInput.host(url),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
            if (selected) {
                Text(
                    stringResource(R.string.tabs_active),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = scheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(scheme.primary)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        // İki satır: benzer başlıklı sekmeler (ör. aynı sitenin sayfaları) ayırt edilebilsin.
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
        )
    }
}
