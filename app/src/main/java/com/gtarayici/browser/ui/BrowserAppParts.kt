package com.gtarayici.browser.ui

import kotlinx.coroutines.launch
import com.gtarayici.browser.ui.components.PageDownloadsSheet
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reader.ReaderControlsSheet
import com.gtarayici.browser.search.SearchEngine
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.translate.TranslateSheet
import com.gtarayici.browser.ui.screens.InstallAppDialog
import com.gtarayici.browser.ui.components.LinkSheets
import com.gtarayici.browser.ui.components.MenuSheet
import com.gtarayici.browser.ui.components.MenuState
import com.gtarayici.browser.ui.components.SiteInfoSheet
import com.gtarayici.browser.ui.components.YouTubeDownloadSheet
import com.gtarayici.browser.ui.components.observe
import com.gtarayici.browser.ui.feedback.Hint
import com.gtarayici.browser.ui.feedback.HintRules
import com.gtarayici.browser.ui.feedback.Message
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.screens.BookmarksScreen
import com.gtarayici.browser.ui.screens.DownloadsScreen
import com.gtarayici.browser.ui.screens.ExtensionPopupSheet
import com.gtarayici.browser.ui.screens.ExtensionPrompts
import com.gtarayici.browser.ui.screens.ExtensionsScreen
import com.gtarayici.browser.ui.screens.HistoryScreen
import com.gtarayici.browser.ui.screens.LockScreen
import com.gtarayici.browser.ui.screens.ProfileSwitcherSheet
import com.gtarayici.browser.ui.screens.ProfilesScreen
import com.gtarayici.browser.qr.QrScannerScreen
import com.gtarayici.browser.ui.screens.ReportScreen
import com.gtarayici.browser.ui.screens.SearchScreen
import com.gtarayici.browser.ui.screens.TabsScreen
import com.gtarayici.browser.ui.screens.VpnScreen
import com.gtarayici.browser.ui.screens.settings.SettingsScreen
import com.gtarayici.browser.update.UpdateDialog
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState

