package com.gtarayici.browser

import androidx.core.content.edit
import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.gtarayici.browser.search.ExternalUrls
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.BrowserApp
import com.gtarayici.browser.ui.BrowserController
import com.gtarayici.browser.ui.Overlay
import com.gtarayici.browser.ui.components.ScrollTrackingLayout
import android.content.res.Configuration
import com.gtarayici.browser.ui.feedback.UiText
import mozilla.components.browser.thumbnails.BrowserThumbnails
import mozilla.components.browser.thumbnails.facts.BrowserThumbnailsFacts
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import mozilla.components.feature.contextmenu.ContextMenuFeature
import mozilla.components.feature.downloads.DownloadsFeature
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.readerview.ReaderViewFeature
import mozilla.components.feature.session.FullScreenFeature
import mozilla.components.feature.session.SessionFeature
import mozilla.components.feature.session.SwipeRefreshFeature
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.lib.state.ext.flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.support.base.feature.PermissionsFeature
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper

class BrowserActivity : AppCompatActivity() {
    private val components by lazy { applicationContext.components }
    private lateinit var engineView: EngineView
    private lateinit var controller: BrowserController

    private var fullscreen by mutableStateOf(false)
    private var inPictureInPicture by mutableStateOf(false)
    private lateinit var pip: com.gtarayici.browser.media.PipController
    private lateinit var miniPlayer: com.gtarayici.browser.media.InAppMiniPlayer

    private val sessionFeature = ViewBoundFeatureWrapper<SessionFeature>()
    private val fullScreenFeature = ViewBoundFeatureWrapper<FullScreenFeature>()
    private val downloadsFeature = ViewBoundFeatureWrapper<DownloadsFeature>()
    private val promptFeature = ViewBoundFeatureWrapper<PromptFeature>()
    private val contextMenuFeature = ViewBoundFeatureWrapper<ContextMenuFeature>()
    private val sitePermissionsFeature = ViewBoundFeatureWrapper<SitePermissionsFeature>()
    private val thumbnailsFeature = ViewBoundFeatureWrapper<BrowserThumbnails>()
    private val readerViewFeature = ViewBoundFeatureWrapper<ReaderViewFeature>()
    private val swipeRefreshFeature = ViewBoundFeatureWrapper<SwipeRefreshFeature>()

    /** Motor görünümünü saran "aşağı çekerek yenile" kabı. */
    private lateinit var swipeRefresh: com.gtarayici.browser.ui.components.PullToRefreshLayout

    /** Kaydırmayı izleyip adres çubuğunu gizleyen/gösteren en dış kap. */
    private lateinit var scrollContainer: ScrollTrackingLayout
    private lateinit var pageLock: com.gtarayici.browser.media.PipSizeLock

