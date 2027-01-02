package com.gtarayici.browser

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.HistoryRecorder
import com.gtarayici.browser.downloads.DownloadService
import com.gtarayici.browser.engine.GeckoPrefs
import com.gtarayici.browser.extensions.ExtensionManager
import com.gtarayici.browser.media.MediaSessionService
import com.gtarayici.browser.profiles.ProfileManager
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.thumbnails.TabThumbnails
import com.gtarayici.browser.vpn.VpnManager
import com.gtarayici.browser.youtube.YouTubeDownloader
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mozilla.components.browser.engine.gecko.GeckoEngine
import mozilla.components.browser.engine.gecko.fetch.GeckoViewFetchClient
import mozilla.components.browser.icons.BrowserIcons
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.engine.middleware.TranslationsMiddleware
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.thumbnails.ThumbnailsMiddleware
import mozilla.components.browser.thumbnails.storage.ThumbnailStorage
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme
import mozilla.components.concept.fetch.Client
import mozilla.components.feature.contextmenu.ContextMenuUseCases
import mozilla.components.feature.downloads.DefaultFileSizeFormatter
import mozilla.components.feature.downloads.DownloadEstimator
import mozilla.components.feature.downloads.DownloadMiddleware
import mozilla.components.feature.downloads.DownloadsUseCases
import mozilla.components.feature.downloads.FileSizeFormatter
import mozilla.components.feature.media.MediaSessionFeature
import mozilla.components.feature.prompts.PromptMiddleware
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.pwa.ManifestStorage
import mozilla.components.feature.pwa.WebAppShortcutManager
import mozilla.components.feature.pwa.WebAppUseCases
import mozilla.components.feature.pwa.intent.WebAppIntentProcessor
import mozilla.components.feature.readerview.ReaderViewMiddleware
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.session.middleware.LastAccessMiddleware
import mozilla.components.feature.session.middleware.undo.UndoMiddleware
import mozilla.components.feature.session.TrackingProtectionUseCases
import mozilla.components.feature.sitepermissions.OnDiskSitePermissionsStorage
import mozilla.components.feature.tabs.CustomTabsUseCases
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.utils.DefaultDateTimeProvider
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Uygulama genelinde tek örnek olarak yaşayan bileşenler (motor, durum deposu, kullanım senaryoları).
 */
class Components(private val context: Context) {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val settings by lazy { AppSettings(context) }

    /** Uygulama genelindeki tek mesaj kanalı (bkz. ui/feedback). */
    val messenger = com.gtarayici.browser.ui.feedback.Messenger()

    /** Bir kez gösterilen bağlamsal ipuçları (en fazla biri, ayarlardan kapatılabilir). */
    val hints by lazy {
        com.gtarayici.browser.ui.feedback.Hints(com.gtarayici.browser.ui.feedback.HintRules(settings.hintStore), messenger)
    }
    /** Çökme raporları: yalnızca cihazda, bir sonraki açılışta kullanıcıya sorulur. */
    val crashReporter by lazy {
        com.gtarayici.browser.diagnostics.CrashReporter(java.io.File(context.filesDir, "diagnostics/crash.txt")) {
            com.gtarayici.browser.diagnostics.DiagnosticsEnvironment.describe(context)
        }
    }

    val database by lazy { AppDatabase.create(context) }
    val profiles by lazy {
        ProfileManager(context, database, applicationScope, context.getString(R.string.profile_default_name))
    }
    val appLock by lazy { AppLock(context) }
    val fillGuard by lazy { com.gtarayici.browser.passwords.FillGuard(appLock, settings) }

    val pagePasskeys by lazy { com.gtarayici.browser.passkeys.PagePasskeys(context, settings, appLock, { forms }, applicationScope) }

    val runtime: GeckoRuntime by lazy {
        val runtimeSettings = GeckoRuntimeSettings.Builder()
            .aboutConfigEnabled(true)
            .consoleOutput(BuildConfig.DEBUG)
            .extensionsProcessEnabled(true)
            // addons.mozilla.org sitesinden doğrudan eklenti kurulabilsin.
            .extensionsWebAPIEnabled(true)
            // Tarayıcının kendi sayfaları (ör. PDF görüntüleyici) telefonun dilinde açılsın.
            .locales(android.os.LocaleList.getDefault().toLanguageTags().split(',').filter { it.isNotBlank() }.toTypedArray())
            .build()
        GeckoRuntime.create(context, runtimeSettings).also {
            // Parola kaydetme ve otomatik doldurma (kendi şifreli depomuz; bkz. passwords/).
            it.autocompleteStorageDelegate = geckoLogins
            it.activityDelegate = pagePasskeys
        }
    }

    /** Parola, adres ve kartların ortak şifreleyicisi (güvenlik çipine süreç başına bir kez gider). */
    private val dataCipher by lazy { com.gtarayici.browser.passwords.DataKeyCipher.of(context) }

    val passwords by lazy {
        com.gtarayici.browser.passwords.PasswordStore(
            context,
            database.logins(),
            dataCipher,
            activeProfileId = { profiles.active.value.id },
        )
    }

    val siteSettings by lazy { com.gtarayici.browser.sites.SiteSettings(context) }

    val siteSettingsApplier by lazy {
        com.gtarayici.browser.sites.SiteSettingsApplier(context, store, engine, siteSettings, settings, sessionUseCases, applicationScope)
    }

