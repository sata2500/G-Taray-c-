package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.EnhancedEncryption
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.pluralStringResource
import com.gtarayici.browser.ui.feedback.UiText
import android.text.format.Formatter
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import com.gtarayici.browser.ui.designsystem.ListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.downloads.DownloadedFiles
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.components.observe
import mozilla.components.browser.state.state.content.DownloadState
import com.gtarayici.browser.downloads.manager.DownloadCategories
import com.gtarayici.browser.downloads.manager.DownloadCategory
import com.gtarayici.browser.downloads.manager.DownloadTask
import com.gtarayici.browser.downloads.manager.TaskStatus
import com.gtarayici.browser.downloads.manager.WaitReason
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import com.gtarayici.browser.ui.designsystem.AppChip
import androidx.compose.material.icons.rounded.Settings

/** İndirilenler. [private]: gizli sekmelerdeyken yalnızca gizli sekmelerde indirilenler gösterilir (ve tersi). */
@Composable
fun DownloadsScreen(
    private: Boolean = false,
    onOpenVault: (itemId: String?) -> Unit = {},
    /** Dosyaları uygulamanın görüntüleyicisinde açar (yana kaydırınca diğer indirilenlere geçilir). */
    onOpenFiles: (List<com.gtarayici.browser.viewer.FileSource>, Int) -> Unit = { _, _ -> },
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val components = context.components
    val downloads by components.store.observe { state ->
        state.downloads.values.filter { it.private == private }.sortedByDescending { it.createdTime }
    }
    val youtubeLive by com.gtarayici.browser.youtube.YouTubeDownloads.live.collectAsState()
    var removing by remember { mutableStateOf<DownloadState?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val queue = components.downloadQueue
    val tasks by queue.tasks.collectAsState()
    val restored by queue.restored.collectAsState()
    var filter by remember { mutableStateOf<DownloadCategory?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    if (showSettings) DownloadSettingsSheet(onDismiss = { showSettings = false })
    removing?.let { download ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(download.fileName.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(R.string.download_delete_question)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    val vaultItem = download.directoryPath?.takeIf { it.startsWith(com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX) }
                    val deleted = if (vaultItem != null) {
                        components.applicationScope.launch { components.vault.delete(vaultItem.removePrefix(com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX)) }
                        true
                    } else {
                        DownloadedFiles.delete(context, download.fileName, download.directoryPath)
                    }
                    components.downloadsUseCases.removeDownload(download.id)
                    if (!deleted) context.components.messenger.error(UiText.res(R.string.download_delete_failed))
                }) { Text(stringResource(R.string.download_delete_file), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                // Ayrı öğeler: dar ekranda düğmeler alt alta geçer.
                TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) }
                TextButton(onClick = {
                    removing = null
                    components.downloadsUseCases.removeDownload(download.id)
                }) { Text(stringResource(R.string.download_remove_from_list)) }
            },
        )
    }
    var cancelling by remember { mutableStateOf<DownloadState?>(null) }
    cancelling?.let { download ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text(stringResource(R.string.dm_cancel_title)) },
            text = { Text(stringResource(R.string.dm_cancel_body, download.fileName.orEmpty())) },
            confirmButton = {
                TextButton(onClick = {
                    cancelling = null
                    when {
                        queue.owns(download.id) -> queue.cancel(download.id)
                        com.gtarayici.browser.youtube.YouTubeDownloads.owns(download.id) ->
                            com.gtarayici.browser.youtube.YouTubeDownloads.cancel(context, download.id)
                        else -> components.downloadsUseCases.removeDownload(download.id)
                    }
                }) { Text(stringResource(R.string.dm_cancel), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text(stringResource(R.string.dm_cancel_keep)) } },
        )
    }

    val encrypt by components.settings.encryptPrivateDownloads.collectAsState()
    OverlayScaffold(
        title = stringResource(if (private) R.string.downloads_private_title else R.string.menu_downloads),
        onBack = onBack,
        actions = {
            // Tümünü duraklat / sürdür: yalnızca bu ekrandaki (gizli ya da normal) yöneticinin indirmeleri.
            val mine = tasks.filter { it.private == private }
            if (mine.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED || it.status == TaskStatus.WAITING }) {
                IconButton(onClick = { mine.filter { it.status != TaskStatus.PAUSED }.forEach { queue.pause(it.id) } }) {
                    Icon(Icons.Rounded.Pause, stringResource(R.string.dlx_pause_all))
                }
            } else if (mine.any { it.status == TaskStatus.PAUSED }) {
                IconButton(onClick = { mine.filter { it.status == TaskStatus.PAUSED }.forEach { queue.resume(it.id) } }) {
                    Icon(Icons.Rounded.PlayArrow, stringResource(R.string.dlx_resume_all))
                }
            }
            if (private) {
                IconButton(onClick = { onOpenVault(null) }) {
                    Icon(Icons.Rounded.EnhancedEncryption, stringResource(R.string.vault_title))
                }
            }
            IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Rounded.Settings, stringResource(R.string.dlx_settings))
            }
        },
    ) { modifier ->
        if (downloads.isEmpty()) {
            Column(modifier) {
                if (private) EncryptRow(encrypt) { components.settings.setEncryptPrivateDownloads(it) }
                EmptyState(
                    stringResource(if (private) R.string.downloads_private_empty else R.string.downloads_empty),
                    Modifier.weight(1f),
                    icon = Icons.Rounded.Download,
                )
            }
        } else {
            // Kategori süzgeci; sürenler üstte, bitenler altta.
            val shown = downloads.filter { filter == null || it.category() == filter }
            val active = shown.filter { it.status.isActive() }
            val finished = shown.filterNot { it.status.isActive() }
            LazyColumn(modifier) {
                item {
                    CategoryChips(downloads, filter) { filter = it }
                }
                if (shown.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.dlx_category_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                        )
                    }
                }
                if (private) {
                    item { EncryptRow(encrypt) { components.settings.setEncryptPrivateDownloads(it) } }
                    item {
                        Text(
                            stringResource(if (encrypt) R.string.downloads_private_info_vault else R.string.downloads_private_info),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
                if (active.isNotEmpty()) {
                    item { com.gtarayici.browser.ui.designsystem.SectionHeader(stringResource(R.string.downloads_section_active)) }
                }
                val sections = listOf(active, finished)
                sections.forEachIndexed { index, section ->
                if (index == 1 && active.isNotEmpty() && finished.isNotEmpty()) {
                    item { com.gtarayici.browser.ui.designsystem.SectionHeader(stringResource(R.string.downloads_section_done)) }
                }
                items(section, key = { it.id }) { download ->
                    val done = download.status == DownloadState.Status.COMPLETED
                    val managed = tasks.firstOrNull { it.id == download.id }
                    val waiting = managed?.takeIf { it.status == TaskStatus.WAITING }?.waitingFor
                    // Kalan süre: indirme boyunca aynı tahminci kullanılır (bayt sayısı değiştikçe güncellenir).
                    val estimator = remember(download.id) { com.gtarayici.browser.ui.feedback.ProgressEstimator() }
                    val remaining = remember(download.currentBytesCopied, download.status) {
                        val total = download.contentLength
                        if (download.status == DownloadState.Status.DOWNLOADING && total != null) {
                            estimator.update(download.currentBytesCopied, total)
                        } else {
                            null
                        }
                    }
                    val vaultId = download.directoryPath?.takeIf { it.startsWith(com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX) }
                        ?.removePrefix(com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX)
                    val active = download.status.isActive()
                    val remove: () -> Unit = {
                        when {
                            // Tamamlanan indirmede dosyanın da silinip silinmeyeceği sorulur.
                            done -> removing = download
                            // Süren indirmede yarım dosya da silinir: önce sorulur.
                            active -> cancelling = download
                            queue.owns(download.id) -> queue.cancel(download.id)
                            else -> components.downloadsUseCases.removeDownload(download.id)
                        }
                    }
                    val open: () -> Unit = open@{
                            if (!done) return@open
                            if (vaultId != null) {
                                onOpenVault(vaultId)
                                return@open
                            }
                            // Uygulamanın açabildiği dosyalar kendi görüntüleyicisinde açılır.
                            if (com.gtarayici.browser.viewer.FileKind.of(download.fileName.orEmpty(), download.contentType) != com.gtarayici.browser.viewer.FileKind.OTHER) {
                                scope.launch {
                                    val viewable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        downloads.filter {
                                            it.status == DownloadState.Status.COMPLETED && it.directoryPath?.startsWith(com.gtarayici.browser.vault.Vault.DOWNLOAD_PREFIX) != true &&
                                                com.gtarayici.browser.viewer.FileKind.of(it.fileName.orEmpty(), it.contentType) != com.gtarayici.browser.viewer.FileKind.OTHER
                                        }.mapNotNull { d ->
                                            DownloadedFiles.uri(context, d.fileName, d.directoryPath)?.let { uri ->
                                                d.id to com.gtarayici.browser.viewer.UriSource(context, uri, d.fileName.orEmpty(), d.contentType, d.contentLength ?: -1)
                                            }
                                        }
                                    }
                                    val index = viewable.indexOfFirst { it.first == download.id }
                                    if (index >= 0) onOpenFiles(viewable.map { it.second }, index)
                                    else context.components.messenger.warning(UiText.res(R.string.download_open_failed))
                                }
                                return@open
                            }
                            val opened = components.downloadFileUtils.openFile(
                                fileName = download.fileName,
                                directoryPath = download.directoryPath,
                                contentType = download.contentType,
                            )
                            if (!opened) {
                                context.components.messenger.warning(UiText.res(R.string.download_open_failed))
                            }
                    }
                    Box {
                    ListRow(
                        leading = {
                            // Dosya türüne göre simge, renkli küçük bir kutuda.
                            Surface(
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    Icon(
                                        if (vaultId != null) Icons.Rounded.EnhancedEncryption else typeIcon(download.fileName.orEmpty(), download.contentType),
                                        null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        },
                        headline = {
                            Text(download.fileName ?: download.url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supporting = {
                            Column {
                                val task = tasks.firstOrNull { it.id == download.id }
                                val live = task?.takeIf { it.status == com.gtarayici.browser.downloads.manager.TaskStatus.RUNNING }
                                val failure = task?.error?.takeIf { download.status == DownloadState.Status.FAILED }
                                val yt = youtubeLive[download.id]?.takeIf { download.status == DownloadState.Status.DOWNLOADING }
                                Text(
                                    if (download.status == DownloadState.Status.FAILED && !restored) {
                                        stringResource(R.string.dm_preparing)
                                    } else if (yt != null) youtubeStatusText(yt, download.url) else {
                                        downloadStatusText(download, live?.remainingMs ?: remaining, waiting, live)
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                // Neden indirilemediği ve ne yapılabileceği.
                                failure?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                                }
                                if (download.status == DownloadState.Status.PAUSED) {
                                    // Duraklatılan veya bağlantı bekleyen indirme: ne kadarının indiği görünsün.
                                    (task?.progress ?: download.progress?.let { it / 100f })?.let { paused ->
                                        LinearProgressIndicator(
                                            progress = { paused },
                                            color = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                        )
                                    }
                                }
                                if (download.status == DownloadState.Status.DOWNLOADING) {
                                    // Parça sayısıyla ilerleyen akışlar (HLS) ve YouTube indirmeleri kendi ilerlemesini verir.
                                    val progress = live?.progress
                                        ?: yt?.takeIf { it.phase != com.gtarayici.browser.youtube.YouTubePhase.QUEUED && it.phase != com.gtarayici.browser.youtube.YouTubePhase.REFRESHING }?.shownFraction
                                        ?: download.progress?.let { it / 100f }
                                    if (progress != null) {
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                        )
                                    } else {
                                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                                    }
                                }
                            }
                        },
                        trailing = {
                            Row {
                                val owned = queue.owns(download.id)
                                val youtube = com.gtarayici.browser.youtube.YouTubeDownloads.owns(download.id)
                                when {
                                    youtube && download.status == DownloadState.Status.FAILED -> IconButton(onClick = {
                                        // Aynı kalitede, güncel adreslerle yeniden başlar; eski (kaydı olmayan) indirmelerde sayfa açılmalı.
                                        if (com.gtarayici.browser.youtube.YouTubeDownloads.canRetry(context, download.id)) {
                                            com.gtarayici.browser.youtube.YouTubeDownloads.retry(context, download.id)
                                        } else {
                                            components.messenger.info(UiText.res(R.string.downloads_youtube_retry))
                                        }
                                    }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.dm_retry)) }
                                    owned && (download.status == DownloadState.Status.DOWNLOADING || waiting != null) -> IconButton(onClick = { queue.pause(download.id) }) {
                                        Icon(Icons.Rounded.Pause, stringResource(R.string.dm_pause))
                                    }
                                    owned && download.status == DownloadState.Status.PAUSED -> IconButton(onClick = { queue.resume(download.id) }) {
                                        Icon(Icons.Rounded.PlayArrow, stringResource(R.string.dm_resume))
                                    }
                                    // Açılışta yarım kalan indirme kendiliğinden sürecekken düğme ikinci bir kopya başlatmasın.
                                    download.status == DownloadState.Status.FAILED && !restored -> Unit
                                    download.status == DownloadState.Status.FAILED || download.status == DownloadState.Status.CANCELLED ->
                                        IconButton(onClick = { queue.retryFromState(download) }) {
                                            Icon(Icons.Rounded.Refresh, stringResource(R.string.dm_retry))
                                        }
                                }
                                IconButton(onClick = remove) {
                                    Icon(
                                        if (done) Icons.Rounded.Delete else Icons.Rounded.Close,
                                        stringResource(
                                            when {
                                                done -> R.string.action_delete
                                                active -> R.string.dm_cancel
                                                else -> R.string.download_remove_from_list
                                            },
                                        ),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.combinedClickable(onLongClick = { menuFor = download.id }, onClick = open),
                    )
                    DropdownMenu(expanded = menuFor == download.id, onDismissRequest = { menuFor = null }) {
                        if (done) MenuEntry(R.string.action_open, Icons.AutoMirrored.Rounded.OpenInNew) { menuFor = null; open() }
                        if (done && vaultId == null) {
                            MenuEntry(R.string.action_share, Icons.Rounded.Share) {
                                menuFor = null
                                if (!shareDownload(context, download)) components.messenger.warning(UiText.res(R.string.download_open_failed))
                            }
                        }
                        if (download.url.startsWith("http")) {
                            MenuEntry(R.string.menu_copy_link, Icons.Rounded.ContentCopy) {
                                menuFor = null
                                context.getSystemService(android.content.ClipboardManager::class.java)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("", download.url))
                                components.messenger.copied(UiText.res(R.string.link_copied))
                            }
                        }
                        MenuEntry(
                            when {
                                done -> R.string.action_delete
                                active -> R.string.dm_cancel
                                else -> R.string.download_remove_from_list
                            },
                            if (done) Icons.Rounded.Delete else Icons.Rounded.Close,
                        ) { menuFor = null; remove() }
                    }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun downloadStatusText(download: DownloadState, remainingMs: Long? = null, waiting: WaitReason? = null, live: DownloadTask? = null): String {
    val context = LocalContext.current
    val total = download.contentLength
    val size = when {
        total == null -> null
        download.status == DownloadState.Status.DOWNLOADING || download.status == DownloadState.Status.PAUSED -> stringResource(
            R.string.progress_bytes,
            Formatter.formatShortFileSize(context, download.currentBytesCopied),
            Formatter.formatShortFileSize(context, total),
        )
        else -> Formatter.formatShortFileSize(context, total)
    }
    val left = remainingMs?.let { com.gtarayici.browser.ui.feedback.ProgressEstimator.remainingText(it).resolve(context) }
    val status = when {
        waiting == WaitReason.WIFI -> stringResource(R.string.dlx_waiting_wifi)
        waiting == WaitReason.RETRY -> stringResource(R.string.dlx_waiting_retry)
        waiting == WaitReason.NETWORK -> stringResource(R.string.dlx_waiting_network)
        live?.stalled == true -> stringResource(R.string.dm_stalled)
        else -> null
    } ?: when (download.status) {
        DownloadState.Status.COMPLETED -> stringResource(R.string.download_completed)
        DownloadState.Status.FAILED -> stringResource(R.string.download_failed)
        DownloadState.Status.CANCELLED -> stringResource(R.string.download_cancelled)
        DownloadState.Status.PAUSED -> stringResource(R.string.download_paused)
        else -> stringResource(R.string.download_in_progress)
    }
    val running = download.status == DownloadState.Status.DOWNLOADING && waiting == null
    return listOfNotNull(
        status,
        size,
        live?.speed?.takeIf { it > 0 }?.let { stringResource(R.string.dm_speed, Formatter.formatShortFileSize(context, it)) },
        left,
        live?.connections?.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.dm_connections, it, it) },
        // Sürerken yer hız ve süreye kalır; site bitince görünür.
        UrlInput.host(download.url).ifBlank { null }.takeIf { !running },
    ).joinToString(" · ")
}

/** Süren YouTube indirmesi: "İndiriliyor · 120 MB / 700 MB · 2,1 MB/sn · yaklaşık 4 dk kaldı · 8 bağlantı". */
@Composable
private fun youtubeStatusText(live: com.gtarayici.browser.youtube.YouTubeLive, url: String): String {
    val context = LocalContext.current
    val phase = live.phase
    val downloading = phase == com.gtarayici.browser.youtube.YouTubePhase.DOWNLOADING
    return listOfNotNull(
        stringResource(com.gtarayici.browser.youtube.YouTubeDownloadService.phaseText(phase)),
        live.totalBytes.takeIf { it > 0 && downloading }?.let {
            stringResource(R.string.progress_bytes, Formatter.formatShortFileSize(context, live.doneBytes), Formatter.formatShortFileSize(context, it))
        },
        // Birleştirme ve İndirilenler'e kopyalama kendi yüzdesini gösterir.
        live.stepFraction?.let { "%${(it * 100).toInt()}" },
        live.speed.takeIf { it > 0 && downloading }?.let { stringResource(R.string.dm_speed, Formatter.formatShortFileSize(context, it)) },
        live.remainingMs?.takeIf { downloading }?.let { com.gtarayici.browser.ui.feedback.ProgressEstimator.remainingText(it).resolve(context) },
        live.connections.takeIf { it > 1 && downloading }?.let { pluralStringResource(R.plurals.dm_connections, it, it) },
        UrlInput.host(url).ifBlank { null }.takeIf { !downloading },
    ).joinToString(" · ")
}

@Composable
private fun MenuEntry(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

/** İndirilen dosyayı sistemin paylaşma penceresiyle paylaşır; dosya yoksa false. */
private fun shareDownload(context: android.content.Context, download: DownloadState): Boolean {
    val uri = DownloadedFiles.uri(context, download.fileName, download.directoryPath)?.takeIf { it.scheme == "content" } ?: return false
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType(download.contentType ?: "*/*")
        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return runCatching { context.startActivity(android.content.Intent.createChooser(send, null)) }.isSuccess
}

/** Dosya türünün simgesi. */
private fun typeIcon(name: String, mime: String?): androidx.compose.ui.graphics.vector.ImageVector {
    val r = androidx.compose.material.icons.Icons.Rounded
    return when (com.gtarayici.browser.viewer.FileKind.of(name, mime)) {
        com.gtarayici.browser.viewer.FileKind.IMAGE -> r.Image
        com.gtarayici.browser.viewer.FileKind.VIDEO -> r.Movie
        com.gtarayici.browser.viewer.FileKind.AUDIO -> r.Audiotrack
        com.gtarayici.browser.viewer.FileKind.PDF -> r.PictureAsPdf
        com.gtarayici.browser.viewer.FileKind.EPUB, com.gtarayici.browser.viewer.FileKind.FB2, com.gtarayici.browser.viewer.FileKind.COMIC -> r.MenuBook
        com.gtarayici.browser.viewer.FileKind.SHEET -> r.TableChart
        com.gtarayici.browser.viewer.FileKind.SLIDES -> r.Slideshow
        com.gtarayici.browser.viewer.FileKind.WORD, com.gtarayici.browser.viewer.FileKind.TEXT -> r.Description
        com.gtarayici.browser.viewer.FileKind.OTHER -> when {
            name.endsWith(".apk", true) -> r.Android
            Regex("""\.(zip|rar|7z|tar|gz)$""", RegexOption.IGNORE_CASE).containsMatchIn(name) -> r.FolderZip
            else -> androidx.compose.material.icons.Icons.AutoMirrored.Rounded.InsertDriveFile
        }
    }
}

/** Gizli indirmeler ekranında: "Gizli indirmeleri şifrele" anahtarı. */
@Composable
private fun EncryptRow(on: Boolean, onChange: (Boolean) -> Unit) {
    com.gtarayici.browser.ui.designsystem.SwitchRow(
        stringResource(R.string.settings_encrypt_private_downloads),
        stringResource(R.string.settings_encrypt_private_downloads_summary),
        on,
        Icons.Rounded.EnhancedEncryption,
        com.gtarayici.browser.ui.designsystem.RowIconStyle.Plain,
        onChange,
    )
}

/** İndirmenin kategorisi: kaydedildiği G-Tarayıcı klasöründen, yoksa adından ve türünden. */
private fun DownloadState.category(): DownloadCategory =
    DownloadCategories.fromDirectory(directoryPath) ?: DownloadCategories.of(fileName, contentType)

/** "Tümü · 12  Videolar · 3  Müzik · 2 …": yalnızca içinde indirme olan kategoriler gösterilir. */
@Composable
private fun CategoryChips(downloads: List<DownloadState>, selected: DownloadCategory?, onSelect: (DownloadCategory?) -> Unit) {
    val counts = downloads.groupingBy { it.category() }.eachCount()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("${stringResource(R.string.dlx_all)} · ${downloads.size}") })
        DownloadCategory.entries.forEach { category ->
            val count = counts[category] ?: 0
            if (count > 0 || selected == category) {
                AppChip(
                    selected = selected == category,
                    onClick = { onSelect(if (selected == category) null else category) },
                    label = { Text("${stringResource(category.label())} · $count") },
                )
            }
        }
    }
}

internal fun DownloadCategory.label(): Int = when (this) {
    DownloadCategory.VIDEO -> R.string.dlx_cat_video
    DownloadCategory.MUSIC -> R.string.dlx_cat_music
    DownloadCategory.DOCUMENT -> R.string.dlx_cat_document
    DownloadCategory.IMAGE -> R.string.dlx_cat_image
    DownloadCategory.ARCHIVE -> R.string.dlx_cat_archive
    DownloadCategory.APP -> R.string.dlx_cat_app
    DownloadCategory.OTHER -> R.string.dlx_cat_other
}

/** Süren (henüz bitmemiş) indirme mi? */
private fun DownloadState.Status.isActive(): Boolean =
    this == DownloadState.Status.DOWNLOADING || this == DownloadState.Status.PAUSED || this == DownloadState.Status.INITIATED
