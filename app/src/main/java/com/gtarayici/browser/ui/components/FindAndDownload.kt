package com.gtarayici.browser.ui.components

import androidx.compose.material.icons.rounded.PlaylistPlay
import com.gtarayici.browser.ui.feedback.UiText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.gtarayici.browser.ui.designsystem.ListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.youtube.YouTubeVideo
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.selector.selectedTab

/** Sayfada metin arama çubuğu. */
@Composable
fun FindInPageBar(tabId: String? = null, onClose: () -> Unit) {
    val components = LocalContext.current.components
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val results by components.store.observe { state ->
        (tabId?.let(state::findTabOrCustomTab) ?: state.selectedTab)?.content?.findResults?.lastOrNull()?.let { it.activeMatchOrdinal + 1 to it.numberOfMatches }
    }
    val session = { (tabId?.let { components.store.state.findTabOrCustomTab(it) } ?: components.store.state.selectedTab)?.engineState?.engineSession }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Her harfte ayrı arama başlatılınca eski aramanın sonucu yenisinin üstüne yazılıp yanlış sayı gösterebiliyordu.
    LaunchedEffect(query) {
        if (query.isEmpty()) {
            session()?.clearFindMatches()
        } else {
            kotlinx.coroutines.delay(200)
            session()?.findAll(query)
        }
    }

    com.gtarayici.browser.ui.designsystem.FloatingBar {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.find_hint)) },
                suffix = { results?.let { (current, total) -> if (query.isNotEmpty()) Text("$current/$total") } },
                keyboardOptions = com.gtarayici.browser.ui.designsystem.Keyboards.search,
                keyboardActions = KeyboardActions(onSearch = { session()?.findNext(true) }),
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            IconButton(onClick = { session()?.findNext(false) }) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.find_previous)) }
            IconButton(onClick = { session()?.findNext(true) }) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.find_next)) }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
        }
    }
}

/** YouTube videosu için biçim/kalite seçme sayfası. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeDownloadSheet(
    pageUrl: String,
    onPlaylist: (String) -> Unit = {},
    /** Yüklü web uygulamasında açıldıysa onun oturumu; tarayıcıda seçili sekme. */
    tabId: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val private = context.components.store.state.let { state -> tabId?.let(state::findTabOrCustomTab) ?: state.selectedTab }?.content?.private == true
    val downloader = context.components.youtube
    var video by remember { mutableStateOf<YouTubeVideo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pageUrl) {
        downloader.fetch(pageUrl, private).onSuccess { video = it }.onFailure {
            error = com.gtarayici.browser.ui.feedback.HumanErrors.detail(it)
            com.gtarayici.browser.diagnostics.Diagnostics.log("video bilgisi alınamadı: $error", "video")
            // YouTube değiştiğinde çözümleyici bozulur; düzeltme yeni sürümle gelir. Varsa güncelleme hemen önerilir.
            val problem = com.gtarayici.browser.ui.feedback.HumanErrors.classify(com.gtarayici.browser.ui.feedback.ErrorArea.VideoInfo, error)
            if (problem == com.gtarayici.browser.ui.feedback.Problem.VideoExtraction || problem == com.gtarayici.browser.ui.feedback.Problem.Unknown) {
                context.components.updater.check(userInitiated = false)
            }
        }
    }

    // Tek "Geri" basışı pencereyi kapatsın (yarı açık ara durum yok).
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
            Text(
                video?.title ?: stringResource(R.string.yt_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            // Video bir oynatma listesinden açıldıysa: listenin tamamını indirme yolu.
            com.gtarayici.browser.youtube.YouTubeDownloader.playlistUrl(pageUrl)?.let { list ->
                androidx.compose.material3.Surface(
                    onClick = { onPlaylist(list) },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    androidx.compose.foundation.layout.Row(Modifier.padding(16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Icon(androidx.compose.material.icons.Icons.Rounded.PlaylistPlay, null)
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.pl_from_video), style = MaterialTheme.typography.labelMedium)
                            Text(stringResource(R.string.pl_from_video_action), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
            // YouTube'un adresleri çözülemezse (akış yöntemi değişti, doğrulama istendi) oynatıcıdan kayıt yine çalışır.
            (tabId ?: context.components.store.state.selectedTab?.id)?.let { id -> RecordFromPlayerCard(id, onStarted = onDismiss) }
            val current = video
            when {
                error != null -> com.gtarayici.browser.ui.designsystem.ErrorNotice(
                    message = com.gtarayici.browser.ui.feedback.HumanErrors.message(
                        com.gtarayici.browser.ui.feedback.ErrorArea.VideoInfo,
                        error,
                    ),
                    detail = error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                current == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.yt_loading), modifier = Modifier.padding(top = 12.dp))
                    }
                }
                else -> {
                    current.options.forEach { option ->
                        ListRow(
                            leading = { Icon(if (option.videoUrl != null) Icons.Rounded.Movie else Icons.Rounded.AudioFile, null) },
                            headline = { Text(option.label) },
                            supporting = { Text(option.detail) },
                            modifier = Modifier.clickable {
                                downloader.start(
                                    current,
                                    option,
                                    pageUrl = pageUrl,
                                    private = private,
                                )
                                context.components.messenger.info(UiText.res(R.string.yt_started))
                                onDismiss()
                            },
                        )
                    }
                    Text(
                        stringResource(R.string.yt_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
