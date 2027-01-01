package com.gtarayici.browser.webapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gtarayici.browser.sites.switchDesktop
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.media.PipController
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.downloads.manager.FastDownloadManager
import com.gtarayici.browser.player.WebPlayer
import com.gtarayici.browser.ui.components.DownloadConfirmSheet
import com.gtarayici.browser.ui.components.DownloadPrompt
import com.gtarayici.browser.ui.components.FindInPageBar
import com.gtarayici.browser.ui.components.PageDownloadsSheet
import com.gtarayici.browser.ui.components.PlaylistSheet
import com.gtarayici.browser.ui.components.SpeakerBar
import com.gtarayici.browser.ui.components.observe
import com.gtarayici.browser.ui.controller.ReadingController
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.MessageHost
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.components.rememberVideoOnPage
import com.gtarayici.browser.ui.components.YouTubeDownloadSheet
import com.gtarayici.browser.youtube.YouTubeDownloader
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import mozilla.components.browser.state.selector.findCustomTab
import mozilla.components.lib.state.ext.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.DownloadsFeature
import mozilla.components.concept.engine.EngineView
import mozilla.components.feature.intent.ext.getSessionId
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.feature.pwa.feature.WebAppActivityFeature
import mozilla.components.feature.session.FullScreenFeature
import mozilla.components.feature.session.SessionFeature
import mozilla.components.support.base.feature.LifecycleAwareFeature
import mozilla.components.support.base.feature.PermissionsFeature
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper

/**
 * Ana ekrana yüklenen web uygulamalarını (PWA) kendi penceresinde, tarayıcı arayüzü olmadan çalıştırır.
 * Her web uygulaması son kullanılanlar listesinde ayrı bir uygulama gibi görünür.
 */
class WebAppActivity : AppCompatActivity() {
    private val components by lazy { applicationContext.components }
    private lateinit var engineView: EngineView
    private var tabId: String? = null
    private var fullscreen by mutableStateOf(false)
    private val uprightReturn = com.gtarayici.browser.media.UprightReturn(this)
    private var inPip by mutableStateOf(false)
    private var pip: PipController? = null
    /** İndirme penceresi açıkken indirilecek video sayfası */
    private var downloadUrl by mutableStateOf<String?>(null)
    private var playlistUrl by mutableStateOf<String?>(null)
    private var assistantOpen by mutableStateOf(false)
    private var filesOpen by mutableStateOf(false)
    private var filesMediaOnly by mutableStateOf(false)
    private var findOpen by mutableStateOf(false)
    private var downloadPrompt by mutableStateOf<DownloadPrompt?>(null)

    private val loginPicker = com.gtarayici.browser.ui.components.LoginPickerState()
    private val addressPicker = com.gtarayici.browser.ui.components.FormPickerState<mozilla.components.concept.storage.Address> { it.guid }
    private val cardPicker = com.gtarayici.browser.ui.components.FormPickerState<mozilla.components.concept.storage.CreditCardEntry> { it.guid }

    private val sessionFeature = ViewBoundFeatureWrapper<SessionFeature>()
    private val promptFeature = ViewBoundFeatureWrapper<PromptFeature>()
    private val sitePermissionsFeature = ViewBoundFeatureWrapper<SitePermissionsFeature>()
    private val downloadsFeature = ViewBoundFeatureWrapper<DownloadsFeature>()
    private val fullScreenFeature = ViewBoundFeatureWrapper<FullScreenFeature>()

    private var pendingPermissions: (() -> PermissionsFeature?)? = null
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            pendingPermissions?.invoke()?.onPermissionsResult(
                result.keys.toTypedArray(),
                result.values.map { if (it) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED }.toIntArray(),
            )
            pendingPermissions = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val id = intent.getSessionId()?.takeIf { components.store.state.findCustomTab(it) != null }
            ?: run { if (components.webAppIntentProcessor.process(intent)) intent.getSessionId() else null }
        if (id == null) {
            // Bilinmeyen web uygulaması: normal tarayıcıda aç.
            intent.data?.let { startActivity(Intent(Intent.ACTION_VIEW, it, this, BrowserActivity::class.java)) }
            finish()
            return
        }
        tabId = id
        val manifest = components.store.state.findCustomTab(id)?.content?.webAppManifest

        engineView = components.engine.createView(this)
        engineView.setActivityContext(this)
        val view = engineView.asView()
        com.gtarayici.browser.engine.SurfaceRelay.install(view)
        components.accessibilityGate.watch(view)