/** [OverlayHost] içinde gösterilen tam ekran sayfa. */
@Composable
internal fun OverlayPage(
    page: Overlay,
    controller: BrowserController,
    pageUrl: String?,
    private: Boolean,
    searchEngine: SearchEngine,
    profileTabs: List<TabSessionState>,
    selectedTabId: String?,
) {
    val components = LocalContext.current.components
    val lockPrivate by components.settings.lockPrivateTabs.collectAsState()
    val privateLockTitle = stringResource(R.string.lock_title_private)
    when (page) {
        Overlay.NONE -> Unit
        Overlay.SEARCH -> SearchScreen(
            initialUrl = pageUrl?.let { components.savedPages.opened(it)?.url ?: it }.orEmpty(),
            private = private,
            engine = searchEngine,
            onSubmit = { controller.submit(it) },
            onOpenUrl = { controller.loadUrl(it) },
            onDismiss = { controller.backFromOverlay() },
            onScanQr = { controller.openQrScanner() },
            openTabs = profileTabs.filter { it.content.private == private },
            currentTabId = selectedTabId,
            onSwitchTab = { controller.selectTab(it) },
            hiddenSites = controller.hiddenSites.collectAsState().value,
        )
        Overlay.QR -> QrScannerScreen(
            onOpen = { controller.loadUrl(it) },
            onSearch = { controller.submit(it) },
            onBack = { controller.backFromOverlay() },
        )
        Overlay.TABS -> TabsScreen(
            tabs = profileTabs,
            selectedTabId = selectedTabId,
            initialPrivate = private,
            onSelect = { controller.selectTab(it) },
            onClose = { controller.closeTab(it) },
            onCloseAll = { controller.closeAllTabs(it) },
            onCloseMany = { components.tabsUseCases.removeTabs(it) },
            onNewTab = { controller.newTab(it) },
            onNewTabInGroup = { controller.newTabInGroup(it) },
            onReopen = { controller.loadUrl(it, inNewTab = true, private = false) },
            onBack = { controller.backFromOverlay() },
            privateLocked = lockPrivate && !components.appLock.isUnlocked(AppLock.PRIVATE),
            onUnlockPrivate = { controller.unlock(AppLock.PRIVATE, privateLockTitle) },
            onPrivateSection = { controller.privateSection = it },
        )
        Overlay.HISTORY -> HistoryScreen(
            onOpen = { controller.loadUrl(it) },
            onReopen = { controller.loadUrl(it, inNewTab = true, private = false) },
            onBack = { controller.backFromOverlay() },
        )
        Overlay.BOOKMARKS -> BookmarksScreen(onOpen = { controller.loadUrl(it) }, onBack = { controller.backFromOverlay() })
        Overlay.DOWNLOADS -> DownloadsScreen(
            private = private,
            onOpenVault = { controller.openVault(it) },
            onOpenFiles = { sources, start -> controller.openViewer(sources, start) },
            onBack = { controller.backFromOverlay() },
        )
        Overlay.LIBRARY -> {
            val context = LocalContext.current
            com.gtarayici.browser.ui.screens.LibraryScreen(
                onOpen = { book ->
                    context.components.applicationScope.launch { context.components.library.opened(book) }
                    controller.openViewer(listOf(book.source(context)))
                },
                onBack = { controller.backFromOverlay() },
            )
        }
        Overlay.VIEWER -> controller.viewer?.let { (sources, start) ->
            com.gtarayici.browser.ui.viewer.FileViewer(sources, start, onClose = { controller.backFromOverlay() })
        }
        Overlay.VAULT -> com.gtarayici.browser.ui.screens.VaultScreen(openId = controller.vaultOpenId, onBack = { controller.backFromOverlay() })
        Overlay.SETTINGS -> SettingsScreen(
            startPage = remember { controller.settingsStartPage.also { controller.settingsStartPage = null } },
            onGuide = { controller.open(Overlay.GUIDE) },
            onClearData = { controller.clearBrowsingData() },
            onPasswords = { controller.open(Overlay.PASSWORDS) },
            onForms = { controller.open(Overlay.FORMS) },
            onFilters = { controller.open(Overlay.FILTERS) },
            onVpn = { controller.open(Overlay.VPN) },
            onReport = { controller.openReport() },
            onBack = { controller.backFromOverlay() },
            onOpenUrl = { url -> controller.loadUrl(url, inNewTab = true) },
        )
        Overlay.PROFILES -> ProfilesScreen(controller, onBack = { controller.backFromOverlay() })
        Overlay.EXTENSIONS -> ExtensionsScreen(controller, onBack = { controller.backFromOverlay() })
        Overlay.VPN -> VpnScreen(onBack = { controller.backFromOverlay() })
        Overlay.FILTERS -> com.gtarayici.browser.ui.screens.FiltersScreen(onBack = { controller.backFromOverlay() })
        Overlay.GUIDE -> com.gtarayici.browser.ui.screens.GuideScreen(controller, onBack = { controller.backFromOverlay() })
        Overlay.READING -> com.gtarayici.browser.ui.screens.ReadingListScreen(
            onOpenUrl = { controller.loadUrl(it, inNewTab = true) },
            onOpenPage = { page -> controller.loadUrl(components.savedPages.address(page), inNewTab = true) },
            onSpeak = { article, from -> controller.reading.speak(article, from) },
            onBack = { controller.backFromOverlay() },
        )
        Overlay.PASSWORDS -> com.gtarayici.browser.ui.screens.PasswordsScreen(
            onOpen = { controller.loadUrl(it, inNewTab = true) },
            onBack = { controller.backFromOverlay() },
        )
        Overlay.FORMS -> com.gtarayici.browser.ui.screens.FormsScreen(onBack = { controller.backFromOverlay() })
        Overlay.MARKS -> com.gtarayici.browser.ui.screens.MarksScreen(onOpen = { controller.openMark(it) }, onBack = { controller.backFromOverlay() })
        Overlay.WATCH -> com.gtarayici.browser.ui.screens.WatchScreen(onOpen = { controller.openWatched(it) }, onBack = { controller.backFromOverlay() })
        Overlay.REPORT -> controller.reportRequest?.let { request ->
            ReportScreen(
                request,
                onOpenUrl = { controller.loadUrl(it, inNewTab = true) },
                onBack = { controller.backFromOverlay() },
            )
        }
    }
}

/** Kapatılan sekmeler: birkaç saniye "Geri al" mesajı gösterilir. */
@Composable
internal fun ClosedTabsUndo(controller: BrowserController) {
    val components = LocalContext.current.components
    val undo by components.store.observe { it.undoHistory.tag to it.undoHistory.tabs.size }
    val messenger = components.messenger
    val closedOne = stringResource(R.string.tab_closed)
    val closedMany = pluralStringResource(R.plurals.tabs_closed, undo.second, undo.second)
    LaunchedEffect(undo) {
        // Önceki "Geri al" mesajı artık geçersiz: kaldırılır, gerekiyorsa güncel sayıyla yenisi gösterilir.
        messenger.dismissKey(UNDO_TABS_KEY)
        if (undo.second == 0) return@LaunchedEffect
        messenger.show(
            Message(
                UiText.Plain(if (undo.second == 1) closedOne else closedMany),
                action = MessageAction(UiText.res(R.string.action_undo)) { controller.undoCloseTabs() },
                key = UNDO_TABS_KEY,
            ),
        )
    }
}

