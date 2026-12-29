package com.gtarayici.browser.ui.components

import android.text.format.DateUtils
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import com.gtarayici.browser.ui.designsystem.AppChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.downloads.manager.DownloadNames
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.youtube.BatchQuality
import com.gtarayici.browser.youtube.Playlist
import com.gtarayici.browser.youtube.YouTubeDownloader
import mozilla.components.browser.state.selector.selectedTab

/**
 * Oynatma listesini toplu indirme penceresi (YouTube, YouTube Müzik, SoundCloud, Bandcamp, PeerTube). Liste okunurken
 * öğeler gelmeye başlar; biçim seçilir (yalnız ses ya da bir video kalitesi), istenen öğeler işaretlenir ve hepsi
 * sıraya alınır. Dosyalar istenirse listenin adını taşıyan bir klasöre kaydedilir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistSheet(url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val components = context.components
    val private = remember { components.store.state.selectedTab?.content?.private == true }
    var playlist by remember { mutableStateOf<Playlist?>(null) }
    var error by remember { mutableStateOf(false) }
    // Varsayılan olarak hepsi seçili; işareti kaldırılanlar tutulur (liste gelmeye devam ederken yeni öğeler seçili gelir).
    val unchecked = remember { mutableStateListOf<String>() }
    val audioService = remember(url) { Regex("""music\.youtube|soundcloud|bandcamp""").containsMatchIn(url) }
    val audioOnlyService = remember(url) { Regex("""soundcloud|bandcamp""").containsMatchIn(url) }
    var quality by remember { mutableStateOf(if (audioService) BatchQuality.AUDIO else BatchQuality.P720) }
    var separateFolder by remember { mutableStateOf(true) }

    LaunchedEffect(url) {
        components.youtube.fetchPlaylist(url, private) { page ->
            playlist = page
        }.onSuccess { playlist = it }.onFailure {
            if (playlist == null) error = true
            com.gtarayici.browser.diagnostics.Diagnostics.log("oynatma listesi okunamadı: ${it.javaClass.simpleName}", "video")
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                stringResource(R.string.pl_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            val current = playlist
            Text(
                current?.name?.ifBlank { null } ?: "…",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (current == null || !current.complete) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    listOfNotNull(
                        current?.uploader,
                        when {
                            current == null -> stringResource(R.string.pl_loading, 0)
                            !current.complete -> stringResource(R.string.pl_loading, current.items.size)
                            current.items.size >= YouTubeDownloader.MAX_PLAYLIST_ITEMS -> stringResource(R.string.pl_limit, current.items.size)
                            else -> stringResource(R.string.pl_items, current.items.size)
                        },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (error) {
                Text(
                    stringResource(R.string.pl_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(24.dp),
                )
                return@Column
            }

            // Biçim
            Text(
                stringResource(R.string.pl_quality),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val choices = if (audioOnlyService) listOf(BatchQuality.AUDIO) else BatchQuality.entries
                choices.forEach { q ->
                    AppChip(
                        selected = quality == q,
                        onClick = { quality = q },
                        label = {
                            Text(
                                when (q) {
                                    BatchQuality.AUDIO -> stringResource(R.string.pl_audio)
                                    BatchQuality.BEST -> stringResource(R.string.pl_best)
                                    else -> "${q.maxHeight}p"
                                },
                            )
                        },
                    )
                }
            }

            // Klasör
            val folderName = current?.name?.let { DownloadNames.sanitize(it) }?.ifBlank { null }
            if (folderName != null) {
                Row(
                    Modifier.fillMaxWidth().clickable { separateFolder = !separateFolder }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(stringResource(R.string.pl_folder), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.pl_folder_summary, folderName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(checked = separateFolder, onCheckedChange = { separateFolder = it }, modifier = Modifier.padding(start = 12.dp))
                }
            }

            HorizontalDivider(Modifier.padding(top = 4.dp))
            val items = current?.items.orEmpty()
            val chosen = items.filter { it.url !in unchecked }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { unchecked.clear() }) { Text(stringResource(R.string.pl_select_all)) }
                TextButton(onClick = { unchecked.clear(); unchecked.addAll(items.map { it.url }) }) { Text(stringResource(R.string.pl_select_none)) }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                itemsIndexed(items, key = { _, item -> item.url }) { index, item ->
                    val checked = item.url !in unchecked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(checked, role = Role.Checkbox) { if (it) unchecked.remove(item.url) else unchecked.add(item.url) }
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(14.dp))
                        Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(28.dp),
                        )
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(
                                    item.uploader,
                                    item.durationSeconds.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it) },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Button(
                enabled = chosen.isNotEmpty(),
                onClick = {
                    val name = current?.name?.ifBlank { null } ?: resources.getString(R.string.pl_title)
                    components.youtube.startBatch(
                        chosen,
                        quality,
                        folder = folderName.takeIf { separateFolder },
                        batch = name,
                        private = private,
                    )
                    components.messenger.success(UiText.res(R.string.pl_started, chosen.size))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.pl_download, chosen.size))
            }
        }
    }
}