    val vpnNotifier by lazy {
        com.gtarayici.browser.vpn.VpnNotifier(context, vpn, applicationScope, keepAlive = { settings.vpnKeepAlive.value })
    }

    /** Açılışta sekmeler geri yüklendi mi (yüklenene kadar ana sayfa yerine boş ekran gösterilir). */
    val tabsRestored = kotlinx.coroutines.flow.MutableStateFlow(false)

    val readingList by lazy { com.gtarayici.browser.reading.ReadingList(context, applicationScope) }

    /** Olduğu gibi, internetsiz açılmak üzere saklanan sayfalar. */
    val savedPages by lazy { com.gtarayici.browser.reading.SavedPages(context, applicationScope) }

    /** Akıllı önbelleğin sayaçları. */
    val cacheStats by lazy { com.gtarayici.browser.network.CacheStats(context) }

    /** Engel sayfasındaki "filtresiz DNS ile aç": bu oturumda Cloudflare kullanılır ve sayfa baştan yüklenir. */
    private fun interceptUnfiltered(
        session: mozilla.components.concept.engine.EngineSession,
        request: com.gtarayici.browser.links.LinkRequest,
    ): mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse? {
        if (!request.url.startsWith("${com.gtarayici.browser.engine.ErrorPageInterceptor.UNFILTERED_SCHEME}:")) return null
        if (!request.subframe) {
            errorPages.takeUnfiltered(request.url)?.let { target ->
                secureDns.setUnfiltered(true)
                messenger.info(
                    com.gtarayici.browser.ui.feedback.UiText.res(R.string.dns_unfiltered_on),
                    com.gtarayici.browser.ui.feedback.MessageAction(com.gtarayici.browser.ui.feedback.UiText.res(R.string.dns_unfiltered_undo)) { secureDns.setUnfiltered(false) },
                )
                // Ayar motora ulaşsın; site adı da önbellekteki boş adresle değil yeniden sorulsun.
                applicationScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    kotlinx.coroutines.delay(400)
                    session.loadUrl(target, flags = mozilla.components.concept.engine.EngineSession.LoadUrlFlags.select(mozilla.components.concept.engine.EngineSession.LoadUrlFlags.BYPASS_CACHE))
                }
            }
        }
        return mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse.Deny
    }

    /**
     * Saklanan sayfanın iç adresi açılınca dosyanın kendisi yüklenir; ne zaman saklandığı ve canlı sayfaya nasıl
     * geçileceği söylenir. Bu adresi web sayfaları bilemez: kimlik rastgeledir ve hiçbir siteye verilmez.
     */
    private fun interceptSaved(session: mozilla.components.concept.engine.EngineSession, url: String): mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse? {
        if (url == com.gtarayici.browser.ocr.ImageText.ADDRESS) {
            imageText.pageUri()?.let { page -> android.os.Handler(android.os.Looper.getMainLooper()).post { com.gtarayici.browser.engine.LocalPages.load(session, page) } }
            return mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse.Deny
        }
        if (!url.startsWith("${com.gtarayici.browser.reading.SavedPages.SCHEME}:")) return null
        savedPages.byId(url.substringAfter(':').trim('/'))?.let { page ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                com.gtarayici.browser.engine.LocalPages.load(session, savedPages.fileUri(page))
                val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date(page.savedAt))
                messenger.info(
                    com.gtarayici.browser.ui.feedback.UiText.res(R.string.saved_page_opened, date),
                    com.gtarayici.browser.ui.feedback.MessageAction(com.gtarayici.browser.ui.feedback.UiText.res(R.string.saved_page_live)) { session.loadUrl(page.url) },
                )
            }
        }
        return mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse.Deny
    }

    /** Tek dokunuşla temizlik ("Verileri sil") ve korunan siteler. */
    val wiper by lazy {
        com.gtarayici.browser.data.Wiper(
            context,
            engine,
            clearHistory = {
                database.history().clearAll()
                closedTabs.clearAll()
            },
            visited = { database.history().everything().map { it.url } },
            openUrls = { store.state.tabs.map { it.content.url } },
            closeTabs = { tabsUseCases.removeAllTabs() },
            cookieHosts = extensions::cookieHosts,
            forgetPush = { sitePush.clear() },
        )
    }

    val speaker by lazy { com.gtarayici.browser.reading.Speaker(context) }
    /** Kitapları sesli okur (sesli kitap). */
    val bridge by lazy { com.gtarayici.browser.bridge.BridgeManager(context, applicationScope) }

    val narrator by lazy { com.gtarayici.browser.reading.BookNarrator(context) }

    val backup by lazy { com.gtarayici.browser.backup.BackupManager(context, this) }

    val geckoLogins by lazy { com.gtarayici.browser.passwords.GeckoLoginStorage(passwords, settings, forms, applicationScope) }

    /** Formlara doldurulan adres ve kartlar (şifreli, profile özel). */
    val forms by lazy {
        com.gtarayici.browser.autofill.FormStore({ database.forms() }, dataCipher, { profiles.active.value.id })
    }
    val formSavePrompts by lazy { com.gtarayici.browser.autofill.FormSavePrompts(forms, settings, applicationScope) }

    val loginSavePrompts by lazy { com.gtarayici.browser.passwords.LoginSavePrompts(passwords, settings, applicationScope) }

    /** Yükleme hatalarında hata sayfası gösterir ve hangi adreslerde gösterildiğini izler. */
    val errorPages by lazy {
        com.gtarayici.browser.engine.ErrorPageInterceptor(
            context,
            dark = ::isDarkTheme,
            look = { settings.privateLook.value },
            overVpn = { session ->
                vpn.status.value.let { it is com.gtarayici.browser.vpn.VpnStatus.Connected || it is com.gtarayici.browser.vpn.VpnStatus.Error } &&
                    (!vpn.privateOnly.value || isPrivateSession(session))
            },
            overTor = { session -> settings.torPrivate.value && isPrivateSession(session) },
            isPrivate = ::isPrivateSession,
            onNetworkError = { vpn.recheck() },
            beforeLoad = { session, request ->
                torGate.intercept(session, request.url, request.subframe)
                    ?: interceptUnfiltered(session, request)
                    ?: interceptSaved(session, request.url)
                    ?: reflexGuard.interceptPass(session, request.url)
                    ?: reflexGuard.intercept(session, request.url, request.subframe)
                    ?: externalApps.intercept(session, request)
            },
            dnsBlock = { session, host, notFound ->
                val status = vpn.status.value
                val tunnel = (status is com.gtarayici.browser.vpn.VpnStatus.Connected || status is com.gtarayici.browser.vpn.VpnStatus.Error) &&
                    (!vpn.privateOnly.value || isPrivateSession(session))
                if (tunnel || settings.torPrivate.value && isPrivateSession(session)) null else secureDns.blockOf(host, notFound)
            },
            dnsFailed = { secureDns.state.value == com.gtarayici.browser.network.DnsState.FAILED },
            savedCopy = { url -> savedPages.find(url)?.let(savedPages::address) },
            passFor = { url -> url.takeIf { it.isNotEmpty() }?.let { "${com.gtarayici.browser.reflex.ReflexGuard.PASS_SCHEME}:${reflexGuard.issuePass(it)}" } },
        )
    }

    /** Reflex: engellenen izleyici ve uyarı sayıları. */
    val reflexStats by lazy { com.gtarayici.browser.reflex.ReflexStats(context, applicationScope) }

    /** Reflex: şüpheli bağlantıda açmadan önce sorar. */
    val reflexGuard by lazy { com.gtarayici.browser.reflex.ReflexGuard(settings, reflexStats, { store }, dangerList::contains, ::closeIfNothingLoaded) }

    val fullscreenNotice by lazy { com.gtarayici.browser.sites.FullscreenNotice(messenger) }

    /** Tarayıcı kapalıyken gelen site bildirimleri. */
    val sitePush by lazy { com.gtarayici.browser.push.SitePush(context, { runtime }, applicationScope) { settings.sitePush.value } }

    /** Bilinen oltalama ve zararlı yazılım siteleri (denetim telefonda yapılır). */
    val dangerList by lazy { com.gtarayici.browser.reflex.DangerList(context, applicationScope, { client }) { settings.linkGuard.value } }

    /** İnen dosyaların zararlı yazılım taraması ve karantina. */
    val fileGuard by lazy {
        com.gtarayici.browser.reflex.scan.FileGuard(context, applicationScope, { store }, { downloadNetwork.state.value.unmetered }) { settings.fileScan.value }
    }

    /** Bağlantıları telefondaki uygulamalarda açar (Play Store, YouTube, WhatsApp…). */
    val externalApps by lazy { com.gtarayici.browser.links.ExternalApps(context, settings, messenger, { store }, ::closeIfNothingLoaded) }

    /** Sayfa açmadan bir indirmeye ya da uygulamaya çıkan sekme boş kalmasın diye kapatılır. */
    fun closeIfNothingLoaded(tabId: String, url: String) {
        val tab = store.state.tabs.firstOrNull { it.id == tabId } ?: return
        if (!com.gtarayici.browser.ui.controller.isOnlyDownload(tab, url)) return
        tabsUseCases.removeTab(tabId, selectParentIfExists = true)
        // Kullanıcı bir şey kapatmadı: "Sekme kapatıldı" mesajı gösterilmez.
        store.dispatch(mozilla.components.browser.state.action.UndoAction.ClearRecoverableTabs(store.state.undoHistory.tag ?: return))
    }

    private fun isPrivateSession(session: mozilla.components.concept.engine.EngineSession): Boolean =
        store.state.tabs.firstOrNull { it.engineState.engineSession === session }?.content?.private == true

    /** Uygulama şu an koyu temada mı (arayüz dışındaki kod için). */
    fun isDarkTheme(): Boolean = when (settings.theme.value) {
        com.gtarayici.browser.settings.ThemeMode.LIGHT -> false
        com.gtarayici.browser.settings.ThemeMode.DARK -> true
        com.gtarayici.browser.settings.ThemeMode.SYSTEM ->
            android.content.res.Resources.getSystem().configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    val engineSettings by lazy {
        DefaultSettings().apply {
            trackingProtectionPolicy = trackingPolicy(settings.strictTracking.value)
            httpsOnlyMode = httpsMode(settings.httpsOnly.value)
            globalPrivacyControlEnabled = settings.globalPrivacyControl.value
            queryParameterStripping = true
            queryParameterStrippingPrivateBrowsing = true
            preferredColorScheme = colorScheme(settings.theme.value)
            supportMultipleWindows = true
            javaScriptCanOpenWindowsAutomatically = false
            remoteDebuggingEnabled = BuildConfig.DEBUG
            // Arka planda oynatma için sekme arka plandayken medya askıya alınmaz.
            suspendMediaWhenInactive = false
            // Yükleme hatalarında (alan adı yok, bağlantı yok…) boş ekran yerine hata sayfası gösterilir.
            requestInterceptor = errorPages
            // Giriş formlarının algılanması (kaydet/doldur). Açıp kapatma ayarları passwords/ tarafında uygulanır.
            // Doldurmadan önce kimlik sorulacaksa motor tek hesabı kendiliğinden dolduramaz; kullanıcı listeden seçer.
            loginAutofillEnabled = !settings.authBeforeFill.value
            emailTrackerBlockingPrivateBrowsing = true
            applyDns(this)
        }
    }

    val engine: Engine by lazy {
        GeckoEngine(context, engineSettings, runtime).also {
            // DefaultSettings bu ayarı kabul etmez (hata fırlatır); yalnızca kurulmuş motora verilebilir.
            it.settings.safeBrowsingPolicy = safeBrowsing(settings.linkGuard.value)
            applyDeepProtection(it.settings)
        }
    }

    /** Sayfayı okumayan erişilebilirlik hizmetleri (ör. arama kaydı) sayfaları ağırlaştırmasın. */
    val accessibilityGate by lazy { com.gtarayici.browser.engine.AccessibilityGate(context) { runtime } }

    val client: Client by lazy { GeckoViewFetchClient(context, runtime) }

    val icons by lazy { BrowserIcons(context, client) }

    /** Ana sayfadaki isteğe bağlı haber akışı (varsayılan kapalı; kapalıyken istek yapmaz). */
    val feed by lazy {
        com.gtarayici.browser.feed.FeedRepository(
            context,
            client,
            applicationScope,
            articles = articleImages,
            images = feedImages,
            saverActive = dataSaver.active,
            blockImages = settings.dataSaverBlockImages,
        )
    }
    /** Profillere bağlanan Google hesapları (yalnızca ad, e-posta, fotoğraf; bu telefonda). */
    val googleAccounts by lazy { com.gtarayici.browser.profiles.GoogleAccounts(context, client, applicationScope) }

    /** Ana sayfadaki hava durumu çipi (konum izni verilmedikçe istek yapmaz). */
    val weather by lazy { com.gtarayici.browser.weather.WeatherRepository(context, client, applicationScope) }
    private val lazyFeedImages = lazy { com.gtarayici.browser.feed.FeedImages(context, client) }
    val feedImages by lazyFeedImages
    val articleImages by lazy { com.gtarayici.browser.feed.ArticleImages(context, client) }

    /** İzlenen sayfalar (fiyat, yeni yazı, seçilen bölüm). */
    val pageWatcher by lazy { com.gtarayici.browser.watch.PageWatcher(context, applicationScope) }

    /** Sayfalardaki vurgular ve notlar. */
    val pageMarks by lazy {
        com.gtarayici.browser.marks.PageMarks(
            { database.pageMarks() }, store, { resourceScanner }, applicationScope,
            profiles.active.map { it.id }, { profiles.active.value.id },
        )
    }

    /** Sitelerin bildirimleri. */
    val siteNotifications by lazy { com.gtarayici.browser.notifications.SiteNotifications(context, this) }

    val notificationsDelegate by lazy { NotificationsDelegate(NotificationManagerCompat.from(context)) }

    val downloadFileUtils: DownloadFileUtils by lazy {
        com.gtarayici.browser.downloads.AppDownloadFileUtils(context, DefaultDownloadFileUtils(context = context))
    }
    val fileSizeFormatter: FileSizeFormatter by lazy { DefaultFileSizeFormatter(context) }
    val downloadEstimator by lazy { DownloadEstimator(dateTimeProvider = DefaultDateTimeProvider()) }

    val fileUploadsDirCleaner by lazy { FileUploadsDirCleaner(applicationScope) { context.cacheDir } }

    val permissionStorage by lazy { OnDiskSitePermissionsStorage(context, coroutineScope = applicationScope) }

    val thumbnailStorage by lazy { ThumbnailStorage(context) }
    val tabThumbnails by lazy { TabThumbnails(thumbnailStorage, applicationScope) }

    val store by lazy {
        BrowserStore(
            middleware = listOf(
                // En başta: sonraki katmanlar sayfanın aşırı uzun metinlerini hiç görmez.
                com.gtarayici.browser.engine.PageLimitsMiddleware { id, origin -> context.getString(id, origin) },
                reflexStats.middleware,
                // İndirme penceresi anlamsız (UUID) bir ad göstermesin; Mozilla'nın indirme katmanından önce gelir.
                com.gtarayici.browser.downloads.manager.DownloadNameMiddleware(),
                com.gtarayici.browser.downloads.manager.RestoredDownloadsMiddleware(),
                DownloadMiddleware(
                    applicationContext = context,
                    downloadServiceClass = DownloadService::class.java,
                    deleteFileFromStorage = { false },
                    downloadFileUtils = downloadFileUtils,
                ),
                closedTabs.middleware,
                // Sıra önemli: önizleme önbelleği, diske kaydeden Mozilla katmanından önce gelir.
                tabThumbnails.middleware,
                ThumbnailsMiddleware(thumbnailStorage),
                LastAccessMiddleware(),
                // Adres değişince okunabilirlik yeniden denetlenir; okuma sayfasında eklenti adresi yerine asıl adres görünür.
                ReaderViewMiddleware(),
                // Kapatılan sekmeler birkaç saniye "Geri al" ile kurtarılabilir.
                // Kapatılan sekme, "Geri al" mesajı ekrandayken geri alınabilsin (Mozilla'nın 5 saniyesi mesajdan kısaydı).
                UndoMiddleware(clearAfterMillis = com.gtarayici.browser.ui.feedback.Messenger.LONG_MS + 2_000),
                // "Parola kaydedilsin mi?" sorusunu uygulamanın kendi arayüzü gösterir.
                loginSavePrompts.middleware,
                formSavePrompts.middleware,
                PromptMiddleware(applicationScope),
                // Sayfa çevirisi (Firefox'un cihaz üzerinde çalışan çeviri sistemi).
                TranslationsMiddleware(engine, applicationScope, isTranslationsEnabled = { true }),
                // PDF sonuç eylemleri tüketilmezse depo hata fırlatır; bkz. PdfResultMiddleware.
                com.gtarayici.browser.engine.PdfResultMiddleware { success ->
                    if (success) {
                        messenger.success(com.gtarayici.browser.ui.feedback.UiText.res(R.string.pdf_saved))
                    } else {
                        messenger.error(com.gtarayici.browser.ui.feedback.UiText.res(R.string.pdf_failed))
                    }
                },
            ) + EngineMiddleware.create(engine),
        )
    }

    val privateTabs by lazy {
        com.gtarayici.browser.tabs.PrivateTabs(context, store, engine, tabsUseCases, settings, messenger, applicationScope) {
            webPlayer.current.value?.private == true
        }
    }
    val tabUnloader by lazy { com.gtarayici.browser.tabs.TabUnloader(store, settings, applicationScope, { batterySaver.active.value }) { com.gtarayici.browser.tabs.TabUnloader.memoryOf(context) } }

    /** Son kapatılan sekmeler (gizli sekmeler hariç). */
    val closedTabs by lazy { com.gtarayici.browser.tabs.ClosedTabs({ database.closedTabs() }, applicationScope) { profiles.byContextId(it)?.id } }
    val tabGroups by lazy { com.gtarayici.browser.tabs.TabGroups(context, store, applicationScope) }

    val sessionStorage by lazy { SessionStorage(context, engine, applicationScope = applicationScope) }

    val sessionUseCases by lazy { SessionUseCases(store) }
    val tabsUseCases by lazy { TabsUseCases(store) }
    val customTabsUseCases by lazy { CustomTabsUseCases(store, sessionUseCases.loadUrl) }
    val downloadsUseCases by lazy { DownloadsUseCases(store, downloadFileUtils) }
    val contextMenuUseCases by lazy { ContextMenuUseCases(store) }
    val trackingProtectionUseCases by lazy { TrackingProtectionUseCases(store, engine) }

    val historyRecorder by lazy {
        HistoryRecorder(
            store,
            database.history(),
            applicationScope,
            profileIdFor = { contextId -> profiles.byContextId(contextId)?.id },
            isFailed = { url -> url in errorPages.failedUrls.value },
        )
    }

    /** Kısa video akışları için isteğe bağlı günlük sınır. */
    val shortVideoLimit by lazy { com.gtarayici.browser.sites.ShortVideoLimit(context, settings.shortVideoLimit) }

    /** Ayarda seçilen süreden eski geçmiş kayıtlarını siler. */
    suspend fun trimHistory() {
        val before = settings.historyKeep.value.before(System.currentTimeMillis()) ?: return
        kotlinx.coroutines.withContext(Dispatchers.IO) { database.history().deleteOlderThan(before) }
        closedTabs.removeOlderThan(before)
    }

    val imageText by lazy { com.gtarayici.browser.ocr.ImageText(context, client) }
    val homeWallpapers by lazy { com.gtarayici.browser.ui.home.HomeWallpapers(context, settings, applicationScope) }
    val batterySaver by lazy { com.gtarayici.browser.network.BatterySaver(context, settings, applicationScope) }
    val dataSaver by lazy { com.gtarayici.browser.network.DataSaver(context, settings, applicationScope) }

    val extensions by lazy { ExtensionManager(context, engine, store, settings, applicationScope, dataSaver.active, proxyRouter, takeoverRules, compiledFilters, cacheStats::add, siteSettings::quietOff) }

    /** Reflex'in reklam ve izleyici engelleme motoru; hazır olunca eski sürümlerin kurduğu ayrı eklenti kaldırılır. */
    val reflexEngine by lazy {
        com.gtarayici.browser.reflex.ReflexEngine(engine, settings, applicationScope, siteSettings.adsOff, reflexStats::blocked) {
            extensions.removeLegacy(ExtensionManager.UBLOCK_ID)
        }
    }

    /** Karanlık teması olmayan siteleri karartan motor. */
    val darkSites by lazy { com.gtarayici.browser.sites.DarkSites(engine, settings, siteSettings.darkOff, applicationScope) }

    /** Reflex → Filtrelerim: kullanıcının gizlediği bölümler ve engellediği adresler. */
    val myFilters by lazy { com.gtarayici.browser.reflex.MyFilters(context).also { it.start(store, applicationScope) } }

    private val compiledFilters by lazy {
        kotlinx.coroutines.flow.combine(
            myFilters.saved, myFilters.session, settings.youtubeHideShorts, settings.youtubeHideRelated, settings.youtubeHideComments,
        ) { saved, session, shorts, related, comments ->
            val youtube = com.gtarayici.browser.reflex.YoutubeFocus.lines(shorts, related, comments)
            com.gtarayici.browser.reflex.FilterRules.compile(saved.filter { it.on }.map { it.text } + youtube, session)
        }
    }

    private val takeoverRules by lazy {
        kotlinx.coroutines.flow.combine(settings.ownPlayer, settings.ownPlayerAuto, siteSettings.sites, com.gtarayici.browser.player.TakeoverRules::of)
            .stateIn(
                applicationScope, kotlinx.coroutines.flow.SharingStarted.Eagerly,
                com.gtarayici.browser.player.TakeoverRules.of(settings.ownPlayer.value, settings.ownPlayerAuto.value, siteSettings.sites.value),
            )
    }

    /** Masaüstü için yapılmış eklentiler dahil, Firefox Eklentileri sitesindeki her eklentiyi ya da .xpi dosyasını kurar. */
    val desktopAddons by lazy {
        com.gtarayici.browser.extensions.DesktopAddonInstaller(context, client, extensions, store, messenger, applicationScope)
    }

    val mediaSessionFeature by lazy { MediaSessionFeature(context, MediaSessionService::class.java, store) }

    // PWA (ana ekrana yüklenen web uygulamaları)
    val manifestStorage by lazy { ManifestStorage(context) }
    val webAppShortcutManager by lazy { WebAppShortcutManager(context, client, manifestStorage) }
    val webAppUseCases by lazy { WebAppUseCases(context, store, webAppShortcutManager) }
    val webAppIntentProcessor by lazy {
        WebAppIntentProcessor(store, customTabsUseCases.addWebApp, sessionUseCases.loadUrl, manifestStorage)
    }

    val vpnCore by lazy { com.gtarayici.browser.vpn.VpnCore(context, applicationScope) }
    val vpn by lazy { VpnManager(context, applicationScope, vpnCore, proxyRouter, torPort = { tor.portForPrivate() }) }

    /** Trafiğin hangi yerel vekilden geçeceği (VPN, Tor). */
    val proxyRouter by lazy {
        com.gtarayici.browser.tor.ProxyRouter(com.gtarayici.browser.engine.GeckoPrefs::set, com.gtarayici.browser.engine.GeckoPrefs::clear)
    }

    /** Gizli sekmeler için isteğe bağlı Tor. */
    val tor by lazy { com.gtarayici.browser.tor.TorManager(context, settings, store, proxyRouter, applicationScope) { tabsUseCases.removePrivateTabs() } }
    val torGate by lazy {
        com.gtarayici.browser.tor.TorGate({ store }, { tor }, proxyRouter) { tabId, url -> sessionUseCases.loadUrl(url, tabId) }
    }
    /** Her profilin kendi VPN kuralı (genel ayarı izle, kapalı ya da belirli bir sunucu). */
    val profileVpn by lazy { com.gtarayici.browser.vpn.ProfileVpn(context, vpn, store, applicationScope) }
    val webApkInstaller by lazy { com.gtarayici.browser.webapk.WebApkInstaller(context, this) }
    val youtube by lazy { YouTubeDownloader(context, this) }
    /** Çok bağlantılı indirme yöneticisi (sayfa taraması, indirme bağlantıları). */
    /** Oynatıcıdan kayıt (sayfanın kendi oynatıcısının aldığı görüntü ve ses). */
    val playerRecorder by lazy { com.gtarayici.browser.downloads.recorder.PlayerRecorder(context, store, applicationScope) }

    val resourceScanner by lazy { com.gtarayici.browser.downloads.manager.ResourceScanner(store, applicationScope) }
    /** Kitaplık: e-kitaplar, çizgi romanlar, kitap gibi uzun PDF'ler. */
    val library by lazy { com.gtarayici.browser.library.Library(context) }

    /** Gizli kasa: şifreli dosyalar (gizli sekme indirmeleri ve kullanıcının ekledikleri). */
    private val lazyVault = lazy { com.gtarayici.browser.vault.Vault(context) }
    val vault by lazyVault

    /** Uygulamadan çıkılınca çözülmüş resimler bırakılır; hiç kullanılmamış bölümler bunun için kurulmaz. */
    fun forgetPictures() {
        if (lazyFeedImages.isInitialized()) feedImages.trimMemory()
        if (lazyVault.isInitialized()) vault.forgetThumbnails()
    }

    /** İsteğe bağlı kendi video oynatıcımız. */
    val pageTakeover by lazy { com.gtarayici.browser.player.PageTakeover(store, applicationScope) }
    val webPlayer by lazy { com.gtarayici.browser.player.WebPlayer(this) }

    val downloadQueue by lazy {
        com.gtarayici.browser.downloads.manager.DownloadQueue(
            context,
            client,
            store,
            applicationScope,
            vault = vault,
            encryptPrivate = { settings.encryptPrivateDownloads.value },
            // Tor ya da yalnızca gizli sekmelerde VPN açıksa gizli sekme indirmeleri oradan gider.
            privateProxy = { vpn.privatePort() },
            direct = { private -> com.gtarayici.browser.downloads.manager.ProxiedClient { vpn.javaProxy(private = private) } },
            userAgent = { runCatching { org.mozilla.geckoview.GeckoSession.getDefaultUserAgent() }.getOrNull() },
            prefs = downloadPrefs,
            journal = com.gtarayici.browser.downloads.manager.DownloadJournal(java.io.File(context.filesDir, "downloads/resume.json")),
            network = downloadNetwork.state,
            connections = { downloadPrefs.connections.value },
            // Motor bir sunucuya (HTTP/1.1) varsayılan olarak 6 bağlantı açar; fazlası sırada bekleyip zaman aşımına
            // uğrar ve indirme sürerken aynı sitenin sayfası da açılamaz. Sınır yalnızca indirme sırasında yükselir.
            onActive = { active ->
                val name = "network.http.max-persistent-connections-per-server"
                if (active) com.gtarayici.browser.engine.GeckoPrefs.set(name, 24) else com.gtarayici.browser.engine.GeckoPrefs.clear(name)
            },
        )
    }

    /** İndirme yöneticisi ayarları (kategoriler, yalnızca Wi-Fi, bağlantı sayısı). */
    val downloadPrefs by lazy { com.gtarayici.browser.downloads.manager.DownloadPrefs(context) }

    /** İndirmelerin bağlantı izleyicisi. */
    val downloadNetwork by lazy { com.gtarayici.browser.downloads.manager.DownloadNetwork(context).also { it.start() } }

    val sync by lazy {
        com.gtarayici.browser.sync.SyncManager(
            context,
            database,
            passwords,
            forms,
            com.gtarayici.browser.passwords.KeystoreLoginCipher(),
            applicationScope,
            proxy = { vpn.javaProxy(private = false) },
        )
    }

    val updater by lazy { com.gtarayici.browser.update.Updater(context, settings, applicationScope) }

    /** Ayar ekranındaki değişiklikleri çalışan motora anında uygular. */
    fun applyPrivacySettings() {
        engine.settings.trackingProtectionPolicy = trackingPolicy(settings.strictTracking.value)
        engine.settings.httpsOnlyMode = httpsMode(settings.httpsOnly.value)
        engine.settings.globalPrivacyControlEnabled = settings.globalPrivacyControl.value
        engine.settings.safeBrowsingPolicy = safeBrowsing(settings.linkGuard.value)
        engine.settings.loginAutofillEnabled = !settings.authBeforeFill.value
        applyDns(engine.settings)
        applyDeepProtection(engine.settings)
        applyGeckoPrefs()
    }

    /** Parmak izi ve yerel ağ koruması; izleyici ilkesi parmak izi ayarını da yazdığından ondan sonra uygulanır. */
    private fun applyDeepProtection(target: mozilla.components.concept.engine.Settings) {
        val fingerprint = settings.fingerprintGuard.value
        target.fingerprintingProtection = fingerprint == com.gtarayici.browser.reflex.FingerprintGuard.ALWAYS
        target.fingerprintingProtectionPrivateBrowsing = fingerprint != com.gtarayici.browser.reflex.FingerprintGuard.OFF
        val localNetwork = settings.localNetworkGuard.value
        target.lnaFeatureEnabled = localNetwork
        target.lnaBlockingEnabled = localNetwork
        target.lnaTrackerBlockingEnabled = localNetwork
    }

    /** Motor ayarlarında karşılığı olmayan Gecko tercihleri (çerez pencereleri vb.). */
    fun applyGeckoPrefs() {
        val cookieMode = if (settings.cookieBannerReject.value) COOKIE_BANNER_REJECT else COOKIE_BANNER_DISABLED
        GeckoPrefs.set("cookiebanners.service.mode", cookieMode)
        GeckoPrefs.set("cookiebanners.service.mode.privateBrowsing", cookieMode)
        // Başka siteye giderken hangi sayfadan gelindiği değil, yalnızca site adı gönderilir.
        GeckoPrefs.set("network.http.referer.XOriginTrimmingPolicy", if (settings.shortReferrer.value) 2 else 0)
        // WebRTC'nin VPN/vekil sunucuyu atlayıp gerçek IP'yi sızdırmasını önler.
        GeckoPrefs.set("media.peerconnection.ice.proxy_only_if_behind_proxy", true)
        GeckoPrefs.set("media.peerconnection.ice.default_address_only", true)
        // Arka planda (ör. ekran kapalıyken) oynatma listesindeki sonraki video başlayabilsin.
        GeckoPrefs.set("media.block-autoplay-until-in-foreground", false)
        // Bellek: boşta bekleyen yedek sayfa süreci tutulmaz, sayfa dosyaları RAM yerine depolamadaki önbellekte durur,
        // geri dönüş için bellekte en çok iki sayfa saklanır (ölçüm: ~30 MB ve bir süreç az, sayfa açılışı aynı).
        GeckoPrefs.set("dom.ipc.processPrelaunch.enabled", false)
        GeckoPrefs.set("browser.cache.memory.capacity", 4096)
        GeckoPrefs.set("browser.sessionhistory.max_total_viewers", 2)
        // Motor, izleyici sandığı ortak dosyaları (Google Fonts, Cloudflare'deki JS/CSS) saniyelerce geciktiriyordu;
        // gizlilik yararı yok, Mozilla da Firefox'ta kapattı (bug 2008101). Engelleme Reflex'in işidir, etkilenmez.
        GeckoPrefs.set("privacy.annotate_channels.strict_list.enabled", false)
        GeckoPrefs.set("privacy.annotate_channels.strict_list.pbmode.enabled", false)
        // Bağlantıların site adları ve "sonra lazım olabilir" dosyaları önceden sorulmaz/indirilmez (gizlilik, veri, pil).
        // Sayfanın istediği sunuculara önceden bağlanma ise açıktır (bkz. ProxyRouter).
        GeckoPrefs.set("network.dns.disablePrefetch", true)
        GeckoPrefs.set("network.dns.disablePrefetchFromHTTPS", true)
        GeckoPrefs.set("network.prefetch-next", false)
        // Adres doldurma, Mozilla'nın destek listesinde olmayan ülkelerde de (Türkiye) çalışsın.
        GeckoPrefs.set("extensions.formautofill.addresses.supported", "on")
        // Ülkesini sormayan formda motor bölgeye bakar; bilmezse ABD sayar, Türkiye'nin illerini geçersiz bulup atar ve
        // adresi kaydetmeyi hiç önermezdi. Bölge telefonun dilinden verilir (siteler göremez).
        java.util.Locale.getDefault().country.takeIf { it.length == 2 }?.let { GeckoPrefs.set("browser.search.region", it) }
        // Posta kodu istemeyen formlardaki adres de önerilsin; adres satırı yeter (bkz. FormSavePrompts).
        GeckoPrefs.set("extensions.formautofill.addresses.capture.requiredFields", "street-address")
        applyTileSize()
        // Cihaz üzerinde sayfa çevirisi.
        GeckoPrefs.set("browser.translations.enable", true)
    }

    /**
     * Motor sayfayı 1024x512'lik karolarla çizer; 1080 piksellik telefonda kalan 56 piksel için ikinci bir karo sütunu
     * tutuyordu. Karo ekranın genişliğine göre seçilir (ölçüm: çizim sürecinde 20-45 MB az, kaydırma aynı). Motor değeri
     * ekranı kurarken okur; burada ondan önce yazılır.
     */
    private fun applyTileSize() {
        val screen = android.content.res.Resources.getSystem().displayMetrics
        val size = com.gtarayici.browser.engine.TileSize.forScreen(screen.widthPixels, screen.heightPixels)
        GeckoPrefs.set("gfx.webrender.picture-tile-width", size.width)
        GeckoPrefs.set("gfx.webrender.picture-tile-height", size.height)
    }

    /** Güvenli DNS'in gerçekten çalışıp çalışmadığı ve DNS filtresinin engellediği siteler. */
    val secureDns by lazy {
        com.gtarayici.browser.network.SecureDns(
            context,
            settings,
            applicationScope,
            messenger,
            overVpn = {
                !vpn.privateOnly.value && vpn.status.value.let { it is com.gtarayici.browser.vpn.VpnStatus.Connected || it is com.gtarayici.browser.vpn.VpnStatus.Error }
            },
            apply = ::applyDnsSettings,
        )
    }

    /** DNS ayarı değişti: motora verilir ve çalıştığı denetlenir. */
    fun applyDnsSettings() {
        applyDns(engine.settings)
        secureDns.check()
    }

    private fun applyDns(target: mozilla.components.concept.engine.Settings) {
        val url = secureDns.url()
        // Hizmetin adını telefonun DNS'ine sormadan doğrudan bağlanılır (o DNS bu adı engelliyor olabilir).
        com.gtarayici.browser.network.SecureDns.addressOf(url)
            ?.let { GeckoPrefs.set("network.trr.bootstrapAddr", it) } ?: GeckoPrefs.clear("network.trr.bootstrapAddr")
        if (url == null) {
            target.dohSettingsMode = Engine.DohSettingsMode.DEFAULT
        } else {
            target.dohProviderUrl = url
            target.dohSettingsMode =
                if (settings.dnsStrict.value || secureDns.unfiltered.value) Engine.DohSettingsMode.MAX else Engine.DohSettingsMode.INCREASED
        }
    }

    /** Siteler uygulamanın temasını izler (uygulama karanlıksa karanlık temalı siteler de karanlık açılır). */
    private fun colorScheme(theme: com.gtarayici.browser.settings.ThemeMode) = when (theme) {
        com.gtarayici.browser.settings.ThemeMode.SYSTEM -> PreferredColorScheme.System
        com.gtarayici.browser.settings.ThemeMode.LIGHT -> PreferredColorScheme.Light
        com.gtarayici.browser.settings.ThemeMode.DARK -> PreferredColorScheme.Dark
    }

    /** Tema değişince sitelerin renk düzeni de değişir. */
    fun applyColorScheme() {
        engine.settings.preferredColorScheme = colorScheme(settings.theme.value)
    }

    private fun trackingPolicy(strict: Boolean) =
        if (strict) TrackingProtectionPolicy.strict() else TrackingProtectionPolicy.recommended()

    /** Zararlı yazılım ve kimlik avı siteleri (Google Güvenli Gezinme listesi, motorun içinde). */
    private fun safeBrowsing(enabled: Boolean) =
        arrayOf(if (enabled) mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy.RECOMMENDED else mozilla.components.concept.engine.EngineSession.SafeBrowsingPolicy.NONE)

    private fun httpsMode(enabled: Boolean) =
        if (enabled) Engine.HttpsOnlyMode.ENABLED else Engine.HttpsOnlyMode.DISABLED

    private companion object {
        const val COOKIE_BANNER_DISABLED = 0
        const val COOKIE_BANNER_REJECT = 1
    }
}