/** Bağlamsal ipuçları: özellik ilk kez anlamlı olduğunda bir kez (kilit ekranı açıkken hiç). */
@Composable
internal fun ContextualHints(
    pageUrl: String?,
    loading: Boolean,
    tabCount: Int,
    toolbarSwipe: Boolean,
    locked: Boolean,
    /** Okunabilir uzun bir yazı açık. */
    article: Boolean,
    onReadAloud: () -> Unit,
) {
    val components = LocalContext.current.components
    val hints = components.hints
    val longArticle = article && pageUrl != null && !loading
    LaunchedEffect(longArticle, pageUrl, locked) {
        if (longArticle && !locked) {
            // Kullanıcı yazıda kaldıysa okuyordur; hemen çıkan bir öneri okumayı böler.
            delay(ARTICLE_DELAY_MS)
            hints.offer(Hint.LongArticle, onReadAloud)
        }
    }
    val savingBattery by components.batterySaver.active.collectAsState()
    LaunchedEffect(savingBattery, locked) {
        // Kendisi "her zaman" seçtiyse anlatmaya gerek yok.
        if (savingBattery && !locked && components.settings.batterySaver.value == com.gtarayici.browser.settings.BatterySaverMode.AUTO) {
            delay(HINT_DELAY_MS)
            hints.offer(Hint.BatterySaver)
        }
    }
    val videoPageLoaded = pageUrl != null && !loading && YouTubeDownloader.isVideoPage(pageUrl)
    LaunchedEffect(videoPageLoaded, locked) {
        if (videoPageLoaded && !locked) {
            delay(HINT_DELAY_MS)
            hints.offer(Hint.YouTubeVideo)
        }
    }
    val manyTabs = HintRules.manyTabs(tabCount, toolbarSwipe)
    LaunchedEffect(manyTabs, locked) {
        if (manyTabs && !locked) {
            delay(HINT_DELAY_MS)
            hints.offer(Hint.ManyTabs)
        }
    }
}

/** Önceki oturum çöktüyse bir kez sorulur (ayarlardan kapatılabilir; hiçbir şey kendiliğinden gönderilmez). */
@Composable
internal fun CrashPrompt(controller: BrowserController, blocked: Boolean) {
    val components = LocalContext.current.components
    var crashChecked by rememberSaveable { mutableStateOf(false) }
    val crashPromptOn by components.settings.crashPrompt.collectAsState()
    val crashed by produceState(false) { value = withContext(Dispatchers.IO) { components.crashReporter.pending() != null } }
    if (crashChecked || !crashPromptOn || blocked || !crashed) return
    AlertDialog(
        onDismissRequest = { crashChecked = true },
        icon = { Icon(Icons.Rounded.BugReport, null) },
        title = { Text(stringResource(R.string.crash_prompt_title)) },
        text = { Text(stringResource(R.string.crash_prompt_text)) },
        confirmButton = {
            TextButton(onClick = {
                crashChecked = true
                controller.openReport()
                // Çökme bilgisi rapor sayfasına alındı; göndermeden çıkılsa da sonraki açılışta yeniden sorulmaz.
                components.crashReporter.dismiss()
            }) { Text(stringResource(R.string.crash_prompt_report)) }
        },
        dismissButton = {
            TextButton(onClick = {
                crashChecked = true
                components.crashReporter.dismiss()
            }) { Text(stringResource(R.string.crash_prompt_dismiss)) }
        },
    )
}

/** Kilitli profil veya gizli sekme: kilit ekranı açılınca doğrulama istemi kendiliğinden gelir. */
@Composable
internal fun LockOverlay(lockKey: String, profileName: String, controller: BrowserController) {
    val title = if (lockKey == AppLock.PRIVATE) {
        stringResource(R.string.lock_title_private)
    } else {
        stringResource(R.string.lock_title_profile, profileName)
    }
    LaunchedEffect(lockKey) { controller.unlock(lockKey, title) }
    // Surface: başlık ve metinler içerik rengini alır (önceden koyu zeminde siyah kalıyordu).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        val components = LocalContext.current.components
        val profileCount by components.profiles.profiles.collectAsState()
        // Parolayı bilmeyen biri kilit ekranında mahsur kalmasın: gizli sekmelerden çıkılabilir, başka profile geçilebilir.
        val leave: Pair<Int, () -> Unit>? = when {
            lockKey == AppLock.PRIVATE -> R.string.lock_leave_private to { controller.leavePrivate() }
            profileCount.size > 1 -> R.string.lock_switch_profile to { controller.profileSwitcherOpen = true }
            else -> null
        }
        Box(Modifier.systemBarsPadding().imePadding()) { LockScreen(title, lockKey, leave = leave) { controller.unlock(lockKey, title) } }
    }
}

