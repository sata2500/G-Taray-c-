package com.gtarayici.browser

import androidx.core.content.edit
import android.app.Application
import android.content.Context
import android.os.Looper
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import mozilla.components.browser.state.action.SystemAction
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.support.base.log.logger.Logger
import mozilla.components.support.ktx.android.content.isMainProcess
import mozilla.components.support.webextensions.WebExtensionSupport

class GTarayiciApplication : Application(), androidx.work.Configuration.Provider {
    val components by lazy { Components(this) }

    /** İş kimlikleri aralığı, sayfa izlemenin kendi işiyle (watch/WatchJob) çakışmasın diye sınırlıdır.
     * Zamanlanmış işler ilk gerektiğinde kurulur; her açılışta kurmak ana iş parçacığında 4-5 ms sürüyordu. */
    override val workManagerConfiguration get() = androidx.work.Configuration.Builder().setJobSchedulerJobIdRange(0, 4_000_000).build()

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        StartupWarmup.start(this)
    }

    override fun onCreate() {
        super.onCreate()
        // GeckoView içerik süreçleri de bu sınıfı başlatır; yalnızca ana süreçte kurulum yapılır.
        if (!isMainProcess()) return

        // Hata ayıklama sürümünde ana iş parçacığında disk/ağ erişimi ve sızıntılar günlüğe yazılır (logcat: StrictMode).
        // Açılıştan sonra (ilk kare çizildikten sonra) açılır: açılıştaki ihlallerin neredeyse tamamı Gecko/Mozilla
        // kitaplıklarından gelir ve günlüğe yazmak açılışı ~1,2 sn yavaşlatıp ölçümleri bozuyordu. İlk "boşta" anı
        // etkinlik açılmadan önce gelebildiği için süreli gecikme kullanılır.
        if (BuildConfig.DEBUG) {
            android.os.Handler(Looper.getMainLooper()).postDelayed({
                android.os.StrictMode.setThreadPolicy(
                    android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build(),
                )
                android.os.StrictMode.setVmPolicy(
                    android.os.StrictMode.VmPolicy.Builder()
                        .detectLeakedClosableObjects()
                        .detectLeakedRegistrationObjects()
                        .detectActivityLeaks()
                        .penaltyLog()
                        .build(),
                )
            }, STRICT_MODE_DELAY_MS)
        }

        // Tanılama kaydı ve çökme yakalayıcı her şeyden önce kurulur ki açılıştaki sorunlar da kaydedilsin.
        com.gtarayici.browser.diagnostics.Diagnostics.init(
            java.io.File(filesDir, "diagnostics/log.txt"),
            enabled = { components.settings.diagnosticsLog.value },
        )
        components.crashReporter.install()
        com.gtarayici.browser.diagnostics.Diagnostics.log("uygulama açıldı · ${BuildConfig.VERSION_NAME}", "uygulama")

        // Profil listesi veritabanından, VPN ayarları şifreli depodan okunur; ana iş parçacığı sıra onlara gelince
        // (telefonda 25 ms kadar) beklemesin diye motor başlarken arka planda hazırlanır. İkisi de motora bağlı değildir.
        kotlin.concurrent.thread(name = "gt-hazirlik") { runCatching { components.profiles; components.vpn } }
        components.engine.warmUp()
        components.applyGeckoPrefs()
        components.accessibilityGate.start()
        if (components.settings.adBlocking.value) com.gtarayici.browser.reflex.EngineWake.start(components.runtime, components.applicationScope)
        components.dataSaver.start()
        components.batterySaver.start()
        components.siteSettingsApplier.start()
        components.pagePasskeys.start(this)
        com.gtarayici.browser.media.BackgroundAutoplay(
            components.store, components.permissionStorage, components.applicationScope,
        ) { components.dataSaver.active.value || components.batterySaver.active.value }.start(this)
        // Telefonun duvar kâğıdı renkleri (Android 12+) ve uygulamanın teması, Mozilla'nın pencerelerine de uygulanır.
        com.google.android.material.color.DynamicColors.applyToActivitiesIfAvailable(this)
        applyNightMode(components.settings.theme.value)
        components.applicationScope.launch {
            components.settings.theme.collect {
                components.applyColorScheme()
                applyNightMode(it)
            }
        }
        components.applicationScope.launch {
            components.settings.theme.drop(1).collect {
                components.tabThumbnails.clearAll(components.store.state.tabs.map { it.id to it.content.private })
            }
        }
        initExtensions()
        // İlk sekmenin penceresi önceden açılır. Motor, reklam engelleyicinin sürecini ancak ilk pencere açıldıktan sonra
        // başlatıyor; pencere geç açılınca ilk sayfa engelleyicinin uyanmasını bekliyordu.
        components.engine.speculativeCreateSession(private = false, contextId = components.profiles.activeProfile.contextId)
        components.profileVpn.start(components.profiles.active)
        components.vpnNotifier.start()
        components.tor.start()
        components.torGate.start(components.applicationScope)
        com.gtarayici.browser.media.BackgroundPlayback(this, components.store, components.settings, components.applicationScope).start()
        reloadFailedPagesOnVpnConnect()
        components.mediaSessionFeature.start()
        components.siteNotifications.start()
        components.sitePush.start()
        components.pageMarks.start()
        components.pageWatcher.start(components.proxyRouter.normal, components.profiles.active, components.profileVpn.rules, components.profiles.profiles)
        components.historyRecorder.start()
        components.sync.start()
        // target="_blank", window.open ve giriş pencereleri yeni sekmede açılır.
        com.gtarayici.browser.tabs.WindowRequests(components.store, components.tabsUseCases, components.applicationScope) {
            startActivity(
                android.content.Intent(this, BrowserActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }.start()
        com.gtarayici.browser.diagnostics.startDiagnosticsWatchers(components)
        com.gtarayici.browser.diagnostics.HealthWatchers.start(this, components.store, components.applicationScope)
        // Sistem çağrısı; VPN'in ağ kaydıyla aynı kilidi beklediği için ana iş parçacığını 25 ms'ye kadar durduruyordu.
        components.applicationScope.launch(Dispatchers.Default) {
            com.gtarayici.browser.ui.feedback.startNetworkMonitor(
                this@GTarayiciApplication,
                com.gtarayici.browser.ui.feedback.NetworkStatusReporter(components.messenger, components.applicationScope),
            )
        }
        com.gtarayici.browser.downloads.DownloadCompletionNotifier(components.store, components.messenger, components.applicationScope) {
            components.downloadFileUtils.openFile(fileName = it.fileName, directoryPath = it.directoryPath, contentType = it.contentType)
        }.start()
        restoreTabs()
        // Açılışı geciktirmemek için acil olmayan işler ilk ekran çizildikten sonra (ana iş parçacığı boşken) yapılır.
        Looper.myQueue().addIdleHandler {
            components.downloadsUseCases.restoreDownloads()
            // Önceki oturumda yarım kalan indirmeler kayıttan geri yüklenip kaldığı yerden sürer; kaydı olmayanlar
            // (ör. parçalı indirmeyi desteklemeyen sunucular) "başarısız" gösterilir ve "Yeniden dene" ile baştan alınır.
            components.applicationScope.launch {
                kotlinx.coroutines.delay(1_500)
                kotlinx.coroutines.withContext(Dispatchers.IO) { components.downloadQueue.restore() }
                components.downloadQueue.markInterrupted()
            }
            // Normal sekmelerde indirilen kitaplar kitaplığa kendiliğinden eklenir.
            components.library.start(components.store, components.applicationScope)
            // Önceki oturumda yarım kalan, kasaya gidecek indirmelerin şifresiz geçici parçaları silinir.
            components.applicationScope.launch(Dispatchers.IO) { components.vault.cleanIncoming() }
            components.applicationScope.launch(Dispatchers.IO) {
                components.manifestStorage.warmUpScopes(System.currentTimeMillis())
            }
            allowMediaSiteAutoplay()
            com.gtarayici.browser.ui.AppShortcuts.publish(this)
            components.tabUnloader.start()
            components.dangerList.start()
            components.fileGuard.start()
            components.applicationScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { components.passwords.upgrade() }
                runCatching { components.forms.upgrade() }
            }
            // Seçilen süreden eski geçmiş: açılışta ve uygulama açık kaldıkça birkaç saatte bir; ayar değişince hemen.
            components.applicationScope.launch {
                components.settings.historyKeep.collectLatest { keep ->
                    while (keep.days != null) {
                        components.trimHistory()
                        kotlinx.coroutines.delay(HISTORY_TRIM_MS)
                    }
                }
            }
            false
        }
    }

    /**
     * Oynatma listelerinde sonraki videonun ekran kapalıyken de başlayabilmesi için YouTube'da
     * sesli otomatik oynatmaya izin verilir (diğer sitelerde engelli kalır). Bir kez yapılır.
     */
    private fun allowMediaSiteAutoplay() {
        val prefs = getSharedPreferences("gtarayici_state", MODE_PRIVATE)
        if (prefs.getBoolean("media_autoplay_allowed", false)) return
        components.applicationScope.launch {
            MEDIA_SITES.forEach { origin ->
                val existing = components.permissionStorage.findSitePermissionsBy(origin, includeTemporary = false, private = false)
                if (existing == null) {
                    components.permissionStorage.save(
                        SitePermissions(
                            origin = origin,
                            autoplayAudible = SitePermissions.AutoplayStatus.ALLOWED,
                            autoplayInaudible = SitePermissions.AutoplayStatus.ALLOWED,
                        ),
                        request = null,
                        private = false,
                    )
                }
            }
            prefs.edit { putBoolean("media_autoplay_allowed", true) }
        }
    }

    private fun initExtensions() {
        try {
            WebExtensionSupport.initialize(
                runtime = components.engine,
                store = components.store,
                openPopupInTab = false,
                onNewTabOverride = { _, engineSession, url, selected, isPrivate ->
                    components.tabsUseCases.addTab(
                        url,
                        selectTab = selected,
                        engineSession = engineSession,
                        private = isPrivate,
                        contextId = components.profiles.activeProfile.contextId,
                    )
                },
                onCloseTabOverride = { _, sessionId -> components.tabsUseCases.removeTab(sessionId) },
                onSelectTabOverride = { _, sessionId -> components.tabsUseCases.selectTab(sessionId) },
                onExtensionsLoaded = { components.extensions.refresh() },
            )
            components.secureDns.probe = components.extensions::dnsSecure
            components.extensions.onPasskey = components.pagePasskeys::onMessage
            components.extensions.passkeysReady = components.pagePasskeys::ready
            components.extensions.onRegion = { components.formSavePrompts.onRegion(it) }
            components.extensions.onHelperReady = {
                components.secureDns.check(wait = 4_000)
                components.resourceScanner.attach(it)
                components.playerRecorder.attach(it)
                components.webPlayer.listen()
                components.pageTakeover.attach(it)
            }
            components.extensions.start()
            com.gtarayici.browser.reflex.ReflexEngine.migrateChoice(this, components.settings)
            components.reflexEngine.start()
            // uBlock Origin, yerine geçen motor hazır olunca kaldırılır (bkz. Components.reflexEngine); engelleme kapalıysa hemen.
            components.extensions.removeLegacy(com.gtarayici.browser.extensions.ExtensionManager.DARK_READER_ID)
            if (!components.settings.adBlocking.value) components.extensions.removeLegacy(com.gtarayici.browser.extensions.ExtensionManager.UBLOCK_ID)
            components.darkSites.start()
            // Firefox Eklentileri sitesinde Android'e işaretlenmemiş bir eklentinin sayfası açılınca "Kur" önerilir.
            components.desktopAddons.watchAmoPages()
        } catch (e: UnsupportedOperationException) {
            Logger.error("Eklenti desteği başlatılamadı", e)
        }
    }

    private fun applyNightMode(theme: com.gtarayici.browser.settings.ThemeMode) {
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            when (theme) {
                com.gtarayici.browser.settings.ThemeMode.SYSTEM -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                com.gtarayici.browser.settings.ThemeMode.LIGHT -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                com.gtarayici.browser.settings.ThemeMode.DARK -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            },
        )
    }

    /** VPN (yeniden) bağlanınca, bağlantı hatası gösteren sekmeler kendiliğinden yenilenir. */
    private fun reloadFailedPagesOnVpnConnect() {
        components.applicationScope.launch {
            components.vpn.status
                .map { it is com.gtarayici.browser.vpn.VpnStatus.Connected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (!connected) return@collect
                    val failed = components.errorPages.failedUrls.value
                    (components.store.state.tabs + components.store.state.customTabs)
                        .filter { it.content.url in failed && it.engineState.engineSession != null }
                        .forEach { components.sessionUseCases.reload(it.id) }
                }
        }
    }

    private fun restoreTabs() {
        components.applicationScope.launch {
            // Sekmeler, reklam engelleyici yüklenince ve (açık bırakıldıysa) VPN bağlanınca geri yüklenir; böylece ilk
            // sayfa reklamlarla ya da "vekil bağlantısı reddedildi" hatasıyla açılmaz. Beklemenin üst sınırı vardır.
            val started = android.os.SystemClock.uptimeMillis()
            components.extensions.awaitLoaded(EXTENSIONS_WAIT_MS)
            if (components.vpn.status.value == com.gtarayici.browser.vpn.VpnStatus.Connecting) {
                kotlinx.coroutines.withTimeoutOrNull(VPN_WAIT_MS) {
                    components.vpn.status.first { it != com.gtarayici.browser.vpn.VpnStatus.Connecting }
                }
            }
            val waited = android.os.SystemClock.uptimeMillis() - started
            if (waited > 300) com.gtarayici.browser.diagnostics.Diagnostics.log("sekmeler $waited ms beklendi (eklentiler/VPN)", "açılış")
            if (components.settings.wipeOnExit.value && components.wiper.closedByUser()) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { components.sessionStorage.clear() }
                components.wiper.wipe()
            }
            try {
                components.privateTabs.restore()
                components.tabsUseCases.restore(components.sessionStorage)
            } finally {
                components.tabsRestored.value = true
            }
            components.tabGroups.start()
            components.sessionStorage
                .autoSave(components.store)
                .periodicallyInForeground(interval = 30, unit = TimeUnit.SECONDS)
                .whenGoingToBackground()
                .whenSessionsChange()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Telefonun yazı ölçeği değişirse sayfalardaki yazı boyutu da güncellenir.
        if (isMainProcess()) components.siteSettingsApplier.onConfigurationChanged()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (isMainProcess()) {
            components.store.dispatch(SystemAction.LowMemoryAction(level))
            components.icons.onTrimMemory(level)
            if (level >= TRIM_MEMORY_UI_HIDDEN) {
                components.tabUnloader.checkNow(leaving = true)
                components.tabThumbnails.trim(leaving = true)
                components.forgetPictures()
            }
        }
    }
}

private const val EXTENSIONS_WAIT_MS = 3_000L
private const val VPN_WAIT_MS = 8_000L

private val MEDIA_SITES = listOf(
    "https://www.youtube.com",
    "https://m.youtube.com",
    "https://music.youtube.com",
)

val Context.components: Components
    get() = (applicationContext as GTarayiciApplication).components

/** Hata ayıklama sürümünde StrictMode, açılış ölçümünü etkilemesin diye bu kadar sonra açılır. */
private const val STRICT_MODE_DELAY_MS = 5_000L

/** Seçilen süreden eski geçmiş, uygulama açık kaldıkça bu aralıkla da silinir. */
private const val HISTORY_TRIM_MS = 6 * 60 * 60 * 1000L