    /** Ekran kapanınca kilitli profiller ve gizli sekmeler hemen kilitlenir (küçük pencere açık olsa bile). */
    private val screenOffReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) components.appLock.lockAll()
        }
    }

    private var pendingPermissionFeature: (() -> PermissionsFeature?)? = null
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val feature = pendingPermissionFeature?.invoke() ?: return@registerForActivityResult
            pendingPermissionFeature = null
            feature.onPermissionsResult(
                result.keys.toTypedArray(),
                result.values.map { if (it) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED }
                    .toIntArray(),
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.gtarayici.browser.ui.AppIcon.opened()

        controller = BrowserController(this, components) {
            thumbnailsFeature.get()?.requestScreenshot(BrowserThumbnailsFacts.CaptureAttemptedTriggers.TAB_COUNTER_CLICK)
        }
        // Ana motor görünümünün arkasında, başka sekmeye geçilince videosu küçük pencerede süren sayfa çizilir.
        val keeperHolder = android.widget.FrameLayout(this)
        val gecko = components.engine.createView(this)
        com.gtarayici.browser.engine.SurfaceRelay.install(gecko.asView())
        components.accessibilityGate.watch(gecko.asView())
        miniPlayer = com.gtarayici.browser.media.InAppMiniPlayer(this, components, keeperHolder, mainView = { gecko.asView() })
        engineView = com.gtarayici.browser.media.SwitchAwareEngineView(gecko) { if (::miniPlayer.isInitialized) miniPlayer else null }
        engineView.setActivityContext(this)
        swipeRefresh = com.gtarayici.browser.ui.components.PullToRefreshLayout(this).apply {
            addView(engineView.asView(), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        applyRefreshColors()
        controller.dynamicToolbar.engineView = engineView
        // Seçili yazının çubuğunda "Vurgula"; gizli sekmede kayıt tutulmadığı için görünmez.
        engineView.selectionActionDelegate = com.gtarayici.browser.marks.MarkSelectionAction(
            getString(R.string.marks_action),
            available = { controller.selectedTab?.let { !it.content.private && !it.readerState.active && ExternalUrls.isAllowed(it.content.url) } == true },
            onMark = controller::markSelection,
        )
        controller.watch.askNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        controller.captureScreenshot = { onResult -> engineView.captureThumbnail { onResult(it) } }
        val pageStack = android.widget.FrameLayout(this).apply {
            addView(keeperHolder, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(swipeRefresh, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        pageLock = com.gtarayici.browser.media.PipSizeLock(this, pageStack) { isInPictureInPictureMode }
        scrollContainer = ScrollTrackingLayout(this, engineView, controller.dynamicToolbar, pageLock, swipeRefresh) { currentGesture().pull }
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            com.gtarayici.browser.ui.components.ReadableContextMenuTitle, false,
        )
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            com.gtarayici.browser.ui.components.PermissionPromptLook, false,
        )
        setupFeatures()
        com.gtarayici.browser.diagnostics.StartupTimer.watch(this, components.store, lifecycleScope)
        // Tam ekran videoda ekran videonun yönüne döner (yatay video → yatay, dikey video → dikey).
        lifecycle.addObserver(mozilla.components.feature.media.fullscreen.MediaSessionFullscreenFeature(this, components.store, null))
        lifecycleScope.launch {
            components.settings.pullToRefresh.collect { updatePullToRefresh() }
        }

        // Video başka bir sekmede arka planda sürüyorsa sistem penceresi de onu gösterir.
        pip = com.gtarayici.browser.media.PipController(
            this,
            components,
            engineView = { miniPlayer.backgroundSourceView() ?: engineView.asView() },
            backgroundTab = { miniPlayer.backgroundTabId },
        ).also {
            it.sizeLock = pageLock
            it.start()
        }
        miniPlayer.start()
        // Gizli sekmeden normal sekmeye geçer geçmez gizli sekmeler yeniden kilitlenir.
        com.gtarayici.browser.engine.LocalNetworkPermission(this) { components.sessionUseCases.reload() }
            .watch(components.store.flow().map { it.selectedTab?.content?.url })
        lifecycleScope.launch {
            inPrivateArea().combine(components.settings.lockPrivateOnLeave) { inPrivate, onLeave -> !inPrivate && onLeave }
                .distinctUntilChanged()
                .collectLatest { left ->
                    if (!left) return@collectLatest
                    // Yeni gizli sekme açılırken sekmeler sayfası kapanır, sekme hemen ardından seçilir; arası çıkış sayılmaz.
                    kotlinx.coroutines.delay(PRIVATE_SWITCH_MS)
                    components.appLock.lock(com.gtarayici.browser.security.AppLock.PRIVATE)
                }
        }
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        lifecycleScope.launch {
            androidx.compose.runtime.snapshotFlow { controller.overlay }
                .collect { miniPlayer.setOverlayOpen(it != Overlay.NONE) }
        }
        com.gtarayici.browser.media.BackgroundPlayGuard(this, components).start()
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                components.webPlayer.downloadRequest.collect { video ->
                    // Yüklü web uygulamasından açılan videonun isteğini kendi ekranı karşılar.
                    if (video == null || components.store.state.tabs.none { it.id == video.tabId }) return@collect
                    components.webPlayer.downloadHandled()
                    components.tabsUseCases.selectTab(video.tabId)
                    if (com.gtarayici.browser.youtube.YouTubeDownloader.isVideoPage(video.pageUrl)) controller.openYouTubeDownload() else controller.openPlayingVideoDownload()
                }
            }
        }
        // Ekran görüntüsü ve "son uygulamalar" önizlemesi engeli (FLAG_SECURE):
        // - Gizli kasa ve kayıtlı parolalar ekranı her zaman korunur.
        // - Gizli sekmeler, ayar açıksa korunur (ayar değişince uygulamayı yeniden başlatmadan uygulanır).
        // Ayar kapalıyken ekran görüntüsü alınabilir, ama son uygulamalarda gizli sekme yine görünmez (bkz. RecentsPrivacy).
        val recents = com.gtarayici.browser.security.RecentsPrivacy(this)
        lifecycleScope.launch {
            val privateSelected = inPrivateArea()
            val sensitiveOverlay = androidx.compose.runtime.snapshotFlow { controller.overlay }
                .map { it == Overlay.VAULT || it == Overlay.PASSWORDS || it == Overlay.FORMS }
                .distinctUntilChanged()
            kotlinx.coroutines.flow.combine(
                components.settings.securePrivateTabs,
                privateSelected,
                sensitiveOverlay,
            ) { securePrivate, isPrivate, sensitive -> (sensitive || (securePrivate && isPrivate)) to (sensitive || isPrivate) }
                .distinctUntilChanged()
                .collect { (secure, hidden) -> recents.update(secure, hidden) }
        }

        setContent {
            BrowserApp(
                controller,
                scrollContainer,
                fullscreen || inPictureInPicture,
                inPictureInPicture,
                pipView = pip.pipView,
                miniPlayer = miniPlayer,
            )
        }

        onBackPressedDispatcher.addCallback(this) {
            val handled = fullScreenFeature.onBackPressed() || promptFeature.onBackPressed() || controller.handleBack()
            if (!handled) {
                // Geri tuşuyla arka plana alınmak bir uygulama geçişi değildir.
                pip.noteOwnLaunch()
                moveTaskToBack(true)
            }
        }

        if (savedInstanceState == null) handleIntent(intent)
        controller.onboarding = BrowserController.needsOnboarding(getSharedPreferences("gtarayici_state", MODE_PRIVATE))
        // Bildirim izni tanıtımın üstünde açılmasın: tanıtım varsa bittikten sonra sorulur.
        controller.onOnboardingFinished = { requestNotificationPermissionOnce() }
        if (!controller.onboarding) requestNotificationPermissionOnce()
        // Güncelleme denetimi ağ kullanır; açılıştaki sayfa yüklemesiyle yarışmasın.
        window.decorView.postDelayed({ components.updater.checkIfDue() }, UPDATE_CHECK_DELAY_MS)
    }

    /** "Aşağı çekerek yenile" göstergesi uygulamanın renklerini kullanır. */
    private fun applyRefreshColors() {
        val color = { attr: Int -> MaterialColors.getColor(this, attr, 0xFF00696D.toInt()) }
        swipeRefresh.setColorSchemeColors(color(androidx.appcompat.R.attr.colorPrimary))
        swipeRefresh.setProgressBackgroundColorSchemeColor(color(com.google.android.material.R.attr.colorSurfaceContainerHigh))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Tema değişince AppCompat temayı baştan uygular; telefonun duvar kâğıdı renkleri yeniden eklenir.
        com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this)
        if (::swipeRefresh.isInitialized) applyRefreshColors()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (::pip.isInitialized) pip.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        engineView.setActivityContext(null)
        uprightReturn.cancel()
        pip.stop()
        runCatching { unregisterReceiver(screenOffReceiver) }
        // "Kapanınca sil": süreç bir indirme ya da hizmet yüzünden yaşamayı sürdürürse temizlik hemen yapılır; süreç de
        // kapandıysa sonraki açılışta (sayfalar yüklenmeden) yapılır. Arkada çalan ses kesilmez.
        val playing = components.store.state.tabs.any {
            it.mediaSessionState?.playbackState == mozilla.components.concept.engine.mediasession.MediaSession.PlaybackState.PLAYING
        }
        if (isFinishing && !com.gtarayici.browser.ui.AppIcon.switching && components.settings.wipeOnExit.value && !playing) {
            components.applicationScope.launch { components.wiper.wipe() }
        }
    }

    /** Uygulamadan ayrılırken video oynuyorsa resim içinde resme geçilir. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        pip.onUserLeaveHint()
    }

    /** Sayfada başlayan video, bu ekran öndeyken uygulamanın oynatıcısında açılır. */
    private val playerHost by lazy {
        com.gtarayici.browser.player.WebPlayer.Host(this, pip, { controller.selectedTab?.id }) {
            controller.overlay != Overlay.NONE || controller.onboarding || inPictureInPicture
        }
    }

    override fun onPause() {
        super.onPause()
        if (!behindPlayer && components.webPlayer.current.value != null) {
            behindPlayer = true
            uprightReturn.entered()
        }
        components.webPlayer.detach(playerHost)
    }

    /** Üstte kendi oynatıcımız açıldı: orada ekran yana çevrilmiş olabilir, dönünce dikliğe bakılır. */
    private var behindPlayer = false

    override fun onResume() {
        super.onResume()
        if (behindPlayer) {
            behindPlayer = false
            uprightReturn.left()
        }
        components.webPlayer.attach(playerHost)
        if (::controller.isInitialized) controller.resumePendingWebApkInstall()
        components.sync.syncSoon()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (::pip.isInitialized) pip.onTopResumedChanged(isTopResumedActivity)
    }

    /** Gizli sekme açık ya da sekmeler sayfasının gizli bölümünde: orada son sekme kapatılınca da gizli bölümden çıkılmış olmaz. */
    /** Bir sekmenin iletisi (alert, confirm, prompt) başka sekmeye geçilince onun üstünde kalmaz; sayfa da takılmaz. */
    private fun dismissPromptsOnSwitch(store: mozilla.components.browser.state.store.BrowserStore) {
        lifecycleScope.launch {
            var previous = store.state.selectedTabId
            store.flow().map { it.selectedTabId }.distinctUntilChanged().collect { selected ->
                val left = previous
                previous = selected
                if (left == null || left == selected) return@collect
                val open = store.state.tabs.firstOrNull { it.id == left }?.content?.promptRequests.orEmpty()
                open.filter { it is PromptRequest.Alert || it is PromptRequest.Confirm || it is PromptRequest.TextPrompt }.forEach { request ->
                    (request as PromptRequest.Dismissible).onDismiss()
                    store.dispatch(ContentAction.ConsumePromptRequestAction(left, request))
                }
                val dialog = supportFragmentManager.findFragmentByTag("mozac_feature_prompt_dialog") as? androidx.fragment.app.DialogFragment
                if (dialog?.arguments?.getString("KEY_SESSION_ID") == left) dialog?.dismissAllowingStateLoss()
            }
        }
    }

    private fun inPrivateArea(): Flow<Boolean> = components.store.flow()
        .map { state -> state.selectedTab?.content?.private == true }
        .combine(androidx.compose.runtime.snapshotFlow { controller.privateSection }) { selected, section -> selected || section }
        .distinctUntilChanged()

    /** Uygulamanın kendi açtığı ekranlar (paylaşım, dosya seçici…) PiP'i tetiklemesin. */
    @Deprecated("Tüm ekran açma çağrıları buradan geçer.")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (::pip.isInitialized) pip.noteOwnLaunch()
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPictureInPicture = isInPictureInPictureMode
        updatePullToRefresh()
        // Uygulama içi pencere sistem penceresine yer açar (aynı video ikisinde birden kopyalanamaz).
        if (isInPictureInPictureMode) miniPlayer.setSystemPip(true)
        pip.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) miniPlayer.setSystemPip(false)
        // Küçük pencere kapatıldıysa uygulama arka plandadır: kilitler yeniden devreye girer.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            components.appLock.lockAll()
        }
    }

    override fun onStart() {
        super.onStart()
        components.webPlayer.browserVisible = true
        components.privateTabs.visible = true
    }

    /** Uygulama arka plana geçince kilitli profiller ve gizli sekmeler yeniden kilitlenir. */
    override fun onStop() {
        super.onStop()
        components.webPlayer.browserVisible = false
        components.privateTabs.visible = false
        // Üstte kendi oynatıcımız açıksa uygulamadan çıkılmamıştır; o kapanınca ya da arka plana geçince kilit onda.
        if (!isChangingConfigurations && !components.appLock.authenticating && !inPictureInPicture && !components.webPlayer.showing) {
            components.appLock.lockAll()
            components.fillGuard.forget()
            com.gtarayici.browser.ui.AppIcon.applyPending(this)
        }
    }

    @Deprecated("PromptFeature dosya seçici sonuçlarını bu yolla alır.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        promptFeature.onActivityResult(requestCode, data, resultCode)
    }

    private fun setupFeatures() {
        val view = engineView.asView()
        val store = components.store

        sessionFeature.set(
            feature = SessionFeature(
                store,
                components.sessionUseCases.goBack,
                components.sessionUseCases.goForward,
                engineView,
            ),
            owner = this,
            view = view,
        )

        fullScreenFeature.set(
            feature = FullScreenFeature(store, components.sessionUseCases, fullScreenChanged = ::onFullScreenChanged),
            owner = this,
            view = view,
        )

        downloadsFeature.set(
            feature = DownloadsFeature(
                applicationContext,
                store = store,
                useCases = components.downloadsUseCases,
                fragmentManager = supportFragmentManager,
                downloadFileUtils = components.downloadFileUtils,
                // Sayfadaki indirme bağlantıları çok bağlantılı kuyrukla indirilir.
                downloadManager = com.gtarayici.browser.downloads.manager.FastDownloadManager(components.downloadQueue, store),
                customFirstPartyDownloadDialog = { state, _, accept, cancel, _ ->
                    controller.askDownload(state.value, accept = { accept.value(state.value) }, cancel = { cancel.value() })
                },
                dismissCustomFirstPartyDownloadDialog = { controller.downloadPrompt = null },
                fileHasNotEnoughStorageDialog = {
                    components.messenger.error(UiText.res(R.string.download_no_space, it.value))
                },
                onNeedToRequestPermissions = { requestPermissionsFor(downloadsFeature, it) },
            ),
            owner = this,
            view = view,
        )

        promptFeature.set(
            feature = PromptFeature(
                activity = this,
                store = store,
                fragmentManager = supportFragmentManager,
                tabsUseCases = components.tabsUseCases,
                fileUploadsDirCleaner = components.fileUploadsDirCleaner,
                isSuggestEmailMaskEnabled = { false },
                isEmailMaskFeatureEnabled = { false },
                // Parola kaydetme ve doldurma (bkz. passwords/).
                loginValidationDelegate = components.geckoLogins.validation,
                isLoginAutofillEnabled = { components.settings.autofillPasswords.value },
                isSaveLoginEnabled = { components.settings.savePasswords.value },
                loginExceptionStorage = components.geckoLogins.exceptions,
                loginDelegate = object : mozilla.components.feature.prompts.login.LoginDelegate {
                    override val loginPickerView = controller.loginPicker
                    override val onManageLogins: () -> Unit = { controller.open(com.gtarayici.browser.ui.Overlay.PASSWORDS) }
                },
                // Adres ve kart doldurma (bkz. autofill/). Kaydetme sorusunu uygulamanın kendi sayfası gösterir.
                isAddressAutofillEnabled = { components.settings.autofillAddresses.value },
                isCreditCardAutofillEnabled = { components.settings.autofillCards.value },
                addressDelegate = object : mozilla.components.feature.prompts.address.AddressDelegate {
                    override val addressPickerView = controller.addressPicker
                    override val onManageAddresses: () -> Unit = { controller.open(Overlay.FORMS) }
                },
                creditCardDelegate = object : mozilla.components.feature.prompts.creditcard.CreditCardDelegate {
                    override val creditCardPickerView = controller.cardPicker
                    override val onManageCreditCards: () -> Unit = { controller.open(Overlay.FORMS) }

                    // Kart, ancak kilit açılınca sayfaya yazılır.
                    override val onSelectCreditCard: () -> Unit = {
                        components.appLock.authenticate(this@BrowserActivity, com.gtarayici.browser.ui.screens.FORMS_LOCK_KEY, getString(R.string.forms_unlock_card)) { ok ->
                            promptFeature.get()?.onBiometricResult(ok)
                            val guid = controller.cardPicker.chosen
                            if (ok && guid != null) components.applicationScope.launch { components.forms.used(guid) }
                        }
                    }
                },
                onNeedToRequestPermissions = { requestPermissionsFor(promptFeature, it) },
            ),
            owner = this,
            view = view,
        )
        dismissPromptsOnSwitch(store)

        contextMenuFeature.set(
            feature = ContextMenuFeature(
                fragmentManager = supportFragmentManager,
                store = store,
                candidates = ContextMenuCandidate.defaultCandidates(
                    context = this,
                    tabsUseCases = components.tabsUseCases,
                    contextMenuUseCases = components.contextMenuUseCases,
                    snackBarParentView = view,
                    snackbarDelegate = com.gtarayici.browser.ui.components.MessengerSnackbar(components.messenger),
                    downloadsLocation = {
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
                    },
                ) + controller.imageText.menuItem(),
                engineView = engineView,
                useCases = components.contextMenuUseCases,
            ),
            owner = this,
            view = view,
        )

        thumbnailsFeature.set(
            feature = BrowserThumbnails(this, com.gtarayici.browser.thumbnails.SmallCaptureView(engineView), store),
            owner = this,
            view = view,
        )
        // Okuma görünümü kendi çizilmeden resmi alınıyordu; sekmeler ekranında kart boş kalıyordu.
        lifecycleScope.launch {
            store.flow().map { state -> state.selectedTab?.takeIf { it.readerState.active && !it.content.loading }?.id }
                .distinctUntilChanged()
                .collectLatest { id ->
                    if (id == null) return@collectLatest
                    kotlinx.coroutines.delay(READER_PAINT_MS)
                    thumbnailsFeature.get()?.requestScreenshot(BrowserThumbnailsFacts.CaptureAttemptedTriggers.EXTERNAL_REQUEST)
                }
        }

        swipeRefreshFeature.set(
            feature = SwipeRefreshFeature(store, components.sessionUseCases.reload, swipeRefresh),
            owner = this,
            view = view,
        )
        // Ekrana sığan kısa sayfada motor hareketi "işlenmedi" diye bildirir; orada da çekerek yenilenebilsin. Aynı bildirim
        // hareketi kendisi kullanan sayfalardan da gelir (Shorts): onlar yenilemeyi kapattığını eklentiyle bildirir.
        swipeRefresh.pageAllows = {
            val detail = engineView.getInputResultDetail()
            (detail.canOverscrollTop() || detail.isTouchUnhandled()) && currentGesture().pull
        }
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                store.flow().map { it.selectedTab?.content?.url },
                components.extensions.pageGestures,
            ) { url, gestures -> gestures.of(url).feed }.distinctUntilChanged().collectLatest { feed ->
                controller.dynamicToolbar.feed = feed
                if (!feed) return@collectLatest
                // Günlük sınır yalnızca akış ekrandayken sayar.
                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    components.settings.shortVideoLimit.collectLatest { limit ->
                        while (limit > 0) {
                            kotlinx.coroutines.delay(1_000)
                            components.shortVideoLimit.tick()
                        }
                    }
                }
            }
        }

        readerViewFeature.set(
            feature = ReaderViewFeature(this, components.engine, store, controller.readerControls),
            owner = this,
            view = view,
        )
        controller.readerFeature = { readerViewFeature.get() }

        sitePermissionsFeature.set(
            feature = SitePermissionsFeature(
                context = this,
                storage = components.permissionStorage,
                fragmentManager = supportFragmentManager,
                promptsStyling = SitePermissionsFeature.PromptsStyling(gravity = android.view.Gravity.BOTTOM, shouldWidthMatchParent = true),
                sitePermissionsRules = com.gtarayici.browser.sites.sitePermissionRules(components.dataSaver.active.value || components.batterySaver.active.value, store.state.selectedTab?.content?.private == true),
                onNeedToRequestPermissions = { requestPermissionsFor(sitePermissionsFeature, it) },
                onShouldShowRequestPermissionRationale = { shouldShowRequestPermissionRationale(it) },
                store = store,
                coroutineScope = components.applicationScope,
            ),
            owner = this,
            view = view,
        )
        // Veri ve pil tasarrufunda sessiz videolar da kendiliğinden oynamaz (izin verilen siteler hariç).
        lifecycleScope.launch {
            val private = store.flow().map { it.selectedTab?.content?.private == true }.distinctUntilChanged()
            combine(components.dataSaver.active, components.batterySaver.active, private) { data, battery, isPrivate ->
                com.gtarayici.browser.sites.sitePermissionRules(data || battery, isPrivate)
            }.collect { rules -> sitePermissionsFeature.get()?.sitePermissionsRules = rules }
        }
        // Yüksek yenileme hızlı ekranlarda pil tasarrufu sürerken 60 Hz yeter; 0 seçimi telefona bırakır.
        lifecycleScope.launch {
            components.batterySaver.active.collect { saving ->
                window.attributes = window.attributes.apply { preferredRefreshRate = if (saving) SAVING_HZ else 0f }
            }
        }
    }

    private fun currentGesture() =
        components.extensions.pageGestures.value.of(components.store.state.selectedTab?.content?.url)

    private fun <T> requestPermissionsFor(feature: ViewBoundFeatureWrapper<T>, permissions: Array<String>)
        where T : PermissionsFeature, T : mozilla.components.support.base.feature.LifecycleAwareFeature {
        pendingPermissionFeature = { feature.get() }
        permissionLauncher.launch(permissions)
    }

    /** Tam ekranda ve küçük pencerede aşağı çekerek yenileme kapalıdır (video hareketleriyle çakışmasın). */
    private fun updatePullToRefresh() {
        swipeRefresh.isEnabled = components.settings.pullToRefresh.value && !fullscreen && !inPictureInPicture
    }

    /** Tam ekranda ekranı videonun yönüne biz döndürdük mü (çıkınca geri bırakmak için). */
    private var rotatedForVideo = false
    private val uprightReturn = com.gtarayici.browser.media.UprightReturn(this)

    /**
     * Sayfa tam ekrana geçince oynayan video varsa ekran videonun yönüne döner. Motorun kendi döndürmesi yalnızca video
     * öğesinin kendisi tam ekrana alınınca çalışır; birçok site (özellikle gömülü oynatıcılar) oynatıcının kapsayıcısını
     * tam ekrana alır ve ekran dönmez.
     */
    private fun rotateForVideo() {
        val tab = components.store.state.selectedTab ?: return
        val media = tab.mediaSessionState ?: return
        val natural = components.extensions.videoRectFor(tab.content.url)?.takeIf { it.naturalWidth > 0 && it.naturalHeight > 0 }
        val (w, h) = natural?.let { it.naturalWidth.toLong() to it.naturalHeight.toLong() }
            ?: media.elementMetadata?.let { it.width to it.height }
            ?: (0L to 0L)
        requestedOrientation = if (w > 0 && h > w) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        rotatedForVideo = true
    }

    private fun onFullScreenChanged(enabled: Boolean) {
        fullscreen = enabled
        updatePullToRefresh()
        miniPlayer.setFullscreen(enabled)
        if (enabled) {
            components.store.state.selectedTab?.let { components.fullscreenNotice.show(it.content.url) }
            uprightReturn.entered()
            rotateForVideo()
            // Video bilgisi (boyut) tam ekrana geçişten biraz sonra gelebilir: bir kez daha bakılır.
            window.decorView.postDelayed({ if (fullscreen) rotateForVideo() }, 800)
        } else {
            if (rotatedForVideo) {
                rotatedForVideo = false
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            // Ekranı bazen motorun kendisi döndürür; çıkışta dikliğe dönüş her iki durumda da gerekir.
            uprightReturn.left()
        }
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** Diğer uygulamalardan gelen bağlantı, arama ve paylaşımları yeni sekmede açar. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // Site bildirimine dokunuldu.
        if (components.siteNotifications.onIntent(this, intent, controller::selectTab) { controller.loadExternalUrl(it, private = false) }) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                // Yalnızca web adresleri: açık bir niyetle (explicit intent) gelen file://, about:, javascript:,
                // resource: gibi adresler başka bir uygulamanın tarayıcıya yerel dosya ya da ayar sayfası
                // açtırmasına yol açardı.
                val url = intent.dataString?.takeIf { ExternalUrls.isAllowed(it) } ?: return
                controller.loadExternalUrl(url, private = false)
            }
            ACTION_OPEN_DOWNLOADS -> controller.open(Overlay.DOWNLOADS)
            ACTION_OPEN_VPN -> controller.open(Overlay.VPN)
            ACTION_OPEN_BRIDGE -> controller.openSettings(com.gtarayici.browser.ui.screens.settings.SettingsPage.BRIDGE)
            ACTION_OPEN_WATCHED -> {
                val id = intent.getStringExtra(EXTRA_WATCH_ID)
                lifecycleScope.launch {
                    components.pageWatcher.reload()
                    val page = components.pageWatcher.pages.value.firstOrNull { it.id == id }
                    if (page != null) controller.openWatched(page) else controller.open(Overlay.WATCH)
                }
            }
            ACTION_OPEN_READING -> controller.open(Overlay.READING)
            ACTION_NEW_TAB -> {
                // Ana ekrandan her arayışta boş bir sekme daha birikmesin: açık boş sekme varsa o kullanılır.
                val tab = components.store.state.selectedTab
                val blank = tab != null && !tab.content.private && tab.content.url == "about:blank" &&
                    tab.contextId == components.profiles.activeProfile.contextId
                if (blank) controller.open(Overlay.SEARCH) else controller.newTab(private = false)
            }
            ACTION_NEW_PRIVATE_TAB -> controller.newTab(private = true)
            ACTION_SCAN_QR -> controller.openQrScanner()
            Intent.ACTION_WEB_SEARCH -> {
                val query = intent.getStringExtra(SearchManager.QUERY) ?: return
                controller.loadUrl(components.settings.searchEngine.value.searchUrl(query), inNewTab = true)
            }
            Intent.ACTION_SEND, Intent.ACTION_PROCESS_TEXT -> {
                val extra = if (intent.action == Intent.ACTION_SEND) Intent.EXTRA_TEXT else Intent.EXTRA_PROCESS_TEXT
                val text = intent.getCharSequenceExtra(extra)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return
                // Adres çubuğuna yazılmış gibi çözülür ("ornek.com:8080" da adrestir); web adresi değilse
                // (ör. file:// ya da about:config) açılmaz, aranır.
                val engine = components.settings.searchEngine.value
                val url = UrlInput.toLoadableUrl(text, engine).takeIf { ExternalUrls.isAllowed(it) } ?: engine.searchUrl(text)
                controller.loadExternalUrl(url)
            }
        }
    }

    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        // İlk açılışta sorulur. Kullanıcı "İzin verme" dediyse ama Android yeniden sormaya izin veriyorsa, sonraki bir
        // açılışta bir kez daha sorulur (indirme ve VPN bildirimleri bu izne bağlı). Toplam en çok 2 kez.
        val prefs = getSharedPreferences("gtarayici_state", MODE_PRIVATE)
        val asked = prefs.getInt("asked_notifications_count", if (prefs.getBoolean("asked_notifications", false)) 1 else 0)
        if (asked >= 2) return
        if (asked == 1 && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) return
        // İkinci soru hemen sonraki açılışta gelmez.
        val now = System.currentTimeMillis()
        if (asked == 1 && now - prefs.getLong("asked_notifications_at", 0) < 3 * 24 * 60 * 60 * 1000L) return
        prefs.edit { putInt("asked_notifications_count", asked + 1).putLong("asked_notifications_at", now) }
        registerNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val registerNotificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    companion object {
        private const val SAVING_HZ = 60f
        private const val PRIVATE_SWITCH_MS = 700L
        const val ACTION_OPEN_DOWNLOADS = "com.gtarayici.browser.OPEN_DOWNLOADS"
        const val ACTION_OPEN_VPN = "com.gtarayici.browser.OPEN_VPN"
        const val ACTION_OPEN_BRIDGE = "com.gtarayici.browser.OPEN_BRIDGE"
        const val ACTION_OPEN_WATCHED = "com.gtarayici.browser.OPEN_WATCHED"
        const val EXTRA_WATCH_ID = "izlenen"
        const val ACTION_OPEN_READING = "com.gtarayici.browser.OPEN_READING"
        const val ACTION_NEW_TAB = "com.gtarayici.browser.NEW_TAB"
        const val ACTION_NEW_PRIVATE_TAB = "com.gtarayici.browser.NEW_PRIVATE_TAB"
        const val ACTION_SCAN_QR = "com.gtarayici.browser.SCAN_QR"
        private const val UPDATE_CHECK_DELAY_MS = 8_000L
        private const val READER_PAINT_MS = 900L
    }
}