        sessionFeature.set(
            SessionFeature(components.store, components.sessionUseCases.goBack, components.sessionUseCases.goForward, engineView, id),
            this,
            view,
        )
        com.gtarayici.browser.engine.LocalNetworkPermission(this) { components.sessionUseCases.reload(id) }
            .watch(components.store.flow().map { it.findCustomTab(id)?.content?.url })
        promptFeature.set(
            PromptFeature(
                activity = this,
                store = components.store,
                customTabId = id,
                fragmentManager = supportFragmentManager,
                tabsUseCases = components.tabsUseCases,
                fileUploadsDirCleaner = components.fileUploadsDirCleaner,
                isSuggestEmailMaskEnabled = { false },
                isEmailMaskFeatureEnabled = { false },
                // Parola, adres ve kart doldurma tarayıcıdaki gibi çalışır.
                loginValidationDelegate = components.geckoLogins.validation,
                isLoginAutofillEnabled = { components.settings.autofillPasswords.value },
                isSaveLoginEnabled = { components.settings.savePasswords.value },
                loginExceptionStorage = components.geckoLogins.exceptions,
                loginDelegate = object : mozilla.components.feature.prompts.login.LoginDelegate {
                    override val loginPickerView = loginPicker
                    override val onManageLogins: () -> Unit = ::openBrowser
                },
                isAddressAutofillEnabled = { components.settings.autofillAddresses.value },
                isCreditCardAutofillEnabled = { components.settings.autofillCards.value },
                addressDelegate = object : mozilla.components.feature.prompts.address.AddressDelegate {
                    override val addressPickerView = addressPicker
                    override val onManageAddresses: () -> Unit = ::openBrowser
                },
                creditCardDelegate = object : mozilla.components.feature.prompts.creditcard.CreditCardDelegate {
                    override val creditCardPickerView = cardPicker
                    override val onManageCreditCards: () -> Unit = ::openBrowser
                    override val onSelectCreditCard: () -> Unit = {
                        components.appLock.authenticate(this@WebAppActivity, com.gtarayici.browser.ui.screens.FORMS_LOCK_KEY, getString(R.string.forms_unlock_card)) { ok ->
                            promptFeature.get()?.onBiometricResult(ok)
                            val guid = cardPicker.chosen
                            if (ok && guid != null) components.applicationScope.launch { components.forms.used(guid) }
                        }
                    }
                },
                onNeedToRequestPermissions = { request(promptFeature, it) },
            ),
            this,
            view,
        )
        // Bildirim, kamera, mikrofon, konum izinleri tarayıcıdaki gibi sorulur. Önceden web uygulamalarında hiç sorulmuyordu.
        supportFragmentManager.registerFragmentLifecycleCallbacks(com.gtarayici.browser.ui.components.PermissionPromptLook, false)
        sitePermissionsFeature.set(
            SitePermissionsFeature(
                context = this,
                sessionId = id,
                storage = components.permissionStorage,
                fragmentManager = supportFragmentManager,
                promptsStyling = SitePermissionsFeature.PromptsStyling(gravity = android.view.Gravity.BOTTOM, shouldWidthMatchParent = true),
                sitePermissionsRules = com.gtarayici.browser.sites.sitePermissionRules(saving = false, private = false),
                onNeedToRequestPermissions = { request(sitePermissionsFeature, it) },
                onShouldShowRequestPermissionRationale = { shouldShowRequestPermissionRationale(it) },
                store = components.store,
                coroutineScope = components.applicationScope,
            ),
            this,
            view,
        )
        // İndirme bağlantıları ve "PDF kaydet", tarayıcıdaki gibi onay penceresiyle indirme yöneticisine gider.
        downloadsFeature.set(
            DownloadsFeature(
                applicationContext,
                store = components.store,
                useCases = components.downloadsUseCases,
                tabId = id,
                fragmentManager = supportFragmentManager,
                downloadFileUtils = components.downloadFileUtils,
                downloadManager = FastDownloadManager(components.downloadQueue, components.store),
                customFirstPartyDownloadDialog = { state, _, accept, cancel, _ -> ask(state.value, { accept.value(state.value) }, { cancel.value() }) },
                dismissCustomFirstPartyDownloadDialog = { downloadPrompt = null },
                fileHasNotEnoughStorageDialog = { components.messenger.error(UiText.res(R.string.download_no_space, it.value)) },
                onNeedToRequestPermissions = { request(downloadsFeature, it) },
            ),
            this,
            view,
        )
        fullScreenFeature.set(
            FullScreenFeature(components.store, components.sessionUseCases, tabId = id, fullScreenChanged = { enabled ->
                fullscreen = enabled
                if (enabled) components.store.state.findCustomTab(tabId.orEmpty())?.let { components.fullscreenNotice.show(it.content.url) }
                if (enabled) uprightReturn.entered() else uprightReturn.left()
                val insets = WindowCompat.getInsetsController(window, window.decorView)
                if (enabled) {
                    insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    insets.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    insets.show(WindowInsetsCompat.Type.systemBars())
                }
            }),
            this,
            view,
        )
        manifest?.let { lifecycle.addObserver(WebAppActivityFeature(this, components.icons, it)) }
        // Tam ekran videoda ekran videonun yönüne döner.
        lifecycle.addObserver(mozilla.components.feature.media.fullscreen.MediaSessionFullscreenFeature(this, components.store, tabId))
        val sizeLock = com.gtarayici.browser.media.PipSizeLock(this, view) { isInPictureInPictureMode }
        pip = PipController(this, components, fixedTabId = id, engineView = { view }).also {
            it.sizeLock = sizeLock
            it.start()
        }
        com.gtarayici.browser.media.BackgroundPlayGuard(this, components, fixedTabId = id).start()

