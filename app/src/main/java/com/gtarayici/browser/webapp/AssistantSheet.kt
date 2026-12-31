package com.gtarayici.browser.webapp

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.downloads.manager.MediaKind
import com.gtarayici.browser.downloads.manager.PageScan
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.components.MenuGrid
import com.gtarayici.browser.ui.components.MenuItem
import com.gtarayici.browser.ui.components.RoundAction
import com.gtarayici.browser.ui.components.SiteControls
import com.gtarayici.browser.ui.components.observe
import com.gtarayici.browser.ui.components.setProtection
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.glassColors
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.vpn.VpnStatus
import com.gtarayici.browser.youtube.YouTubeDownloader
import mozilla.components.browser.state.selector.findCustomTab

/** Asistanın, web uygulaması ekranının yürüttüğü işleri. */
interface AssistantActions {
    fun home()
    fun reload()
    fun share()
    fun copyLink()
    fun openInBrowser()
    fun openDownloads()
    fun downloadVideo()
    fun downloadPlaylist(url: String)
    fun pageFiles()
    fun playInPlayer()
    fun findInPage()
    fun saveAsPdf()
    fun print()
    fun screenshot()
    fun readAloud()
    fun saveForLater()
    fun toggleDesktop()
}

/**
 * Yüklü web uygulamalarının sayfa asistanı: adres çubuğu ve üç nokta menüsü olmadığı için tarayıcının işe yarar
 * özellikleri burada toplanır. En üstte sayfada bulunanlar (video, liste, ses, belge, görsel), altında VPN ve Reflex
 * anahtarları, sonra sayfa araçları ve sitenin ayarları.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantSheet(tabId: String, hasVideo: Boolean, actions: AssistantActions, onDismiss: () -> Unit) {
    val components = LocalContext.current.components
    val current by components.store.observe { it.findCustomTab(tabId) }
    val tab = current ?: return
    val url = tab.content.url
    var scan by remember { mutableStateOf<PageScan?>(null) }
    var siteOpen by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val siteTop = remember { intArrayOf(0) }
    // Açılan ayarlar ekranın altında kalıp dokunma boşa gitmiş gibi görünmesin.
    LaunchedEffect(siteOpen) {
        if (!siteOpen) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        scroll.animateScrollTo(minOf(siteTop[0], scroll.maxValue))
    }
    val ownPlayer by components.settings.ownPlayer.collectAsState()
    LaunchedEffect(url) { scan = tab.engineState.engineSession?.let { components.resourceScanner.scan(it) } }
    fun run(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFullSheetState(),
        containerColor = glassColors(GlassLevel.Dense).fill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(30.dp),
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        Column(
            Modifier.navigationBarsPadding().verticalScroll(scroll)
                .padding(start = Spacing.screen, end = Spacing.screen, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Favicon(url, size = 32.dp, private = tab.content.private)
                Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                    Text(
                        tab.content.title.ifBlank { UrlInput.host(url) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        UrlInput.host(url),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundAction(Icons.Rounded.Home, R.string.assistant_home, onClick = run(actions::home))
                RoundAction(Icons.Rounded.Refresh, R.string.action_reload, onClick = run(actions::reload))
                RoundAction(Icons.Rounded.Share, R.string.action_share, onClick = run(actions::share))
                RoundAction(Icons.AutoMirrored.Rounded.OpenInNew, R.string.webapp_open_in_browser, caption = R.string.assistant_browser_short, onClick = run(actions::openInBrowser))
            }

            val playlist = when {
                YouTubeDownloader.isPlaylistPage(url) && !YouTubeDownloader.isVideoPage(url) -> url
                else -> YouTubeDownloader.playlistUrl(url)
            }
            if (hasVideo) {
                VideoCard(onDownload = run(actions::downloadVideo), onPlay = if (ownPlayer) run(actions::playInPlayer) else null)
            }
            playlist?.let { list ->
                FoundRow(Icons.Rounded.PlaylistPlay, stringResource(R.string.menu_tile_playlist), null, run { actions.downloadPlaylist(list) })
            }
            foundSummary(scan)?.let { FoundRow(Icons.Rounded.FileDownload, stringResource(R.string.assistant_files), it, run(actions::pageFiles)) }

            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                VpnCard(tab.content.private, Modifier.weight(1f).fillMaxHeight(), onDismiss)
                val protected = !tab.trackingProtection.ignoredOnTrackingProtection
                ToggleCard(
                    icon = Icons.Rounded.Shield,
                    hue = Color(0xFF2F8A52),
                    title = stringResource(R.string.reflex_title),
                    summary = stringResource(if (protected) R.string.assistant_reflex_on else R.string.assistant_reflex_off),
                    checked = protected,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { setProtection(components, tabId, it) }
            }

            val items = listOf(
                MenuItem("pdf", Icons.Rounded.PictureAsPdf, R.string.menu_tile_pdf, page = true, onClick = actions::saveAsPdf),
                MenuItem("screenshot", Icons.Rounded.Screenshot, R.string.menu_tile_screenshot, page = true, onClick = actions::screenshot),
                MenuItem("find", Icons.Rounded.FindInPage, R.string.menu_tile_find, page = true, onClick = actions::findInPage),
                MenuItem("read_aloud", Icons.Rounded.RecordVoiceOver, R.string.menu_tile_read_aloud, page = true, onClick = actions::readAloud),
                MenuItem("save_later", Icons.Rounded.BookmarkAdd, R.string.menu_tile_save_later, page = true, onClick = actions::saveForLater),
                MenuItem("copy_link", Icons.Rounded.ContentCopy, R.string.menu_tile_copy_link, page = true, onClick = actions::copyLink),
                MenuItem("print", Icons.Rounded.Print, R.string.menu_tile_print, page = true, onClick = actions::print),
                MenuItem("desktop", Icons.Rounded.DesktopWindows, R.string.menu_tile_desktop, page = true, active = tab.content.desktopMode, onClick = actions::toggleDesktop),
                MenuItem("downloads", Icons.Rounded.Download, R.string.menu_downloads, page = false, onClick = actions::openDownloads),
            )
            MenuGrid(items, editing = false, pinnedIds = emptyList(), onTap = { run(it.onClick)() }, onLongPress = {})

            Column(
                Modifier.onPlaced { siteTop[0] = it.positionInParent().y.toInt() },
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                FoundRow(Icons.Rounded.Tune, stringResource(R.string.assistant_site), stringResource(R.string.assistant_site_summary)) { siteOpen = !siteOpen }
                if (siteOpen) SiteControls(tab)
            }
        }
    }
}

/** "3 ses · 2 belge · 14 görsel"; bir şey yoksa null. */
@Composable
private fun foundSummary(scan: PageScan?): String? {
    val groups = scan?.groups ?: return null
    fun count(vararg kinds: MediaKind) = kinds.sumOf { groups[it]?.size ?: 0 }
    val parts = listOf(
        count(MediaKind.VIDEO, MediaKind.STREAM) to R.string.assistant_count_video,
        count(MediaKind.AUDIO) to R.string.assistant_count_audio,
        count(MediaKind.DOCUMENT) to R.string.assistant_count_document,
        count(MediaKind.IMAGE) to R.string.assistant_count_image,
    ).filter { it.first > 0 }
    if (parts.isEmpty()) return null
    return parts.map { (count, text) -> stringResource(text, count) }.joinToString(" · ")
}

