package com.gtarayici.browser.ui

import androidx.lifecycle.lifecycleScope
import android.graphics.Bitmap
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.ui.controller.BrowserUiState
import com.gtarayici.browser.ui.controller.ControllerContext
import com.gtarayici.browser.ui.controller.PageActions
import com.gtarayici.browser.ui.controller.PageController
import com.gtarayici.browser.ui.controller.ProfileActions
import com.gtarayici.browser.ui.controller.ProfileController
import com.gtarayici.browser.ui.controller.TabActions
import com.gtarayici.browser.ui.controller.TabController
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.screens.ReportRequest
import com.gtarayici.browser.ui.screens.hostOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.concept.engine.EngineSession
import mozilla.components.feature.readerview.ReaderViewFeature

/** Tam ekran kaplayan ikincil ekranlar. */
enum class Overlay { NONE, SEARCH, TABS, HISTORY, BOOKMARKS, DOWNLOADS, SETTINGS, PROFILES, EXTENSIONS, VPN, QR, REPORT, PASSWORDS, READING, GUIDE, VAULT, LIBRARY, VIEWER, FILTERS, FORMS, MARKS, WATCH }

/**
 * Arayüzün tarayıcı üzerinde yaptığı işlemlerin tek giriş noktası. İşin kendisi parçalara ayrılmıştır
 * (ui/controller): sekmeler [TabActions], açık sayfa [PageActions], profiller ve kilitler [ProfileActions];
 * arayüz durumu [BrowserUiState]. Bu sınıf onları birleştirir, gezinme (açık sayfalar, geri tuşu) ve
 * sorun bildirme bağlamını yönetir.
 */
