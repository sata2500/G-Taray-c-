package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import com.gtarayici.browser.components
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.data.HistoryEntry
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.StatusChip
import com.gtarayici.browser.ui.designsystem.Tile
import com.gtarayici.browser.ui.designsystem.TileGrid
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.gtarayici.browser.ui.designsystem.GlassBackdrop
import com.gtarayici.browser.ui.designsystem.GlassLevel
import com.gtarayici.browser.ui.designsystem.glass
import com.gtarayici.browser.ui.designsystem.glassColors

/** Ana sayfada gösterilen site kısayolu (sık ziyaret edilen veya yer imi). */
data class HomeSite(val url: String, val title: String)

/**
 * Geçmişten en sık ziyaret edilen siteleri (alan adına göre) çıkarır.
 * Her site için ana sayfası açılır; gizlenen alan adları atlanır.
 */
fun topSites(
    history: List<HistoryEntry>,
    hidden: Set<String>,
    limit: Int = 8,
    failed: Set<String> = emptySet(),
): List<HomeSite> =
    history
        // Hata sayfası gösterilen (açılamayan) adresler sık ziyaret edilen sayılmaz.
        .filter { it.url.startsWith("http") && it.url !in failed }
        .groupBy { hostOf(it.url) }
        .filterKeys { it.isNotBlank() && it !in hidden }
        .map { (host, entries) ->
            val latest = entries.maxBy { it.lastVisited }
            val root = entries.firstOrNull { it.url.trimEnd('/').count { c -> c == '/' } <= 2 }
            val scheme = if (latest.url.startsWith("https")) "https" else "http"
            Triple(
                HomeSite(root?.url ?: "$scheme://${latest.url.substringAfter("://").substringBefore('/')}/", siteTitle(host)),
                entries.sumOf { it.visitCount },
                latest.lastVisited,
            )
        }
        .filter { it.second >= 2 }
        .sortedWith(compareByDescending<Triple<HomeSite, Int, Long>> { it.second }.thenByDescending { it.third })
        .take(limit)
        .map { it.first }
        .let(::disambiguate)

/**
 * Aynı kısa adı alan siteleri ayırt eder: tr.wikipedia.org ve en.wikipedia.org "Wikipedia (tr)" ve
 * "Wikipedia (en)" olur.
 */
private fun disambiguate(sites: List<HomeSite>): List<HomeSite> {
    val duplicates = sites.groupingBy { it.title }.eachCount().filterValues { it > 1 }.keys
    if (duplicates.isEmpty()) return sites
    return sites.map { site ->
        if (site.title !in duplicates) return@map site
        val host = hostOf(site.url).removePrefix("m.")
        val label = host.split('.').takeIf { it.size > 2 }?.first() ?: host
        site.copy(title = "${site.title} ($label)")
    }
}

/** Alan adı ("www." olmadan); [UrlInput.host] ile aynı sonucu verir. */
internal fun hostOf(url: String): String =
    runCatching { java.net.URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

/** "m.youtube.com" → "Youtube" gibi kısa, okunur bir ad. */
internal fun siteTitle(host: String): String {
    // IP adresi kısaltılmaz ("127.0.0.1" → "0" oluyordu).
    if (host.startsWith("[") || host.all { it.isDigit() || it == '.' }) return host
    val parts = host.removePrefix("m.").split('.')
    // "hurriyet.com.tr", "bbc.co.uk" gibi iki parçalı ülke uzantılarında ad bir önceki parçadadır (önceden "Com" çıkıyordu).
    val secondLevel = parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL_LABELS
    val name = when {
        secondLevel -> parts[parts.size - 3]
        parts.size >= 2 -> parts[parts.size - 2]
        else -> parts.first()
    }
    // "bbc", "ntv", "trt" kısaltmadır.
    if (name.length in 2..4 && name.all { it in 'a'..'z' && it !in "aeiou" }) return name.uppercase(java.util.Locale.ROOT)
    return name.replaceFirstChar { it.titlecase() }
}

/** Ülke uzantılarının altındaki genel ikinci düzey adlar (com.tr, org.tr, gov.tr, co.uk, com.br…). */
private val SECOND_LEVEL_LABELS = setOf(
    "com", "org", "net", "gov", "edu", "co", "ac", "k12", "bel", "gen", "av", "web", "biz", "info", "tv", "pol", "tsk", "nom",
)

/**
 * Boş sekmede görünen başlangıç sayfası: tarih ve selamlama, hava durumu, büyük arama kutusu, sık ziyaret edilen
 * siteler, yer imleri, yarım kalan kitaplar ve altta sonsuz kaydırılan haber akışı. Tümü tek bir tembel listedir:
 * akış uzadıkça yalnızca ekrandaki kartlar çizilir.
 */
@Composable
fun HomeScreen(
    private: Boolean,
    frequent: List<HomeSite>,
    bookmarks: List<HomeSite>,
    onSearchClick: () -> Unit,
    onScanQr: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onHideFrequent: (HomeSite) -> Unit,
    onRemoveBookmark: (HomeSite) -> Unit,
    onProtectionClick: () -> Unit = {},
    /** Kitaplıkta yarım kalan bir kitabı açar. */
    onOpenBook: (com.gtarayici.browser.library.Book) -> Unit = {},
    /** Profil ve Google hesabı seçicisini açar. */
    onProfileClick: () -> Unit = {},
    /** Sesli aramada söylenen metin (adres ya da arama). */
    onVoiceQuery: (String) -> Unit = {},
    /** Sayfanın altında yüzen adres çubuğunun yüksekliği: içerik çubuğun altında kalmasın. */
    bottomInset: Dp = 0.dp,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val feed = context.components.feed
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val feedUi = rememberFeedUi(list)
    var feedSettings by remember { mutableStateOf(false) }
    // Surface içerik rengini (onSurface) de sağlar: renk belirtilmeyen metinler koyu temada siyah kalmaz.
    Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
        GlassBackdrop(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.lazy.LazyColumn(
                    state = list,
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = Spacing.screen,
                        end = Spacing.screen,
                        bottom = Spacing.xl + bottomInset,
                    ),
                ) {
                    item(key = "header") {
                        Column {
                            Spacer(Modifier.height(if (frequent.isEmpty() && bookmarks.isEmpty()) 64.dp else 40.dp))
                            Header(private, onProfileClick)
                            Spacer(Modifier.height(Spacing.lg))
                            SearchBox(private, onSearchClick, onVoiceQuery, onScanQr)
                            Spacer(Modifier.height(Spacing.xl))
                        }
                    }
                    if (private) {
                        item(key = "private") {
                            GlassCard(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(Spacing.lg), verticalAlignment = Alignment.Top) {
                                    Icon(
                                        Icons.Rounded.VisibilityOff,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(Spacing.md))
                                    Text(
                                        stringResource(R.string.home_private_body),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(Spacing.md))
                            GlassCard(Modifier.fillMaxWidth()) { com.gtarayici.browser.ui.components.TorHomeRow() }
                        }
                        return@LazyColumn
                    }
                    item(key = "frequent") {
                        SiteSection(
                            title = stringResource(R.string.home_frequent),
                            sites = frequent,
                            removeLabel = stringResource(R.string.home_hide_site),
                            onOpen = onOpen,
                            onOpenInNewTab = onOpenInNewTab,
                            onRemove = onHideFrequent,
                        )
                    }
                    if (bookmarks.isNotEmpty()) {
                        item(key = "bookmarks") { BookmarkChips(bookmarks, onOpen, onOpenInNewTab, onRemoveBookmark) }
                    }
                    item(key = "reading") { ContinueReading(onOpenBook) }
                    item(key = "protection") {
                        Column(Modifier.fillMaxWidth()) {
                            if (frequent.isEmpty() && bookmarks.isEmpty() && !feedUi.enabled) {
                                Text(
                                    stringResource(R.string.home_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                                )
                                Spacer(Modifier.height(Spacing.lg))
                            }
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                ProtectionChip(onProtectionClick)
                            }
                            Spacer(Modifier.height(Spacing.xl))
                        }
                    }
                    // İsteğe bağlı haber akışı en altta: kısayollar her zaman önce görünür.
                    newsFeed(
                        ui = feedUi,
                        onOpen = onOpen,
                        onOpenInNewTab = onOpenInNewTab,
                        onSettings = { feedSettings = true },
                        onEnable = { feed.setEnabled(true) },
                        onDismissPrompt = { feed.prefs.dismissPrompt() },
                        onRefresh = { feed.refresh(force = true) },
                        onTopic = { feed.select(it) },
                        onOpened = { feed.opened(it) },
                        onHideSource = { feed.hideSource(it) },
                    )
                }
                // Yüzen adres çubuğunun arkası yumuşakça koyulaşır: kaydırılan haber kartları çubuğun altında
                // yazıyla iç içe görünmez.
                if (bottomInset > 0.dp) {
                    val fade = MaterialTheme.colorScheme.surface
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(bottomInset + Spacing.xl)
                            .background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.72f), fade.copy(alpha = 0.92f)),
                                ),
                            ),
                    )
                }
            }
        }
    }
    if (feedSettings) FeedSettingsSheet(onDismiss = { feedSettings = false })
}

