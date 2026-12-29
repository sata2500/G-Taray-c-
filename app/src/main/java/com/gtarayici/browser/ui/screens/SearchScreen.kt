package com.gtarayici.browser.ui.screens

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.ContentPaste
import com.gtarayici.browser.ui.designsystem.AppChip
import com.gtarayici.browser.ui.designsystem.RowIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.runtime.collectAsState
import com.gtarayici.browser.search.SearchShortcuts
import com.gtarayici.browser.search.SearchSuggestions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.glass
import com.gtarayici.browser.ui.designsystem.glassColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.search.SearchEngine
import com.gtarayici.browser.search.HistoryIndex
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.search.UrlInput
import kotlinx.coroutines.delay
import mozilla.components.support.ktx.util.URLStringUtils

/** Öneri satırı: dokununca adres açılır ya da ([tabId] varsa) o sekmeye geçilir; [fill] metni giriş alanına koyar. */
private data class Suggestion(
    val icon: ImageVector,
    val title: String,
    val subtitle: String?,
    val target: String,
    val tabId: String? = null,
    val fill: String? = null,
    /** Panodaki bağlantı: içeriği ancak dokununca okunur (Android okumayı kullanıcıya bildirir). */
    val clipboard: Boolean = false,
)

/** Panoda bağlantı var mı? İçerik okunmaz; Android'in metin sınıflandırmasına bakılır (Android 12+). */
private fun clipboardHasLink(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    return runCatching {
        val description = context.getSystemService(ClipboardManager::class.java).primaryClipDescription ?: return false
        description.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
            description.getConfidenceScore(TextClassifier.TYPE_URL) > 0.6f
    }.getOrDefault(false)
}

/** Panodaki ilk web adresi. */
private fun clipboardLink(context: Context): String? = runCatching {
    context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}.getOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull { URLStringUtils.isURLLike(it) }

/** Bir şey yazılmadan gösterilenler; liste aşağıdan yukarı dizildiği için ilk öğe giriş alanına en yakın olandır. */
private fun startSuggestions(
    history: List<com.gtarayici.browser.data.HistoryEntry>,
    hidden: Set<String>,
    currentUrl: String,
    engine: SearchEngine,
): List<Suggestion> {
    val sites = topSites(history, hidden, limit = 4).map {
        Suggestion(Icons.Rounded.Language, it.title, UrlInput.displayUrl(it.url), it.url)
    }
    val searches = history.asSequence().mapNotNull { SearchEngine.queryOf(it.url) }
        .distinctBy { it.lowercase() }.take(4)
        .map { Suggestion(Icons.Rounded.Search, it, null, engine.searchUrl(it), fill = it) }
    val pages = history.asSequence()
        .filter { it.url.startsWith("http") && it.url != currentUrl && SearchEngine.queryOf(it.url) == null && hostOf(it.url) !in hidden }
        .filter { page -> sites.none { it.target == page.url } }
        .take(5)
        .map { Suggestion(Icons.Rounded.History, it.title.ifBlank { it.url }, UrlInput.displayUrl(it.url), it.url) }
    return sites + searches + pages
}

/** Yazılanın ardına tamamlamayı soluk harflerle çizer; giriş alanındaki metin değişmez. */
private class CompletionTransformation(private val suffix: String, private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (suffix.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val typed = text.length
        val shown = buildAnnotatedString {
            append(text)
            withStyle(SpanStyle(color = color)) { append(suffix) }
        }
        return TransformedText(
            shown,
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = offset
                override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(typed)
            },
        )
    }
}

/**
 * Adres/arama giriş ekranı. Giriş alanı başparmağa yakın olsun diye altta durur;
 * öneriler (yer imleri ve geçmiş) hemen üstünde listelenir.
 */