@Composable
private fun VideoCard(onDownload: () -> Unit, onPlay: (() -> Unit)?) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.OndemandVideo, null)
                Text(stringResource(R.string.assistant_video), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = Spacing.md))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.assistant_download), maxLines = 1)
                }
                if (onPlay != null) {
                    FilledTonalButton(onClick = onPlay, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.SmartDisplay, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.own_player_open), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun FoundRow(icon: ImageVector, title: String, summary: String?, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = Spacing.lg, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** VPN: anahtar son kullanılan sunucuya bağlanır; sunucu yoksa ya da karta dokunulursa VPN ekranı açılır. */
@Composable
private fun VpnCard(private: Boolean, modifier: Modifier, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val vpn = context.components.vpn
    val status by vpn.status.collectAsState()
    val privateOnly by vpn.privateOnly.collectAsState()
    val openScreen = {
        onDismiss()
        context.startActivity(Intent(context, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_VPN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    val now = status
    ToggleCard(
        icon = Icons.Rounded.VpnKey,
        hue = Color(0xFF5562BE),
        title = stringResource(R.string.menu_vpn),
        summary = when (now) {
            VpnStatus.Off -> stringResource(R.string.vpn_tile_off)
            VpnStatus.Connecting -> stringResource(R.string.vpn_notification_connecting)
            is VpnStatus.Error -> stringResource(R.string.vpn_tile_error)
            is VpnStatus.Connected -> if (privateOnly && !private) stringResource(R.string.assistant_vpn_private_only) else now.server.name
        },
        checked = now is VpnStatus.Connected || now == VpnStatus.Connecting,
        modifier = modifier,
        onClick = openScreen,
    ) { if (!vpn.toggle()) openScreen() }
}

@Composable
private fun ToggleCard(
    icon: ImageVector,
    hue: Color,
    title: String,
    summary: String,
    checked: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    Surface(shape = RoundedCornerShape(24.dp), color = hue.copy(alpha = if (checked) 0.18f else 0.08f), modifier = modifier) {
        Column(Modifier.clickable { onClick?.invoke() ?: onChange(!checked) }.padding(Spacing.md)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null)
                Spacer(Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = onChange)
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