/** Üst bölüm: tarih ve selamlama; sağda hava durumu ve profil (Google hesabı bağlıysa fotoğrafı). */
@Composable
private fun Header(private: Boolean, onProfileClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = Spacing.xs)) {
            Text(
                today(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (private) stringResource(R.string.home_private_title) else greeting(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
        }
        if (!private) {
            WeatherChip()
            Spacer(Modifier.width(Spacing.sm))
        }
        val profile by androidx.compose.ui.platform.LocalContext.current.components.profiles.active.collectAsState()
        val glass = glassColors(GlassLevel.OverBackdrop)
        val label = stringResource(R.string.home_profile)
        Box(
            Modifier
                .size(52.dp)
                .glass(CircleShape, glass)
                .clickable(onClickLabel = label, onClick = onProfileClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            ProfileAvatar(profile, 42.dp)
        }
    }
}

/**
 * Hava durumu çipi. Konum izni yoksa "Hava durumu" yazar; dokununca yaklaşık konum izni istenir. Uzun basınca
 * gizlenebilir (akış ayarlarından yeniden açılır).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WeatherChip() {
    val repo = androidx.compose.ui.platform.LocalContext.current.components.weather
    val enabled by repo.enabled.collectAsState()
    if (!enabled) return
    val weather by repo.weather.collectAsState()
    var granted by remember { mutableStateOf(repo.hasPermission()) }
    var menu by remember { mutableStateOf(false) }
    val request = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok
        if (ok) repo.refresh(force = true)
    }
    androidx.compose.runtime.LaunchedEffect(granted) { if (granted) repo.refresh() }
    val haptics = LocalHapticFeedback.current
    val glass = glassColors(GlassLevel.OverBackdrop)
    val current = weather.takeIf { granted }
    Box {
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .glass(CircleShape, glass)
                .combinedClickable(
                    onClick = {
                        if (!granted) request.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION) else repo.refresh(force = true)
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                )
                .padding(start = 12.dp, end = if (current == null && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) 12.dp else 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val kind = current?.let { com.gtarayici.browser.weather.weatherKind(it.code) }
            Icon(
                weatherIcon(kind, current?.day ?: true),
                null,
                tint = weatherTint(kind, current?.day ?: true),
                modifier = Modifier.size(24.dp),
            )
            // Büyük yazıda selamlama sığsın diye çip kısalır: yalnızca simge ya da simge ve sıcaklık.
            val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
            val title = stringResource(R.string.weather_title)
            if (!large || current != null) Spacer(Modifier.width(8.dp))
            if (current == null) {
                if (large) Spacer(Modifier.semantics { contentDescription = title }) else Text(title, style = MaterialTheme.typography.labelLarge)
            } else {
                Column {
                    Text(
                        "${if (current.temperature > 0) "+" else ""}${current.temperature}°C",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!large) Text(
                        stringResource(weatherLabel(kind!!)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.weather_hide)) },
                leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                onClick = { menu = false; repo.setEnabled(false) },
            )
        }
    }
}

private fun weatherIcon(kind: com.gtarayici.browser.weather.WeatherKind?, day: Boolean) = when (kind) {
    null -> Icons.Rounded.WbCloudy
    com.gtarayici.browser.weather.WeatherKind.CLEAR -> if (day) Icons.Rounded.WbSunny else Icons.Rounded.NightsStay
    com.gtarayici.browser.weather.WeatherKind.PARTLY -> if (day) Icons.Rounded.WbCloudy else Icons.Rounded.NightsStay
    com.gtarayici.browser.weather.WeatherKind.CLOUDY, com.gtarayici.browser.weather.WeatherKind.FOG -> Icons.Rounded.Cloud
    com.gtarayici.browser.weather.WeatherKind.DRIZZLE -> Icons.Rounded.Grain
    com.gtarayici.browser.weather.WeatherKind.RAIN -> Icons.Rounded.Umbrella
    com.gtarayici.browser.weather.WeatherKind.SNOW -> Icons.Rounded.AcUnit
    com.gtarayici.browser.weather.WeatherKind.STORM -> Icons.Rounded.Thunderstorm
}

@Composable
private fun weatherTint(kind: com.gtarayici.browser.weather.WeatherKind?, day: Boolean): Color = when {
    kind == com.gtarayici.browser.weather.WeatherKind.CLEAR && day -> Color(0xFFF4A300)
    kind == com.gtarayici.browser.weather.WeatherKind.PARTLY && day -> Color(0xFFE59A1E)
    kind == com.gtarayici.browser.weather.WeatherKind.RAIN || kind == com.gtarayici.browser.weather.WeatherKind.DRIZZLE -> Color(0xFF3D8BD9)
    kind == com.gtarayici.browser.weather.WeatherKind.STORM -> Color(0xFF7A62C9)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun weatherLabel(kind: com.gtarayici.browser.weather.WeatherKind): Int = when (kind) {
    com.gtarayici.browser.weather.WeatherKind.CLEAR -> R.string.weather_clear
    com.gtarayici.browser.weather.WeatherKind.PARTLY -> R.string.weather_partly
    com.gtarayici.browser.weather.WeatherKind.CLOUDY -> R.string.weather_cloudy
    com.gtarayici.browser.weather.WeatherKind.FOG -> R.string.weather_fog
    com.gtarayici.browser.weather.WeatherKind.DRIZZLE -> R.string.weather_drizzle
    com.gtarayici.browser.weather.WeatherKind.RAIN -> R.string.weather_rain
    com.gtarayici.browser.weather.WeatherKind.SNOW -> R.string.weather_snow
    com.gtarayici.browser.weather.WeatherKind.STORM -> R.string.weather_storm
}

/** Büyük arama kutusu: dokununca arama ekranı açılır; sağda sesli arama (cihazda konuşma tanıma varsa). */
@Composable
private fun SearchBox(private: Boolean, onClick: () -> Unit, onVoice: (String) -> Unit, onScanQr: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val speech = remember {
        android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
    }
    val canSpeak = remember {
        context.packageManager.queryIntentActivities(speech, 0).isNotEmpty()
    }
    val prompt = stringResource(R.string.home_voice_prompt)
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val text = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) onVoice(text)
    }
    val glass = glassColors(GlassLevel.OverBackdrop)
    val hint = stringResource(if (private) R.string.private_search_hint else R.string.home_search_hint)
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .glass(CircleShape, glass)
            .clickable(onClickLabel = hint, onClick = onClick)
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            hint,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (canSpeak) {
            IconButton(onClick = {
                runCatching {
                    launcher.launch(
                        android.content.Intent(speech)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, prompt)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag()),
                    )
                }
            }) {
                Icon(Icons.Rounded.Mic, stringResource(R.string.home_voice_search), tint = MaterialTheme.colorScheme.primary)
            }
        }
        IconButton(onClick = onScanQr) {
            Icon(Icons.Rounded.QrCodeScanner, stringResource(R.string.menu_tile_qr), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Yer imleri: favicon ve adıyla yatay kaydırılan çipler (uzun basınca yeni sekmede aç / kaldır). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BookmarkChips(
    sites: List<HomeSite>,
    onOpen: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onRemove: (HomeSite) -> Unit,
) {
    SectionTitle(stringResource(R.string.home_shortcuts))
    val glass = glassColors(GlassLevel.OverBackdrop)
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.sm),
    ) {
        sites.take(20).forEach { site ->
            var menu by remember { mutableStateOf(false) }
            Box {
                Row(
                    Modifier
                        .height(48.dp)
                        .widthIn(max = 220.dp)
                        .glass(AppShape.md, glass)
                        .combinedClickable(
                            onClick = { onOpen(site.url) },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menu = true
                            },
                        )
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Favicon(site.url, size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(site.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_open_new_tab)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                        onClick = { menu = false; onOpenInNewTab(site.url) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_remove_bookmark)) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                        onClick = { menu = false; onRemove(site) },
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(Spacing.xl))
}

/** Bölüm başlığı (ör. "Sık ziyaret edilenler"). */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.xs, bottom = Spacing.md),
    )
}