class BrowserController private constructor(
    private val ctx: ControllerContext,
    private val tabs: TabController,
    private val captureThumbnail: () -> Unit,
) : TabActions by tabs,
    PageActions by PageController(ctx, tabs),
    ProfileActions by ProfileController(ctx, tabs) {

    constructor(activity: FragmentActivity, components: Components, captureThumbnail: () -> Unit = {}) :
        this(ControllerContext(activity, components, BrowserUiState()), captureThumbnail)

    private constructor(ctx: ControllerContext, captureThumbnail: () -> Unit) : this(ctx, TabController(ctx), captureThumbnail)

    private val components get() = ctx.components

    // --- Arayüz durumu (Compose gözler) ------------------------------------------------------
    var overlay: Overlay
        get() = ctx.ui.overlay
        set(value) { ctx.ui.overlay = value }
    var menuOpen: Boolean
        get() = ctx.ui.menuOpen
        set(value) { ctx.ui.menuOpen = value }
    var findInPageOpen: Boolean
        get() = ctx.ui.findInPageOpen
        set(value) { ctx.ui.findInPageOpen = value }
    var youtubeUrl: String?
        get() = ctx.ui.youtubeUrl
        set(value) { ctx.ui.youtubeUrl = value }
    var playlistUrl: String?
        get() = ctx.ui.playlistUrl
        set(value) { ctx.ui.playlistUrl = value }

    /** Açık sayfadaki (ya da yazılan) eklentiyi kurmaya başlar; masaüstü eklentileri dahil. */
    fun installAddon(input: String) {
        menuOpen = false
        components.desktopAddons.start(input)
    }

    /** Oynatma listesini toplu indirme penceresini açar. */
    fun openPlaylistDownload(url: String) {
        menuOpen = false
        youtubeUrl = null
        playlistUrl = url
    }

    var vaultOpenId: String?
        get() = ctx.ui.vaultOpenId
        set(value) { ctx.ui.vaultOpenId = value }

    val viewer: Pair<List<com.gtarayici.browser.viewer.FileSource>, Int>? get() = ctx.ui.viewer

    /** Dosyaları uygulamanın görüntüleyicisinde açar. */
    fun openViewer(sources: List<com.gtarayici.browser.viewer.FileSource>, start: Int = 0) {
        ctx.ui.viewer = sources to start
        open(Overlay.VIEWER)
    }

    /** Gizli kasayı açar; [itemId] verilirse o dosya doğrudan gösterilir. */
    fun openVault(itemId: String? = null) {
        vaultOpenId = itemId
        open(Overlay.VAULT)
    }
    var fireOpen: Boolean
        get() = ctx.ui.fireOpen
        set(value) { ctx.ui.fireOpen = value }
    var profileSwitcherOpen: Boolean
        get() = ctx.ui.profileSwitcherOpen
        set(value) { ctx.ui.profileSwitcherOpen = value }
    var installDialogOpen: Boolean
        get() = ctx.ui.installDialogOpen
        set(value) { ctx.ui.installDialogOpen = value }
    var translateOpen: Boolean
        get() = ctx.ui.translateOpen
        set(value) { ctx.ui.translateOpen = value }
    var siteInfoOpen: Boolean
        get() = ctx.ui.siteInfoOpen
        set(value) { ctx.ui.siteInfoOpen = value }
    var pageDownloadsOpen: Boolean
        get() = ctx.ui.pageDownloadsOpen
        set(value) {
            ctx.ui.pageDownloadsOpen = value
            if (!value) ctx.ui.pageDownloadsMediaOnly = false
        }

    val pageDownloadsMediaOnly: Boolean get() = ctx.ui.pageDownloadsMediaOnly

    /** Sayfadaki videoyu uygulamanın oynatıcısında açar. */
    fun openInOwnPlayer(tabId: String) {
        menuOpen = false
        components.webPlayer.open(ctx.activity, tabId)
    }

    /** Sayfada oynayan videonun indirme seçeneklerini açar. */
    fun openPlayingVideoDownload() {
        ctx.ui.pageDownloadsMediaOnly = true
        ctx.ui.pageDownloadsOpen = true
    }
    var downloadPrompt: com.gtarayici.browser.ui.components.DownloadPrompt?
        get() = ctx.ui.downloadPrompt
        set(value) { ctx.ui.downloadPrompt = value }
    var onboarding: Boolean
        get() = ctx.ui.onboarding
        set(value) { ctx.ui.onboarding = value }
    var privateMode: Boolean
        get() = ctx.ui.privateMode
        set(value) { ctx.ui.privateMode = value }
    val reportRequest: ReportRequest? get() = ctx.ui.reportRequest

    /** Açık sayfayı telefondaki uygulamasında açar. */
    fun openInApp(url: String) {
        menuOpen = false
        val target = components.externalApps.targetFor(url)
        if (target == null || !components.externalApps.start(target.intent)) {
            components.messenger.info(UiText.res(R.string.applink_no_app))
        }
    }

    /** Reflex: bütün koruma ayarları ve durumu. */
    fun openReflex() = openSettings(com.gtarayici.browser.ui.screens.settings.SettingsPage.REFLEX)

    /** Tanıtım bitince çağrılır (ör. bildirim izni o zaman istenir). */
    var onOnboardingFinished: () -> Unit = {}

    /** Kaydırınca gizlenen adres çubuğunun durumu. */
    val dynamicToolbar = com.gtarayici.browser.ui.components.DynamicToolbarState()

    /** Okuma görünümü: Mozilla bileşeni etkinlik tarafından bağlanır, ayarları arayüzde gösterilir. */
    var readerFeature: () -> ReaderViewFeature?
        get() = ctx.readerFeature
        set(value) { ctx.readerFeature = value }
    val readerControls get() = ctx.readerControls

    /** Giriş formunda kayıtlı hesapları gösteren çubuk (motorun parola seçme isteği). */
    /** Sekmeler sayfasının gizli bölümü görünüyor. */
    var privateSection by mutableStateOf(false)

    val loginPicker = com.gtarayici.browser.ui.components.LoginPickerState()

    /** Adres ve kart alanlarında kayıtları gösteren çubuklar. */
    val addressPicker = com.gtarayici.browser.ui.components.FormPickerState<mozilla.components.concept.storage.Address> { it.guid }
    val cardPicker = com.gtarayici.browser.ui.components.FormPickerState<mozilla.components.concept.storage.CreditCardEntry> { it.guid }

    /** Sonra oku, sesli okuma, ekran görüntüsü, PDF. */
    /** Bölüm gizle: sayfada istenmeyen bir bölümü seçip kaldırma. */
    val picker = com.gtarayici.browser.ui.controller.PickerController(ctx.components, { ctx.selectedTab }, { ctx.ui.menuOpen = false; ctx.ui.siteInfoOpen = false })

    /** Sayfayı izle: fiyat, yeni yazı ya da seçilen bölüm değişince bildirim. */
    val watch = com.gtarayici.browser.ui.controller.WatchController(ctx.components, { ctx.selectedTab }, { ctx.ui.menuOpen = false }, picker)

    /** Sayfada seçili yazıyı vurgular. */
    fun markSelection() {
        val tab = selectedTab ?: return
        val session = tab.engineState.engineSession ?: return
        val marks = components.pageMarks
        components.applicationScope.launch {
            val mark = marks.markSelection(session, tab.content.url, tab.content.title, com.gtarayici.browser.marks.MarkColor.of(components.settings.markColor.value))
            if (mark == null) components.messenger.warning(UiText.res(R.string.marks_failed))
            else components.messenger.success(UiText.res(R.string.marks_added), MessageAction(UiText.res(R.string.marks_add_note)) { marks.open(mark) })
        }
    }

    /** Vurgunun sayfasını açar (açık sekmesi varsa ona geçer) ve vurguya kaydırır. */
    fun openMark(mark: com.gtarayici.browser.data.PageMark) {
        components.pageMarks.goTo(mark)
        showPage(mark.url) { com.gtarayici.browser.marks.MarkPages.key(it) == mark.page }
    }

    /** İzlenen sayfayı açar; değişiklik görülmüş sayılır. */
    fun openWatched(page: com.gtarayici.browser.watch.WatchedPage) {
        components.pageWatcher.seen(page.id)
        val profile = components.profiles.profiles.value.firstOrNull { it.id == page.profileId } ?: components.profiles.activeProfile
        withProfileUnlocked(profile) {
            if (profile.id != components.profiles.activeProfile.id) components.profiles.setActive(profile.id)
            showPage(page.url, reload = true) { it == page.url }
        }
    }

    private fun showPage(url: String, reload: Boolean = false, same: (String) -> Boolean) {
        val contextId = components.profiles.activeProfile.contextId
        val open = components.store.state.tabs.firstOrNull { !it.content.private && it.contextId == contextId && same(it.content.url) }
        if (open == null) return loadUrl(url, inNewTab = true, private = false)
        selectTab(open.id)
        if (reload) components.sessionUseCases.reload(open.id)
    }

    val reading = com.gtarayici.browser.ui.controller.ReadingController(
        ctx.components, ctx.activity, { ctx.selectedTab }, { ctx.ui.menuOpen = false }, { dynamicToolbar.engineView }, { open(Overlay.READING) },
    )

    val imageText = com.gtarayici.browser.ui.controller.ImageTextController(
        ctx.components, ctx.activity,
        search = { loadUrl(com.gtarayici.browser.search.UrlInput.toLoadableUrl(it, ctx.components.settings.searchEngine.value), inNewTab = true) },
        chooseLanguage = { translateOpen = true },
    )

    /** Sayfanın o anki tam çözünürlüklü görüntüsünü alır (etkinlik bağlar; gizli sekmede kullanılmaz). */
    var captureScreenshot: ((Bitmap?) -> Unit) -> Unit = { it(null) }

    /** Seçili sekme, yalnızca etkin profile aitse görünür kabul edilir. */
    val selectedTab: TabSessionState? get() = ctx.selectedTab

    private val statePrefs = ctx.activity.getSharedPreferences("gtarayici_state", android.content.Context.MODE_PRIVATE)

    /** Ana sayfadaki "Sık ziyaret edilenler"den kaldırılan alan adları. */
    val hiddenSites = MutableStateFlow(statePrefs.getStringSet(KEY_HIDDEN_SITES, emptySet()).orEmpty().toSet())

    init {
        privateMode = selectedTab?.content?.private ?: false
    }

    fun finishOnboarding() {
        onboarding = false
        statePrefs.edit { putBoolean(KEY_ONBOARDED, true) }
        onOnboardingFinished()
    }

    /** Ayarlar belirli bir sayfasıyla açılacaksa (rehberden "Aç"). Ayarlar ekranı açılınca okunur ve temizlenir. */
    var settingsStartPage: com.gtarayici.browser.ui.screens.settings.SettingsPage? = null

    fun openSettings(page: com.gtarayici.browser.ui.screens.settings.SettingsPage) {
        settingsStartPage = page
        open(Overlay.SETTINGS)
    }

    fun open(overlay: Overlay) {
        menuOpen = false
        if (overlay == Overlay.TABS) captureThumbnail()
        ctx.ui.push(overlay)
    }

    /** Açık sayfaların hepsini kapatır (ör. bir adrese gidilince). */
    fun closeOverlay() = ctx.ui.closeOverlay()

    /** Sayfanın geri düğmesi: alttaki sayfaya, yoksa tarayıcıya döner. */
    fun backFromOverlay() = ctx.ui.pop()

    val overlaysBelow: List<Overlay> get() = ctx.ui.pagesBelow

    /**
     * Sorun bildirme sayfasını açar. Açık sayfanın adresi ve görüntüsü yalnızca normal sekmede alınır (gizli sekmeden
     * hiçbir şey rapora girmez); kullanıcı yine de sayfada bunları rapordan çıkarabilir.
     */
    fun openReport() {
        menuOpen = false
        val tab = selectedTab?.takeUnless { it.content.private }
        val site = tab?.content?.url?.takeIf { it.startsWith("http") }
        val crash = components.crashReporter.pending()
        val show = { shot: Bitmap? ->
            ctx.ui.reportRequest = ReportRequest(site, shot, crash)
            ctx.ui.push(Overlay.REPORT)
        }
        if (site != null) captureScreenshot(show) else show(null)
    }

    /** İndirme onayı (Mozilla'nın penceresi yerine uygulamanın alt sayfası). */
    fun askDownload(download: DownloadState, accept: () -> Unit, cancel: () -> Unit) {
        val name = download.fileName.orEmpty()
        val finish = {
            downloadPrompt = null
            download.sessionId?.let { tabs.closeIfOnlyDownload(it, download.url) }
        }
        val alreadyHere = components.store.state.downloads.values.any {
            it.url == download.url && it.status == DownloadState.Status.COMPLETED && it.private == download.private &&
                components.downloadFileUtils.fileExists(it.directoryPath, it.fileName)
        }
        downloadPrompt = com.gtarayici.browser.ui.components.DownloadPrompt(
            fileName = name,
            url = download.url,
            size = download.contentLength ?: 0,
            toVault = download.private && components.settings.encryptPrivateDownloads.value,
            openExisting = if (!alreadyHere) null else {
                {
                    cancel()
                    finish()
                    open(Overlay.DOWNLOADS)
                }
            },
            onAccept = {
                accept()
                finish()
                components.messenger.info(
                    UiText.res(R.string.download_started, name),
                    MessageAction(UiText.res(R.string.menu_downloads)) { open(Overlay.DOWNLOADS) },
                )
            },
            onCancel = {
                cancel()
                finish()
            },
            mime = download.contentType,
        )
    }

    fun hideFrequentSite(url: String) {
        val next = hiddenSites.value + hostOf(url)
        hiddenSites.value = next
        statePrefs.edit { putStringSet(KEY_HIDDEN_SITES, next) }
    }

    /**
     * Geri tuşu: önce açık ekranları kapatır, sonra sayfadan geri gider ([backFromPage]).
     * Ana sayfadaysa ya da sayfa başka bir uygulamadan açıldıysa false döner (uygulama arka plana geçer).
     */
    fun handleBack(): Boolean {
        when {
            onboarding -> finishOnboarding()
            menuOpen -> menuOpen = false
            siteInfoOpen -> siteInfoOpen = false
            pageDownloadsOpen -> pageDownloadsOpen = false
            downloadPrompt != null -> downloadPrompt?.onCancel?.invoke()
            readerControls.open -> readerControls.hideControls()
            translateOpen -> translateOpen = false
            fireOpen -> fireOpen = false
            imageText.state != null -> imageText.close()
            reading.highlights != null -> reading.closeHighlights()
            profileSwitcherOpen -> profileSwitcherOpen = false
            youtubeUrl != null -> youtubeUrl = null
            overlay != Overlay.NONE -> backFromOverlay()
            picker.state != null -> picker.stop()
            findInPageOpen -> closeFindInPage()
            readerFeature()?.onBackPressed() == true -> Unit
            // Başka bir uygulamadan açılan sayfada geri, o uygulamaya döner.
            selectedTab?.let { it.content.canGoBack || it.source !is SessionState.Source.External } == true -> return backFromPage()
            else -> return false
        }
        return true
    }

    /** Adres çubuğunda kullanıcının seçtiği düğme. */
    fun runToolbarButton(button: com.gtarayici.browser.settings.ToolbarButton, bookmarked: Boolean = false) {
        when (button) {
            com.gtarayici.browser.settings.ToolbarButton.NONE -> Unit
            com.gtarayici.browser.settings.ToolbarButton.RELOAD -> reloadOrStop()
            com.gtarayici.browser.settings.ToolbarButton.HOME -> selectedTab?.let { if (it.content.url != HOME_URL) components.sessionUseCases.loadUrl(HOME_URL, it.id) }
            com.gtarayici.browser.settings.ToolbarButton.NEW_TAB -> newTab(selectedTab?.content?.private == true)
            com.gtarayici.browser.settings.ToolbarButton.SHARE -> share()
            com.gtarayici.browser.settings.ToolbarButton.BOOKMARK -> toggleBookmark(bookmarked)
            com.gtarayici.browser.settings.ToolbarButton.SAVE_PAGE -> reading.savePage()
            com.gtarayici.browser.settings.ToolbarButton.READ_ALOUD -> reading.readAloud()
            com.gtarayici.browser.settings.ToolbarButton.FIRE -> fireOpen = true
        }
    }

    /**
     * Sayfadan geri: önce sayfa geçmişi, sonra içinden açıldığı sekme, en sonda ana sayfa. Araç çubuğundaki geri
     * düğmesi de bunu kullanır. Zaten ana sayfadaysa false döner.
     */
    fun backFromPage(): Boolean {
        val tab = selectedTab ?: return false
        when {
            tab.content.canGoBack -> goBack()
            tab.parentId?.let { parent -> components.store.state.tabs.any { it.id == parent } } == true -> closeTab(tab.id)
            tab.content.url != HOME_URL -> goHome(tab.id)
            else -> return false
        }
        return true
    }

    fun goHome() {
        selectedTab?.let { goHome(it.id) }
    }

    /** Sekmeyi ana sayfaya döndürür. Geçmişteki kaydın yerine geçer; yoksa ana sayfadan "geri" yine sayfaya dönerdi. */
    private fun goHome(tabId: String) {
        components.sessionUseCases.loadUrl(
            HOME_URL,
            tabId,
            EngineSession.LoadUrlFlags.select(EngineSession.LoadUrlFlags.LOAD_FLAGS_REPLACE_HISTORY),
        )
    }

    companion object {
        private const val KEY_HIDDEN_SITES = "home_hidden_sites"
        const val KEY_ONBOARDED = "onboarding_done"

        /** Boş sekme: ana sayfa bunun üstünde gösterilir. */
        private const val HOME_URL = "about:blank"

        /** Yeni kurulumsa (önceki sürümlerden kalma durum yoksa) tanıtım gösterilir. */
        fun needsOnboarding(prefs: android.content.SharedPreferences): Boolean {
            if (prefs.getBoolean(KEY_ONBOARDED, false)) return false
            // Önceki sürümleri kullananlar tanıtımı görmez.
            if (prefs.contains("asked_notifications")) {
                prefs.edit { putBoolean(KEY_ONBOARDED, true) }
                return false
            }
            return true
        }
    }
}
