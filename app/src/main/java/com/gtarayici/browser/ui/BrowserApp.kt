package com.gtarayici.browser.ui

import mozilla.components.lib.state.ext.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.app.Activity
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.gtarayici.browser.ui.navigation.OverlayHost
import com.gtarayici.browser.ui.feedback.MessageHost
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.gtarayici.browser.components
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.ui.components.BottomToolbar
import com.gtarayici.browser.ui.components.FindInPageBar
import com.gtarayici.browser.ui.components.MenuState
import com.gtarayici.browser.ui.components.ToolbarState
import com.gtarayici.browser.ui.components.VpnIndicator
import com.gtarayici.browser.ui.components.ReaderIndicator
import com.gtarayici.browser.ui.components.ToolbarActions
import com.gtarayici.browser.ui.components.SwipeTab
import com.gtarayici.browser.ui.components.TabSwipeLayer
import com.gtarayici.browser.ui.components.TabSwipeState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import com.gtarayici.browser.translate.TranslateBar
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gtarayici.browser.ui.components.observe
import com.gtarayici.browser.ui.screens.HomeScreen
import com.gtarayici.browser.ui.screens.OnboardingScreen
import com.gtarayici.browser.ui.screens.HomeSite
import com.gtarayici.browser.ui.screens.topSites
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import com.gtarayici.browser.ui.theme.isDarkTheme
import com.gtarayici.browser.vpn.VpnStatus
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.SecurityInfo

/** Seçili sekmenin arayüzde ihtiyaç duyulan özeti. */
private data class TabSummary(
    val url: String,
    val contextId: String?,
    val private: Boolean,
    val loading: Boolean,
    val progress: Int,
    val secure: Boolean?,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val desktopMode: Boolean,
    val hasManifest: Boolean,
    val readerable: Boolean,
    val readerActive: Boolean,
    /** Okuma görünümündeyken asıl sayfanın adresi */
    val readerUrl: String?,
    val offerTranslate: Boolean,
    val translated: Boolean,
    val translating: Boolean = false,
    val crashed: Boolean = false,
)