/** Bugünün tarihi Türkçe: "16 Aralık Çarşamba" (uygulamanın metinleri Türkçe; cihaz dili başka olsa da). */
@Composable
private fun today(): String = remember {
    java.text.SimpleDateFormat("d MMMM EEEE", java.util.Locale.forLanguageTag("tr")).format(java.util.Date())
}

/** Sakin koruma çipi: dokununca gizlilik ayarları açılır. */
@Composable
private fun ProtectionChip(onClick: () -> Unit) {
    val glass = glassColors(GlassLevel.OverBackdrop)
    Row(
        Modifier
            .glass(CircleShape, glass)
            .clickable(onClick = onClick)
            .padding(start = Spacing.md, end = Spacing.lg, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Spacing.sm))
        Text(
            stringResource(R.string.home_protection_on),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Duvar kâğıdının üstünde duran cam kart. */
@Composable
internal fun GlassCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val glass = glassColors(GlassLevel.OverBackdrop)
    Box(
        modifier
            .glass(AppShape.lg, glass)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) { content() }
}

/** Günün saatine göre selamlama. */
@Composable
private fun greeting(): String {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    return stringResource(
        when (hour) {
            in 5..11 -> R.string.home_greeting_morning
            in 12..17 -> R.string.home_greeting_day
            in 18..22 -> R.string.home_greeting_evening
            else -> R.string.home_greeting_night
        },
    )
}

/** Kitaplıkta yarım kalan kitaplar: en son açılan üçü. */
@Composable
private fun ContinueReading(onOpen: (com.gtarayici.browser.library.Book) -> Unit) {
    val library = androidx.compose.ui.platform.LocalContext.current.components.library
    val books by library.books.collectAsState()
    val reading = books.filter { it.opened > 0 && library.progress(it) in 0.005f..0.98f }.sortedByDescending { it.opened }.take(3)
    if (reading.isEmpty()) return
    SectionTitle(stringResource(R.string.library_continue))
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        reading.forEach { book ->
            val progress = library.progress(book)
            GlassCard(Modifier.fillMaxWidth(), onClick = { onOpen(book) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    BookCover(book, library)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        book.author?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("%${(progress * 100).toInt()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    Spacer(Modifier.height(Spacing.xl))
}

/** Kitabın kapağı (kitaplığa eklenirken çıkarılan); yoksa kitap simgesi. */
@Composable
private fun BookCover(book: com.gtarayici.browser.library.Book, library: com.gtarayici.browser.library.Library) {
    val cover by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, book.id) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val file = library.cover(book)
                if (!file.exists()) return@runCatching null
                val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                android.graphics.BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    Surface(shape = shape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.width(44.dp).height(62.dp)) {
        val image = cover
        if (image != null) {
            androidx.compose.foundation.Image(
                image,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.MenuBook, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun SiteSection(
    title: String,
    sites: List<HomeSite>,
    removeLabel: String,
    onOpen: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onRemove: (HomeSite) -> Unit,
) {
    if (sites.isEmpty()) return
    SectionTitle(title)
    val shown = sites.take(8)
    TileGrid(columns = 4, count = shown.size) { index, modifier ->
        SiteTile(shown[index], removeLabel, onOpen, onOpenInNewTab, onRemove, modifier)
    }
    Spacer(Modifier.height(Spacing.xl))
}

@Composable
private fun SiteTile(
    site: HomeSite,
    removeLabel: String,
    onOpen: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onRemove: (HomeSite) -> Unit,
    modifier: Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Tile(
            label = site.title,
            container = glassColors(GlassLevel.OverBackdrop).fill,
            leading = { Favicon(site.url, size = 28.dp) },
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu = true
            },
            onClick = { onOpen(site.url) },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.home_open_new_tab)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { menu = false; onOpenInNewTab(site.url) },
            )
            DropdownMenuItem(
                text = { Text(removeLabel) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                onClick = { menu = false; onRemove(site) },
            )
        }
    }
}

private val previewSites = listOf(
    HomeSite("https://tr.wikipedia.org/", "Vikipedi"),
    HomeSite("https://www.youtube.com/", "YouTube"),
    HomeSite("https://example.com/", "Example"),
)

@Preview(name = "Ana sayfa – koyu", showBackground = true, heightDp = 720, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Ana sayfa – açık", showBackground = true, heightDp = 720)
@Preview(name = "Ana sayfa – büyük yazı", showBackground = true, heightDp = 720, fontScale = 2f)
@Composable
private fun HomePreview() {
    GTarayiciTheme(mode = ThemeMode.SYSTEM) {
        HomeScreen(false, previewSites, previewSites.take(2), {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Ana sayfa – gizli", showBackground = true, heightDp = 720)
@Composable
private fun HomePrivatePreview() {
    GTarayiciTheme(mode = ThemeMode.SYSTEM, private = true) {
        HomeScreen(true, emptyList(), emptyList(), {}, {}, {}, {}, {}, {})
    }
}