@Composable
fun SearchScreen(
    initialUrl: String,
    private: Boolean,
    engine: SearchEngine,
    onSubmit: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    onScanQr: () -> Unit = {},
    /** Açık sekmeler (aynı profil ve aynı gizlilik): "Sekmeye geç" önerileri için. */
    openTabs: List<mozilla.components.browser.state.state.TabSessionState> = emptyList(),
    currentTabId: String? = null,
    onSwitchTab: (String) -> Unit = {},
    /** Ana sayfada gizlenen siteler burada da önerilmez. */
    hiddenSites: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val db = context.components.database
    val profileId = context.components.profiles.activeProfile.id
    var value by remember {
        mutableStateOf(TextFieldValue(initialUrl, selection = TextRange(0, initialUrl.length)))
    }
    var suggestions by remember { mutableStateOf(emptyList<Suggestion>()) }
    val remoteEnabled by context.components.settings.searchSuggestions.collectAsState()
    val client = context.components.client
    val switchLabel = stringResource(R.string.search_switch_to_tab)
    val resources = androidx.compose.ui.platform.LocalResources.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // Geçmiş ve yer imleri ekran açılınca bir kez okunup arka planda dizine alınır; her harfte yeniden okunmaz.
    var index by remember(profileId, private) { mutableStateOf(if (private) HistoryIndex.EMPTY else null) }
    LaunchedEffect(profileId, private) {
        if (private) return@LaunchedEffect
        index = withContext(Dispatchers.Default) {
            HistoryIndex.build(db.history().candidates(profileId), db.bookmarks().list(profileId), System.currentTimeMillis())
        }
    }
    // Yazarken sitenin adı soluk harflerle tamamlanır; metnin kendisi değişmediği için klavyeyle çakışmaz.
    // Silme tuşu önce tamamlamayı kaldırır ("you" yazıp aramak isteyen için), yeni harf geri getirir.
    var completing by remember { mutableStateOf(false) }
    val completion = remember(value.text, value.selection, completing, index) {
        index?.takeIf { completing && value.selection.collapsed && value.selection.end == value.text.length }?.complete(value.text)
    }

    LaunchedEffect(value.text, index) {
        val query = value.text.trim()
        if (query.isEmpty() || query == initialUrl) {
            // Henüz bir şey yazılmadı: sık ziyaret edilenler, son aramalar ve son sayfalar (gizli modda gösterilmez).
            val clipboard = if (clipboardHasLink(context)) {
                listOf(
                    Suggestion(
                        Icons.Rounded.ContentPaste,
                        resources.getString(R.string.search_clipboard_link),
                        resources.getString(R.string.search_clipboard_link_summary),
                        target = "",
                        clipboard = true,
                    ),
                )
            } else {
                emptyList()
            }
            suggestions = clipboard + if (private) {
                emptyList()
            } else {
                val recent = db.history().recent(profileId, 500).first()
                withContext(Dispatchers.Default) { startSuggestions(recent, hiddenSites, initialUrl, engine) }
            }
            return@LaunchedEffect
        }
        delay(120)
        val list = mutableListOf<Suggestion>()
        val shortcut = SearchShortcuts.resolve(query)
        if (shortcut != null) {
            val (site, text) = shortcut
            list += Suggestion(Icons.Rounded.Search, text, resources.getString(R.string.search_on_site, site.title), site.url(text))
        }
        if (!query.contains(' ') && URLStringUtils.isURLLike(query)) {
            list += Suggestion(Icons.Rounded.Language, query, null, UrlInput.toLoadableUrl(query, engine))
        }
        if (shortcut == null) list += Suggestion(Icons.Rounded.Search, query, engine.title, engine.searchUrl(query))
        openTabs.asSequence()
            .filter { it.id != currentTabId && TextMatch.matches(query, it.content.title, it.content.url) }
            .distinctBy { it.content.url }
            .take(3)
            .forEach { tab ->
                list += Suggestion(
                    Icons.Rounded.Tab,
                    tab.content.title.ifBlank { UrlInput.displayUrl(tab.content.url) },
                    "$switchLabel · ${UrlInput.displayUrl(tab.content.url)}",
                    tab.content.url,
                    tabId = tab.id,
                )
            }
        if (!private) {
            val hits = index?.let { withContext(Dispatchers.Default) { it.search(query, limit = 8) } }.orEmpty()
            hits.filter { hit -> list.none { it.target == hit.url } }.forEach { hit ->
                val icon = if (hit.bookmark) Icons.Rounded.Bookmark else Icons.Rounded.History
                list += Suggestion(icon, hit.title.ifBlank { hit.url }, UrlInput.displayUrl(hit.url), hit.url)
            }
        }
        suggestions = list
        // Arama motorunun önerileri ağdan gelir; yerel öneriler beklemeden gösterilir, bunlar sonra eklenir.
        if (!private && remoteEnabled && shortcut == null && query.length >= 2 && !query.contains("://")) {
            delay(150)
            val remote = withContext(Dispatchers.IO) { SearchSuggestions.fetch(client, engine, query) }
            if (remote.isNotEmpty()) {
                val searchIndex = list.indexOfFirst { it.target == engine.searchUrl(query) }.coerceAtLeast(0)
                val extra = remote.map { Suggestion(Icons.Rounded.Search, it, null, engine.searchUrl(it), fill = it) }
                suggestions = list.toMutableList().apply { addAll(searchIndex + 1, extra) }
            }
        }
    }

    val ghost = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val onBackdrop = com.gtarayici.browser.ui.designsystem.LocalBackdropBehind.current
    Surface(Modifier.fillMaxSize(), color = if (onBackdrop) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
                items(suggestions) { s ->
                    ListRow(
                        leading = { RowIcon(s.icon) },
                        headline = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = s.subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        trailing = s.fill?.let { text ->
                            {
                                IconButton(onClick = {
                                    val filled = "$text "
                                    value = TextFieldValue(filled, selection = TextRange(filled.length))
                                }) {
                                    Icon(Icons.Rounded.NorthWest, stringResource(R.string.search_fill))
                                }
                            }
                        },
                        modifier = Modifier.clickable {
                            when {
                                s.clipboard -> clipboardLink(context)?.let { onOpenUrl(UrlInput.toLoadableUrl(it, engine)) }
                                s.tabId != null -> onSwitchTab(s.tabId)
                                else -> onOpenUrl(s.target)
                            }
                        },
                    )
                }
            }
            // Henüz bir şey yazılmadıysa: dokununca "yt " gibi kısayolu yazıp o sitede aratan çipler.
            if (value.text.isBlank() || value.text == initialUrl) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchShortcuts.QUICK.forEach { shortcut ->
                        AppChip(
                            selected = false,
                            onClick = {
                                val filled = shortcut.keyword + " "
                                value = TextFieldValue(filled, selection = TextRange(filled.length))
                                focusRequester.requestFocus()
                            },
                            label = { Text(shortcut.title) },
                            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(16.dp)) },
                        )
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .glass(AppShape.full, glassColors(GlassLevel.Dense), elevation = 4.dp)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back))
                }
                TextField(
                    value = value,
                    onValueChange = { new ->
                        when {
                            new.text == value.text -> value = new
                            // Tamamlama görünürken silme tuşu harf silmez, yalnızca tamamlamayı kaldırır.
                            completion != null && new.text == value.text.dropLast(1) -> completing = false
                            else -> {
                                completing = new.text.length > value.text.length || value.selection.length > 0 && new.text.isNotEmpty()
                                value = new
                            }
                        }
                    },
                    singleLine = true,
                    visualTransformation = remember(completion, ghost) { CompletionTransformation(completion?.suffix.orEmpty(), ghost) },
                    placeholder = {
                        Text(stringResource(if (private) R.string.private_search_hint else R.string.search_hint))
                    },
                    trailingIcon = {
                        if (value.text.isNotEmpty()) {
                            IconButton(onClick = { value = TextFieldValue("") }) {
                                Icon(Icons.Rounded.Close, stringResource(R.string.action_clear))
                            }
                        } else {
                            IconButton(onClick = onScanQr) {
                                Icon(Icons.Rounded.QrCodeScanner, stringResource(R.string.menu_scan_qr))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(onGo = {
                        val text = value.text
                        if (text.isBlank()) return@KeyboardActions
                        completion?.let { return@KeyboardActions onOpenUrl(it.url) }
                        // "yt kedi" gibi kısayollar doğrudan o sitede arar.
                        SearchShortcuts.resolve(text)?.let { (site, query) -> onOpenUrl(site.url(query)) } ?: onSubmit(text)
                    }),
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                )
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}