@Composable
fun BrowserApp(
    controller: BrowserController,
    engineView: View,
    fullscreen: Boolean,
    pictureInPicture: Boolean = false,
    /** Yerel video PiP görünümü: küçük pencerede sayfanın üstünde yalnızca video gösterilir. */
    pipView: View? = null,
    /** Uygulama içi küçük pencere (başka sekmeye ya da bir menüye geçince video burada sürer). */
    miniPlayer: com.gtarayici.browser.media.InAppMiniPlayer? = null,
) {
    val context = LocalContext.current
    val components = context.components
    val store = components.store
    val themeMode by components.settings.theme.collectAsState()
    val searchEngine by components.settings.searchEngine.collectAsState()
    val profile by components.profiles.active.collectAsState()
    val profiles by components.profiles.profiles.collectAsState()
    val vpnStatus by components.vpn.status.collectAsState()
    val vpnPrivateOnly by components.vpn.privateOnly.collectAsState()
    val torOn by components.settings.torPrivate.collectAsState()
    val torWaiting by components.torGate.waiting.collectAsState()
    val torStatus by components.tor.status.collectAsState()
    val privateLook by components.settings.privateLook.collectAsState()
    val lockPrivate by components.settings.lockPrivateTabs.collectAsState()

    val selected by store.observe { state ->
        state.selectedTab?.let {
            TabSummary(
                url = it.content.url,
                contextId = it.contextId,
                private = it.content.private,
                loading = it.content.loading,
                progress = it.content.progress,
                secure = when {
                    // Okuma görünümü yerel bir eklenti sayfasıdır ve motor onu "güvensiz" sayar; gösterge, içeriğin
                    // çekildiği özgün adrese göre verilir (yoksa güvenli bir sitede uyarı üçgeni görünür).
                    it.readerState.active && it.readerState.activeUrl != null ->
                        it.readerState.activeUrl!!.startsWith("https://")
                    it.content.securityInfo is SecurityInfo.Secure -> true
                    it.content.securityInfo is SecurityInfo.Insecure -> false
                    else -> null
                },
                canGoBack = it.content.canGoBack,
                canGoForward = it.content.canGoForward,
                desktopMode = it.content.desktopMode,
                hasManifest = it.content.webAppManifest != null,
                readerable = it.readerState.readerable,
                readerActive = it.readerState.active,
                readerUrl = it.readerState.activeUrl,
                // Uygulama Türkçe: Türkçe bir sayfa için çeviri önerilmez (cihaz dili başka olsa da).
                offerTranslate = it.translationsState.isOfferTranslate &&
                    !com.gtarayici.browser.translate.Translation.isAppLanguage(
                        it.translationsState.translationEngineState?.detectedLanguages?.documentLangTag,
                    ),
                crashed = it.engineState.crashed,
                translated = it.translationsState.isTranslated,
                translating = it.translationsState.isTranslateProcessing || it.translationsState.isRestoreProcessing,
            )
        }
    }
    val allTabs by store.observe { it.tabs }
    val selectedTabId by store.observe { it.selectedTabId }
    val translationSupported by store.observe { it.translationEngine.isEngineSupported == true }
    val toolbarSwipe by components.settings.toolbarSwipeTabs.collectAsState()
    val toolbarButton by components.settings.toolbarButton.collectAsState()
    val hideToolbar by components.settings.hideToolbarOnScroll.collectAsState()
    val tabsRestored by components.tabsRestored.collectAsState()
    val messenger = components.messenger
    ClosedTabsUndo(controller)
    var dismissedOffer by remember { mutableStateOf<String?>(null) }
    var dismissedTranslated by remember { mutableStateOf<String?>(null) }
    val profileTabs = allTabs.filter { it.contextId == profile.contextId }
    val bookmarks by remember(profile.id) { components.database.bookmarks().all(profile.id) }.collectAsState(initial = emptyList())
    val history by remember(profile.id) { components.database.history().recent(profile.id, 500) }.collectAsState(initial = emptyList())
    val hiddenSites by controller.hiddenSites.collectAsState()
    // Hata sayfasında çeviri önerisi ve okuma simgesi gösterilmez (şablonun dili belirsiz, okunacak makale yok).
    val failedUrls by components.errorPages.failedUrls.collectAsState()
    val frequent = remember(history, hiddenSites, failedUrls) { topSites(history, hiddenSites, failed = failedUrls) }
    // Seçili sekme başka bir profile aitse bu profilde görünür sekme yok sayılır.
    val current = selected?.takeIf { it.contextId == profile.contextId }
        ?.let { if (it.url in failedUrls) it.copy(offerTranslate = false, readerable = false) else it }
    val private = current?.private ?: controller.privateMode
    val showHome = current == null || current.url == "about:blank"
    val pageUrl = current?.url?.takeUnless { showHome }
    val bookmarked by remember(pageUrl, profile.id) {
        pageUrl?.let { components.database.bookmarks().isBookmarked(profile.id, it) } ?: flowOf(false)
    }.collectAsState(initial = false)

    // Kilit: kilitli profil veya (ayar açıksa) gizli sekme görünürken kimlik doğrulama gerekir.
    val lockKey = when {
        profile.locked && !components.appLock.isUnlocked(AppLock.profileKey(profile.id)) -> AppLock.profileKey(profile.id)
        lockPrivate && private && current != null && !components.appLock.isUnlocked(AppLock.PRIVATE) -> AppLock.PRIVATE
        else -> null
    }

    ContextualHints(
        pageUrl = pageUrl,
        loading = current?.loading != false,
        tabCount = profileTabs.size,
        toolbarSwipe = toolbarSwipe,
        locked = lockKey != null,
        article = current?.readerable == true,
        onReadAloud = { controller.runToolbarButton(com.gtarayici.browser.settings.ToolbarButton.READ_ALOUD) },
    )

    // Araç çubuğunu kaydırınca sayfa parmakla birlikte kayar, komşu sekme yandan gelir.
    val swipeScope = rememberCoroutineScope()
    val latestTabs by rememberUpdatedState(profileTabs.filter { it.content.private == private })
    val latestSelected by rememberUpdatedState(selectedTabId)
    val tabSwipe = remember(controller) {
        TabSwipeState(
            scope = swipeScope,
            thumbnails = components.tabThumbnails,
            neighbors = {
                val tabs = latestTabs
                val index = tabs.indexOfFirst { it.id == latestSelected }
                fun at(i: Int) = tabs.getOrNull(i)?.let { SwipeTab(it.id, it.content.title, it.content.url, it.content.private) }
                if (index < 0) Triple(null, null, null) else Triple(at(index - 1), at(index), at(index + 1))
            },
            engineView = { controller.dynamicToolbar.engineView },
            select = { components.tabsUseCases.selectTab(it) },
        )
    }

    val view = LocalView.current
    // Ana sayfada duvar kâğıdı varsa sistem çubuklarının simgeleri de resme uyar.
    val wallpaper = com.gtarayici.browser.ui.home.homeWallpaper(private).takeIf { showHome && controller.overlay == Overlay.NONE }
    val darkChrome = wallpaper?.tone?.dark ?: (private && privateLook == com.gtarayici.browser.settings.PrivateLook.FULL || isDarkTheme(themeMode))
    // Yalnız renk değişince uygulanır: dosya görüntüleyici gibi ekranlar kendi durum çubuğu rengini ayarlar.
    LaunchedEffect(darkChrome) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkChrome
            isAppearanceLightNavigationBars = !darkChrome
        }
    }

    val tabsMotion = com.gtarayici.browser.ui.navigation.LocalTabsMotion.current
    // Sayfa hangi yoldan açılırsa açılsın önceki seçimin yeri kalmasın.
    LaunchedEffect(controller.overlay) {
        val tabs = controller.overlay == Overlay.TABS
        components.tabThumbnails.showing = tabs
        if (tabs) tabsMotion.opened() else components.tabThumbnails.trim()
    }

    GTarayiciTheme(mode = themeMode, private = private, look = privateLook) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            // Ana sayfa ve sekmeler renkli zemindedir: durum ve gezinme çubuğunun arkası da aynı zemin olsun.
            if (!fullscreen && showHome && controller.overlay != Overlay.TABS) {
                com.gtarayici.browser.ui.home.HomeSurface(private, Modifier.fillMaxSize()) {}
            } else if (!fullscreen && controller.overlay == Overlay.TABS) {
                com.gtarayici.browser.ui.designsystem.GlassBackdrop(Modifier.fillMaxSize()) {}
            }
            val chrome = if (fullscreen) Modifier else Modifier.systemBarsPadding()
            // Kaydırınca gizlenen adres çubuğu: çubuk sayfanın üstünde durur, motor görünümü tam boydur.
            // Sayfada ararken çubuklar sayfanın altında ayrı yer kaplar; yoksa son eşleşme çubuğun arkasında kalır.
            val floatingBars = hideToolbar && !fullscreen && !((controller.findInPageOpen || controller.picker.state != null) && !showHome)
            val offering = current?.offerTranslate == true && !current.translated && dismissedOffer != pageUrl
            val showTranslateBar = pageUrl != null && !controller.translateOpen &&
                (offering || current?.translating == true || (current?.translated == true && dismissedTranslated != pageUrl))
            val dynamic = controller.dynamicToolbar
            var toolbarHeight by remember { mutableIntStateOf(0) }
            val barsVisibleOnly = controller.findInPageOpen || controller.picker.state != null || showHome || pictureInPicture ||
                offering || current?.translating == true
            SideEffect {
                dynamic.configure(enabled = floatingBars, heightPx = toolbarHeight)
                if (dynamic.locked != barsVisibleOnly) dynamic.locked = barsVisibleOnly
            }
            // Sayfa değişince veya yüklenmeye başlayınca çubuk yeniden görünür.
            // Kısa video akışında adres her videoda değişir; çubuk orada kullanıcı isteyene kadar gizli kalır.
            LaunchedEffect(pageUrl, current?.loading, barsVisibleOnly) { if (!dynamic.feed || barsVisibleOnly) dynamic.show() }
            // Başka sekmeye geçince çubuk her zaman görünür.
            LaunchedEffect(selectedTabId) { dynamic.show() }
            // Sayfada bul, arandığı sayfaya aittir: başka sekmeye geçince ya da yeni sayfa yüklenince kapanır. Yoksa eski
            // metinle açık kalıyor, sayfaya her dönüşte odağı alıp klavyeyi açıyordu.
            DisposableEffect(selectedTabId, current?.loading == true) {
                val session = components.store.state.selectedTab?.engineState?.engineSession
                onDispose {
                    if (controller.findInPageOpen) {
                        controller.findInPageOpen = false
                        session?.clearFindMatches()
                    }
                }
            }
            // Bölüm seçici, açıldığı sayfaya aittir.
            DisposableEffect(selectedTabId, pageUrl) { onDispose { controller.picker.stop() } }
            val bars: @Composable () -> Unit = bars@{
                controller.picker.state?.let {
                    com.gtarayici.browser.ui.components.PickerBar(it, controller.picker)
                    return@bars
                }
                com.gtarayici.browser.ui.components.LoginPickerBar(controller.loginPicker)
                com.gtarayici.browser.ui.components.AddressPickerBar(controller.addressPicker)
                com.gtarayici.browser.ui.components.CardPickerBar(controller.cardPicker)
                com.gtarayici.browser.ui.components.SpeakerBar(components.speaker)
                if (controller.findInPageOpen && pageUrl != null) {
                    FindInPageBar(onClose = { controller.closeFindInPage() })
                }
                val tabId = selectedTabId
                if (tabId != null && showTranslateBar) {
                    TranslateBar(
                        tabId = tabId,
                        onOptions = { controller.openTranslate() },
                        onRestore = { dismissedOffer = pageUrl },
                        onDismiss = { if (current?.translated == true) dismissedTranslated = pageUrl else dismissedOffer = pageUrl },
                    )
                }
                Box(Modifier.onSizeChanged { toolbarHeight = it.height }) {
                BottomToolbar(
                    state = ToolbarState(
                        displayUrl = (current?.readerUrl?.takeIf { current.readerActive } ?: pageUrl)
                            ?.let(UrlInput::displayUrl).orEmpty(),
                        loading = current?.loading == true,
                        progress = current?.progress ?: 0,
                        secure = current?.secure,
                        tabCount = profileTabs.count { it.content.private == private },
                        private = private,
                        profile = profile.takeIf { profiles.size > 1 },
                        // VPN yalnızca gizli sekmelerdeyse normal sekmede "kapalı" görünür.
                        vpn = if (vpnPrivateOnly && !private) VpnIndicator.OFF else when (vpnStatus) {
                            is VpnStatus.Connected -> if ((vpnStatus as VpnStatus.Connected).unreachable) VpnIndicator.ERROR else VpnIndicator.ON
                            is VpnStatus.Error -> VpnIndicator.ERROR
                            VpnStatus.Connecting -> VpnIndicator.ON
                            VpnStatus.Off -> VpnIndicator.OFF
                        },
                        reader = when {
                            current?.readerActive == true -> ReaderIndicator.ACTIVE
                            current?.readerable == true -> ReaderIndicator.AVAILABLE
                            else -> ReaderIndicator.NONE
                        },
                        canGoBack = pageUrl != null,
                        pageUrl = pageUrl.orEmpty(),
                        button = toolbarButton,
                        bookmarked = bookmarked,
                    ),
                    onReaderClick = { controller.toggleReader(current?.readerActive == true) },
                    actions = ToolbarActions(
                        tabSwipe = tabSwipe.takeIf { toolbarSwipe && !pictureInPicture },
                        onNewTab = { controller.newTab(it) },
                        onCloseTab = { controller.closeCurrentTab() },
                        onCopyUrl = { controller.copyLink() },
                        onPasteAndGo = { controller.pasteAndGo() },
                        onSiteInfo = { controller.siteInfoOpen = true },
                        onBack = { controller.backFromPage() },
                        onBookmarks = { controller.open(Overlay.BOOKMARKS) },
                        onDownloads = { controller.open(Overlay.DOWNLOADS) },
                        onButton = { controller.runToolbarButton(it, bookmarked) },
                    ),
                    onUrlClick = { controller.open(Overlay.SEARCH) },
                    onReloadOrStop = { controller.reloadOrStop() },
                    onTabsClick = { tabsMotion.opened(); controller.open(Overlay.TABS) },
                    onMenuClick = { controller.menuOpen = true },
                    onProfileClick = { controller.profileSwitcherOpen = true },
                    onVpnClick = { controller.open(Overlay.VPN) },
                )
                }
            }
            // Tanıtım veya tam ekran bir pencere açıkken arkadaki tarayıcı arayüzü ekran okuyucuya görünmesin.
            // Üstüne menü ya da bir ekran açılınca alttaki alanın (ör. sayfada bul) klavyesi kapanır.
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            val covering = controller.overlay != Overlay.NONE || controller.menuOpen
            LaunchedEffect(covering) { if (covering) focus.clearFocus() }
            val covered = controller.onboarding || controller.overlay != Overlay.NONE || lockKey != null
            Column(
                Modifier.fillMaxSize().then(chrome).imePadding()
                    .semantics { if (covered) hideFromAccessibility() },
            ) {
                Box(Modifier.weight(1f).clipToBounds().onSizeChanged { tabSwipe.width = it.width.toFloat() }) {
                    // Motor görünümü her zaman yerinde kalır; aksi halde bağlı özellikler serbest bırakılır.
                    // PiP sırasında da gizlenmez: sayfa çizilmeye devam etmeli (YouTube oynatıcısı buna bağlı).
                    AndroidView(factory = { engineView }, modifier = Modifier.fillMaxSize())
                    // Açılışta sekmeler geri yüklenirken (eklentiler/VPN beklenirken) ana sayfa bir anlığına görünmesin.
                    // Ana sayfa ile web sayfası arasında kısa bir solma: geçiş bir anda atlamaz.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showHome && !pictureInPicture && tabsRestored,
                        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
                        exit = if (pictureInPicture) androidx.compose.animation.ExitTransition.None
                        else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)),
                    ) {
                        // Yüzen cam çubuk ana sayfanın üstünde durur: duvar kâğıdı çubuğun arkasına kadar uzanır.
                        // Haber görselleri (24 MB'a kadar) site gezilirken bellekte durmaz.
                        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { components.feedImages.trimMemory() } }
                        val busy = controller.menuOpen || controller.overlay != Overlay.NONE
                        var frozen by remember { mutableStateOf(false) }
                        // Kapanış hareketi bitene kadar da öyle kalır.
                        LaunchedEffect(busy) {
                            if (!busy) kotlinx.coroutines.delay(HOME_THAW_MS)
                            frozen = busy
                        }
                        Box(
                            // Üstünde menü ya da sayfa açılırken ana sayfa durağandır: bir kez çizilip saklanır, yoksa bütün
                            // kartlar ve haber görselleri hareketin her karesinde yeniden çiziliyordu.
                            Modifier.graphicsLayer {
                                compositingStrategy = if (busy || frozen) {
                                    androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                } else {
                                    androidx.compose.ui.graphics.CompositingStrategy.Auto
                                }
                            },
                        ) {
                            HomeScreen(
                                private = private,
                                bottomInset = if (floatingBars) with(LocalDensity.current) { toolbarHeight.toDp() } else 0.dp,
                                frequent = frequent,
                                bookmarks = bookmarks.map { HomeSite(it.url, it.title.ifBlank { UrlInput.host(it.url) }) },
                                onSearchClick = { controller.open(Overlay.SEARCH) },
                                onVoiceQuery = { controller.submit(it) },
                                onProfileClick = { controller.profileSwitcherOpen = true },
                                onScanQr = { controller.openQrScanner() },
                                onOpen = { controller.loadUrl(it) },
                                onOpenInNewTab = { controller.loadUrl(it, inNewTab = true) },
                                onHideFrequent = { controller.hideFrequentSite(it.url) },
                                onRemoveBookmark = { controller.removeBookmark(it.url) },
                                onProtectionClick = { controller.openReflex() },
                                onOpenBook = { book ->
                                    components.applicationScope.launch { components.library.opened(book) }
                                    controller.openViewer(listOf(book.source(context)))
                                },
                            )
                        }
                    }
                    if (current?.crashed == true && !pictureInPicture) {
                        com.gtarayici.browser.ui.components.CrashedTabNotice(
                            onRestore = { selectedTabId?.let { components.sessionUseCases.crashRecovery.invoke(listOf(it)) } },
                        )
                    }
                    // Kısa videolar için konan günlük süre dolduysa akış kapanır.
                    val shortLimit by components.settings.shortVideoLimit.collectAsState()
                    if (shortLimit > 0 && dynamic.feed && !pictureInPicture) {
                        val over by components.shortVideoLimit.over.collectAsState(initial = false)
                        if (over) {
                            com.gtarayici.browser.ui.components.ShortVideoNotice(
                                shortLimit,
                                playing = components.store.observe { state ->
                                    state.selectedTab?.mediaSessionState
                                        ?.takeIf { it.playbackState == mozilla.components.concept.engine.mediasession.MediaSession.PlaybackState.PLAYING }?.controller
                                }.value,
                                onMore = components.shortVideoLimit::more,
                                onLeave = { controller.goHome() },
                            )
                        }
                    }
                    // Tor bağlanmadan gizli sayfa açılmaz; bu sırada boş sayfa yerine durum görünür.
                    val torHeld = selectedTabId in torWaiting
                    if (torOn && private && (!showHome || torHeld) && torStatus !is com.gtarayici.browser.tor.TorStatus.Connected && !pictureInPicture) {
                        com.gtarayici.browser.ui.components.TorWaiting(onCancel = { selectedTabId?.let(components.torGate::cancel) }, cancellable = showHome)
                    }
                    if (!pictureInPicture) TabSwipeLayer(tabSwipe)
                    if (floatingBars && !pictureInPicture && pageUrl != null) {
                        // Çubuk gizlenince sayfanın üstünde hiçbir şey kalmaz; sayfa aşağı kaydırılınca geri gelir. Kısa
                        // video akışında aşağı kaydırmak önceki videoyu açtığı için küçük bir tutamak bırakılır.
                        val handle by remember(dynamic) {
                            derivedStateOf { dynamic.feed && dynamic.heightPx > 0 && dynamic.offset >= dynamic.heightPx * 0.85f }
                        }
                        val gestures by components.extensions.pageGestures.collectAsState()
                        androidx.compose.animation.AnimatedVisibility(
                            visible = handle,
                            enter = androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.fadeOut(),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            com.gtarayici.browser.ui.components.FeedHandle(onClick = { dynamic.show() }, bottom = gestures.of(pageUrl).bottom.dp)
                        }
                    }
                    if (floatingBars && !pictureInPicture) {
                        Column(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .offset { IntOffset(0, dynamic.offset.roundToInt()) },
                        ) { bars() }
                    }
                }
                if (!fullscreen && !floatingBars) bars()
            }

            // Tam ekran sayfalar: tek, animasyonlu ve öngörülü geri hareketiyle uyumlu katman.
            OverlayHost(
                current = controller.overlay,
                none = Overlay.NONE,
                retained = controller.overlaysBelow,
                onBack = { controller.backFromOverlay() },
                // Görüntüleyici siyah zeminde, durum çubuğunun altına kadar çizilir.
                fullBleed = { it == Overlay.QR || it == Overlay.VIEWER || it == Overlay.VAULT },
                // Tüm tam ekran sayfalar ana sayfa ve sekmelerle aynı yumuşak duvar kâğıdının üstünde durur.
                backdrop = { true },
                motion = {
                    when (it) {
                        Overlay.TABS -> tabsMotion.motion()
                        Overlay.SEARCH -> com.gtarayici.browser.ui.navigation.PageMotion.Rise
                        else -> com.gtarayici.browser.ui.navigation.PageMotion.Side
                    }
                },
                // Kilit ekranı açıkken alttaki sayfa ekran okuyucuya görünmesin.
                modifier = Modifier.semantics { if (lockKey != null) hideFromAccessibility() },
            ) { page ->
                OverlayPage(page, controller, pageUrl, private, searchEngine, profileTabs, selectedTabId)
            }

            if (controller.onboarding && !pictureInPicture) {
                OnboardingScreen(
                    onDone = { controller.finishOnboarding() },
                    onSearch = {
                        controller.finishOnboarding()
                        controller.open(Overlay.SEARCH)
                    },
                    onGuide = {
                        controller.finishOnboarding()
                        controller.open(Overlay.GUIDE)
                    },
                )
            }

            CrashPrompt(controller, blocked = lockKey != null || controller.onboarding || pictureInPicture)

            if (lockKey == null && !pictureInPicture) com.gtarayici.browser.ui.screens.settings.BridgeAskDialog()

            if (lockKey != null && !pictureInPicture) LockOverlay(lockKey, profile.name, controller)

            val videoOnPage = com.gtarayici.browser.ui.components.rememberVideoOnPage(selectedTabId, pageUrl.orEmpty())
            BrowserSheets(
                controller,
                menuState = {
                    MenuState(
                        hasPage = pageUrl != null,
                        canGoBack = current?.canGoBack == true,
                        canGoForward = current?.canGoForward == true,
                        loading = current?.loading == true,
                        bookmarked = bookmarked,
                        desktopMode = current?.desktopMode == true,
                        isYouTubeVideo = pageUrl?.let(YouTubeDownloader::isVideoPage) == true,
                        hasVideo = videoOnPage,
                        ownPlayer = components.settings.ownPlayer.value,
                        playlistUrl = pageUrl?.let { url ->
                            when {
                                YouTubeDownloader.isPlaylistPage(url) && !YouTubeDownloader.isVideoPage(url) -> url
                                else -> YouTubeDownloader.playlistUrl(url)
                            }
                        },
                        installableWebApp = current?.hasManifest == true && components.webAppUseCases.isInstallable(),
                        extensionActions = emptyList(),
                        readerActive = current?.readerActive == true,
                        canTranslate = translationSupported && current?.readerActive != true,
                        offerTranslate = current?.offerTranslate == true || current?.translated == true,
                        // Okuma görünümünde adres eklentinin iç sayfasıdır; özgün adres gösterilir.
                        url = (current?.readerUrl?.takeIf { current.readerActive } ?: pageUrl).orEmpty(),
                        title = components.store.state.selectedTab?.content?.title.orEmpty(),
                        private = private,
                        saved = pageUrl != null && com.gtarayici.browser.reading.SavedPages.isSaved(pageUrl),
                        kind = com.gtarayici.browser.ui.components.PageKind.of(
                            components.extensions.pageGestures.value.kindOf(pageUrl),
                            readable = current?.readerable == true,
                            video = videoOnPage || pageUrl?.let(YouTubeDownloader::isVideoPage) == true,
                            installable = current?.hasManifest == true,
                        ),
                        hasApp = pageUrl != null && components.externalApps.targetFor(pageUrl) != null,
                    )
                },
                installable = current?.hasManifest == true,
                selectedTabId = selectedTabId,
            )

            if (!pictureInPicture) com.gtarayici.browser.ui.components.TorSwitchDialog()
            if (!pictureInPicture) com.gtarayici.browser.ui.screens.UnlockDialog()

            if (!pictureInPicture) {
                MessageHost(
                    messenger,
                    // Yüzen "Yeni sekme/Ekle" düğmesi olan sayfalarda mesaj düğmenin üstünde durur (M3: snackbar FAB'ı örtmez).
                    Modifier.align(Alignment.BottomCenter).systemBarsPadding().imePadding().padding(
                        bottom = if (controller.overlay in PAGES_WITH_FAB) 88.dp else 72.dp,
                    ),
                )
            }

            if (miniPlayer != null && !pictureInPicture && lockKey == null && !controller.onboarding) {
                com.gtarayici.browser.ui.components.MiniPlayerWindow(miniPlayer) { tabId ->
                    controller.closeOverlay()
                    components.tabsUseCases.selectTab(tabId)
                }
            }

            // Küçük pencerede yalnızca video (Gecko'nun kopyaladığı PiP oturumu) gösterilir.
            if (pipView != null) {
                AndroidView(factory = { pipView }, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Yüzen eylem düğmesi (AddFab) olan tam ekran sayfalar. */
private val PAGES_WITH_FAB = setOf(Overlay.TABS, Overlay.VPN, Overlay.PROFILES)

/** Kapanan sayfanın hareketi bu sürede biter. */
private const val HOME_THAW_MS = 500L