/** Alttan açılan sayfalar ve pencereler: menü, profil seçici, yükleme, video indirme, çeviri, site bilgisi… */
@Composable
internal fun BrowserSheets(controller: BrowserController, menuState: () -> MenuState, installable: Boolean, selectedTabId: String?) {
    val components = LocalContext.current.components
    if (controller.menuOpen) {
        val extensionActions by components.store.observe { state ->
            val tab = state.selectedTab
            state.extensions.values
                .filter { it.enabled && it.browserAction != null }
                .map { ext ->
                    val base = ext.browserAction!!
                    val override = tab?.extensionState?.get(ext.id)?.browserAction
                    ext.id to (override?.let { base.copyWithOverride(it) } ?: base)
                }
        }
        MenuSheet(state = menuState().copy(extensionActions = extensionActions), controller = controller)
    }
    if (controller.fireOpen) {
        com.gtarayici.browser.ui.components.FireSheet(
            currentUrl = controller.selectedTab?.content?.url,
            onConfirm = { controller.fireOpen = false; controller.clearBrowsingData() },
            onDismiss = { controller.fireOpen = false },
        )
    }
    if (controller.profileSwitcherOpen) ProfileSwitcherSheet(controller)
    if (controller.installDialogOpen) InstallAppDialog(controller, installable = installable)
    controller.youtubeUrl?.let { url ->
        YouTubeDownloadSheet(url, onPlaylist = { controller.openPlaylistDownload(it) }) { controller.youtubeUrl = null }
    }
    controller.playlistUrl?.let { url -> com.gtarayici.browser.ui.components.PlaylistSheet(url) { controller.playlistUrl = null } }
    if (controller.translateOpen) {
        selectedTabId?.let { id -> TranslateSheet(id) { controller.translateOpen = false } }
    }
    controller.imageText.state?.let { state ->
        val reader = controller.imageText
        com.gtarayici.browser.ui.components.ImageTextSheet(state, reader::copy, reader::translate, reader::searchFor, reader::close)
    }
    controller.reading.highlights?.let { (article, sentences) ->
        val reading = controller.reading
        com.gtarayici.browser.ui.components.HighlightsSheet(
            article = article,
            sentences = sentences,
            onCopy = reading::copyHighlights,
            onListen = {
                reading.closeHighlights()
                reading.speak(article)
            },
            onDismiss = reading::closeHighlights,
        )
    }
    if (controller.pageDownloadsOpen) {
        selectedTabId?.let { id ->
            PageDownloadsSheet(
                tabId = id,
                mediaOnly = controller.pageDownloadsMediaOnly,
                onDismiss = { controller.pageDownloadsOpen = false },
                onYouTube = {
                    controller.pageDownloadsOpen = false
                    controller.openYouTubeDownload()
                },
                onOpenDownloads = { controller.open(Overlay.DOWNLOADS) },
            )
        }
    }
    if (controller.siteInfoOpen) {
        selectedTabId?.let { id -> SiteInfoSheet(id, onHidePart = controller.picker::start) { controller.siteInfoOpen = false } }
    }
    selectedTabId?.let { LinkSheets(it) }
    controller.downloadPrompt?.let { com.gtarayici.browser.ui.components.DownloadConfirmSheet(it) }
    ReaderControlsSheet(controller.readerControls)
    com.gtarayici.browser.ui.components.SaveLoginSheet()
    com.gtarayici.browser.ui.components.SaveFormSheet()
    com.gtarayici.browser.ui.components.MarkSheet()
    controller.watch.sheet?.let { com.gtarayici.browser.ui.components.WatchSheet(it, controller.watch) { controller.open(Overlay.WATCH) } }
    UpdateDialog()
    ExtensionPrompts()
    com.gtarayici.browser.ui.screens.DesktopAddonDialog()
    ExtensionPopupSheet()
}

private const val UNDO_TABS_KEY = "geri-al-sekmeler"

/** Sayfa açıldıktan sonra ipucu gösterilmeden önceki bekleme (kullanıcı önce sayfayı görsün). */
private const val ARTICLE_DELAY_MS = 12_000L
private const val HINT_DELAY_MS = 2_500L