        val scope = manifest?.scope ?: manifest?.startUrl
        val actions = actions(id, manifest?.startUrl)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                components.webPlayer.downloadRequest.collect { video ->
                    if (video?.tabId != id) return@collect
                    components.webPlayer.downloadHandled()
                    actions.downloadVideo()
                }
            }
        }
        setContent {
            val themeMode by components.settings.theme.collectAsState()
            val assistant by components.settings.videoDownloadButton.collectAsState()
            val url by components.store.observe { it.findCustomTab(id)?.content?.url.orEmpty() }
            val outOfScope = url.isNotBlank() && !WebAppScope.contains(scope, url)
            GTarayiciTheme(mode = themeMode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxSize().then(if (fullscreen || inPip) Modifier else Modifier.systemBarsPadding()).imePadding()) {
                        if (outOfScope && !fullscreen && !inPip) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
                                    Text(
                                        UrlInput.displayUrl(url),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { openInBrowser(url) }) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.webapp_open_in_browser))
                                    }
                                }
                            }
                        }
                        AndroidView(factory = { sizeLock }, modifier = Modifier.fillMaxWidth().weight(1f))
                        if (findOpen && !fullscreen && !inPip) FindInPageBar(id, ::closeFind)
                        if (!inPip && !fullscreen) {
                            com.gtarayici.browser.ui.components.LoginPickerBar(loginPicker)
                            com.gtarayici.browser.ui.components.AddressPickerBar(addressPicker)
                            com.gtarayici.browser.ui.components.CardPickerBar(cardPicker)
                            SpeakerBar(components.speaker)
                        }
                    }
                    // Adres çubuğu ve menü olmadığından tarayıcının özelliklerine küçük bir düğmeden ulaşılır.
                    val hasVideo = rememberVideoOnPage(id, url)
                    AssistantButton(
                        visible = assistant && !fullscreen && !inPip && !assistantOpen && !findOpen,
                        found = hasVideo,
                        onClick = { assistantOpen = true },
                        modifier = Modifier.systemBarsPadding().padding(top = 56.dp, bottom = 72.dp),
                    )
                    if (!inPip) {
                        com.gtarayici.browser.ui.components.LinkSheets(id)
                        com.gtarayici.browser.ui.components.SaveLoginSheet()
                        com.gtarayici.browser.ui.components.SaveFormSheet()
                        if (assistantOpen) AssistantSheet(id, hasVideo, actions) { assistantOpen = false }
                        downloadUrl?.let { page ->
                            YouTubeDownloadSheet(page, onPlaylist = { list ->
                                downloadUrl = null
                                playlistUrl = list
                            }, tabId = id) { downloadUrl = null }
                        }
                        playlistUrl?.let { PlaylistSheet(it) { playlistUrl = null } }
                        if (filesOpen) {
                            PageDownloadsSheet(
                                tabId = id,
                                mediaOnly = filesMediaOnly,
                                onDismiss = { filesOpen = false },
                                onYouTube = {
                                    filesOpen = false
                                    downloadUrl = url
                                },
                                onOpenDownloads = actions::openDownloads,
                            )
                        }
                        downloadPrompt?.let { DownloadConfirmSheet(it) }
                        MessageHost(components.messenger, Modifier.align(Alignment.BottomCenter).systemBarsPadding().imePadding().padding(bottom = 16.dp))
                    }
                    pip?.let { controller -> AndroidView(factory = { controller.pipView }, modifier = Modifier.fillMaxSize()) }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this) {
            if (findOpen) closeFind() else if (!fullScreenFeature.onBackPressed() && !sessionFeature.onBackPressed()) finish()
        }
    }

    /** Sayfada başlayan video, bu ekran öndeyken uygulamanın oynatıcısında açılır. */
    private val playerHost by lazy {
        WebPlayer.Host(this, pip, { tabId }) { inPip || assistantOpen || filesOpen || downloadUrl != null || playlistUrl != null }
    }

    override fun onResume() {
        super.onResume()
        components.webPlayer.attach(playerHost)
    }

    override fun onPause() {
        super.onPause()
        components.webPlayer.detach(playerHost)
    }

    private fun openBrowser() = startActivity(Intent(this, BrowserActivity::class.java))

    private fun closeFind() {
        findOpen = false
        tabId?.let { components.store.state.findCustomTab(it) }?.engineState?.engineSession?.clearFindMatches()
    }

    private fun ask(download: DownloadState, accept: () -> Unit, cancel: () -> Unit) {
        val name = download.fileName.orEmpty()
        val open = { startActivity(Intent(this, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_DOWNLOADS)) }
        downloadPrompt = DownloadPrompt(
            fileName = name,
            url = download.url,
            size = download.contentLength ?: 0,
            toVault = download.private && components.settings.encryptPrivateDownloads.value,
            openExisting = null,
            onAccept = {
                accept()
                downloadPrompt = null
                components.messenger.info(UiText.res(R.string.download_started, name), MessageAction(UiText.res(R.string.menu_downloads)) { open() })
            },
            onCancel = {
                cancel()
                downloadPrompt = null
            },
            mime = download.contentType,
        )
    }

    /** Asistandaki işler (bkz. [AssistantSheet]). */
    private fun actions(id: String, startUrl: String?): AssistantActions = object : AssistantActions {
        private val tab get() = components.store.state.findCustomTab(id)
        private val url get() = tab?.content?.url.orEmpty()
        private val reading = ReadingController(
            components, this@WebAppActivity, { tab }, {}, { engineView },
            { startActivity(Intent(this@WebAppActivity, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_READING)) },
        )

        override fun home() {
            startUrl?.let { components.sessionUseCases.loadUrl(it, id) }
        }
        override fun reload() = components.sessionUseCases.reload(id)
        override fun share() {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, tab?.content?.title.orEmpty())
                .putExtra(Intent.EXTRA_TEXT, components.settings.shareable(url))
            startActivity(Intent.createChooser(send, null))
        }
        override fun copyLink() {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("URL", components.settings.shareable(url)))
            components.messenger.copied(UiText.res(R.string.link_copied))
        }
        override fun openInBrowser() = openInBrowser(url)
        override fun openDownloads() =
            startActivity(Intent(this@WebAppActivity, BrowserActivity::class.java).setAction(BrowserActivity.ACTION_OPEN_DOWNLOADS))
        override fun downloadVideo() {
            if (YouTubeDownloader.isVideoPage(url)) {
                downloadUrl = url
            } else {
                filesMediaOnly = true
                filesOpen = true
            }
        }
        override fun downloadPlaylist(url: String) {
            playlistUrl = url
        }
        override fun pageFiles() {
            filesMediaOnly = false
            filesOpen = true
        }
        override fun playInPlayer() = components.webPlayer.open(this@WebAppActivity, id, pip)
        override fun findInPage() {
            findOpen = true
        }
        override fun saveAsPdf() = reading.saveAsPdf()
        override fun print() = reading.print()
        override fun screenshot() = reading.captureFullPage()
        override fun readAloud() = reading.readAloud()
        override fun saveForLater() = reading.saveForLater()
        override fun toggleDesktop() {
            val content = tab?.content ?: return
            components.switchDesktop(id, content.url, !content.desktopMode)
        }
    }

    /** Video oynarken uygulamadan çıkılınca küçük pencereye geçilir (tarayıcıdaki gibi). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        pip?.onUserLeaveHint()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        pip?.onTopResumedChanged(isTopResumedActivity)
    }

    /** Uygulamanın kendi açtığı ekranlar (paylaşım, dosya seçici…) PiP'i tetiklemesin. */
    @Deprecated("Tüm ekran açma çağrıları buradan geçer.")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        pip?.noteOwnLaunch()
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        pip?.onPictureInPictureModeChanged(isInPictureInPictureMode)
    }

    private fun openInBrowser(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri(), this, BrowserActivity::class.java))
    }

    private fun <T> request(feature: ViewBoundFeatureWrapper<T>, permissions: Array<String>)
        where T : PermissionsFeature, T : LifecycleAwareFeature {
        pendingPermissions = { feature.get() }
        permissionLauncher.launch(permissions)
    }

    @Deprecated("PromptFeature dosya seçici sonuçlarını bu yolla alır.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        promptFeature.onActivityResult(requestCode, data, resultCode)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::engineView.isInitialized) engineView.setActivityContext(null)
        uprightReturn.cancel()
        pip?.stop()
    }
}
