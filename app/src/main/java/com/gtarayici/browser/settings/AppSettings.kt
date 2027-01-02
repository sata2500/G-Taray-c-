package com.gtarayici.browser.settings

import android.content.Context
import android.content.SharedPreferences
import com.gtarayici.browser.ui.theme.AppColor
import androidx.core.content.edit
import com.gtarayici.browser.search.SearchEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Adres çubuğunun sağındaki, kullanıcının seçtiği düğme. */
enum class ToolbarButton { NONE, RELOAD, HOME, NEW_TAB, SHARE, BOOKMARK, SAVE_PAGE, READ_ALOUD, FIRE }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Gizli sekmelerin görünümü: temanız korunup yalnız vurgular mor, tümü koyu mor ya da hiç renk değişmez. */
enum class PrivateLook { ACCENT, FULL, NONE }

/**
 * Gizli sekmeler ne zaman kendiliğinden kapanır: uygulama kapanınca ([minutes] 0), son kullanımdan bu kadar dakika sonra
 * ya da hiçbir zaman (null).
 */
enum class PrivateTabsKeep(val minutes: Long?) {
    APP_CLOSED(0), MINUTES_15(15), HOUR_1(60), HOURS_12(12 * 60), DAY_1(24 * 60), WEEK_1(7 * 24 * 60), ALWAYS(null);

    /** Sekmeler uygulama kapansa da kalsın diye (şifreli) saklanır mı. */
    val stored get() = this != APP_CLOSED

    fun expired(lastUsed: Long, now: Long): Boolean = stored && minutes != null && now - lastUsed > minutes * 60_000
}

/** Gezilen sayfalar geçmişte ne kadar kalır. */
enum class HistoryKeep(val days: Int?) {
    ALWAYS(null), DAYS_7(7), DAYS_30(30), DAYS_90(90), YEAR_1(365);

    /** Bu andan eski kayıtlar silinir; hiç silinmeyecekse null. */
    fun before(now: Long): Long? = days?.let { now - it * 24L * 60 * 60 * 1000 }
}

/** Menünün ana ızgarasında varsayılan olarak duran öğeler (en sık kullanılanlar). */
const val DEFAULT_MENU_PINS = "find,save_page,save_later,read_aloud,new_tab,private_tab,bookmarks,history,downloads,reading,vpn,fire"

/** Veri tasarrufu: kapalı, ölçülü/yavaş bağlantıda kendiliğinden ya da her zaman açık. */
enum class DataSaverMode { OFF, AUTO, ON }

/** Pil tasarrufu: kapalı, pil azalınca ya da telefonun pil tasarrufuyla kendiliğinden, her zaman. */
enum class BatterySaverMode { OFF, AUTO, ON }

/** Ana sayfanın zemini: temanın yumuşak renkleri, hazır manzaralar ya da kullanıcının fotoğrafı. */
enum class HomeWallpaper { NONE, DAWN, SEA, FOREST, NIGHT, PHOTO }

/** Sayfa önbelleğinin (HTTP disk önbelleği) en büyük boyutu; [AUTO] Gecko'nun kendi hesabıdır. */
enum class CacheSize(val megabytes: Int) { AUTO(0), MB_256(256), MB_512(512), GB_1(1024), GB_2(2048) }

/** DNS-over-HTTPS sağlayıcıları. [OFF] cihazın kendi DNS ayarını kullanır. */
enum class DnsProvider(val title: String, val url: String) {
    OFF("Sistem varsayılanı", ""),
    CLOUDFLARE("Cloudflare", "https://mozilla.cloudflare-dns.com/dns-query"),
    QUAD9("Quad9 (zararlı site engelleme)", "https://dns.quad9.net/dns-query"),
    ADGUARD("AdGuard (reklam engelleme)", "https://dns.adguard-dns.com/dns-query"),
    MULLVAD("Mullvad (reklam engelleme)", "https://adblock.dns.mullvad.net/dns-query"),
    NEXTDNS("NextDNS", "https://dns.nextdns.io"),
    CUSTOM("Özel adres", ""),
}

/**
 * Uygulama ayarları. Varsayılanlar "kur ve kullan" ilkesine göre en güvenli seçeneklerdir.
 */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_settings", Context.MODE_PRIVATE)

    /** Tüm ayarlar; yedekten geri yüklenince yeniden okunur. */
    private val registry = mutableListOf<Pref<*>>()

    private inner class Pref<T>(
        private val key: String,
        private val default: T,
        private val read: SharedPreferences.(String, T) -> T,
        private val write: SharedPreferences.Editor.(String, T) -> Unit,
    ) {
        private val state = MutableStateFlow(prefs.read(key, default))
        val flow: StateFlow<T> = state.asStateFlow()

        init {
            registry += this
        }

        fun reload() {
            state.value = prefs.read(key, default)
        }

        fun set(value: T) {
            prefs.edit { write(key, value) }
            state.value = value
        }
    }

    private fun bool(key: String, default: Boolean) =
        Pref(key, default, { k, d -> getBoolean(k, d) }, { k, v -> putBoolean(k, v) })

    private fun int(key: String, default: Int) =
        Pref(key, default, { k, d -> getInt(k, d) }, { k, v -> putInt(k, v) })

    private fun string(key: String, default: String) =
        Pref(key, default, { k, d -> getString(k, d) ?: d }, { k, v -> putString(k, v) })

    private fun strings(key: String) =
        Pref(key, emptySet<String>(), { k, d -> getStringSet(k, d)?.toSet() ?: d }, { k, v -> putStringSet(k, v) })

    private inline fun <reified E : Enum<E>> enum(key: String, default: E) = Pref(
        key,
        default,
        { k, d -> runCatching { enumValueOf<E>(getString(k, null) ?: "") }.getOrDefault(d) },
        { k, v -> putString(k, v.name) },
    )

    private val searchEnginePref = enum("search_engine", SearchEngine.DUCKDUCKGO)
    private val themePref = enum("theme", ThemeMode.SYSTEM)
    private val appColorPref = int("app_color", AppColor.PHONE)
    init { AppColor.seed = appColorPref.flow.value }

    private val strictPref = bool("strict_tracking", true)
    private val httpsPref = bool("https_only", true)
    private val gpcPref = bool("global_privacy_control", true)
    private val cookieBannerPref = bool("cookie_banner_reject", true)
    private val adBlockingPref = bool("ad_blocking", true)
    private val reflexListsPref = Pref(
        "reflex_lists",
        com.gtarayici.browser.reflex.ReflexLists(),
        { k, d -> getStringSet(k, null)?.let(com.gtarayici.browser.reflex.ReflexLists::of) ?: d },
        { k, v -> putStringSet(k, v.names()) },
    )
    private val hideAppBannersPref = bool("hide_app_banners", true)
    private val dnsPref = enum("dns_provider", DnsProvider.OFF)
    private val dnsCustomPref = string("dns_custom_url", "")
    private val dnsStrictPref = bool("dns_strict", false)
    private val lockPrivatePref = bool("lock_private_tabs", false)
    private val lockPrivateOnLeavePref = bool("lock_private_on_leave", true)
    private val pagePasskeysPref = bool("page_passkeys", true)
    private val authBeforeFillPref = bool("auth_before_fill", true)
    private val securePrivatePref = bool("secure_private_tabs", true)
    private val privateKeepPref = enum("private_tabs_keep", PrivateTabsKeep.APP_CLOSED)
    private val privateLookPref = enum("private_look", PrivateLook.ACCENT)
    private val encryptPrivateDownloadsPref = bool("encrypt_private_downloads", false)
    private val sitePushPref = bool("site_push", true)
    private val backgroundPlayPref = bool("background_play", true)
    private val sponsorBlockPref = bool("sponsorblock", true)
    private val youtubeShortsPref = bool("youtube_hide_shorts", false)
    private val youtubeRelatedPref = bool("youtube_hide_related", false)
    private val youtubeCommentsPref = bool("youtube_hide_comments", false)
    private val closeEmptyTabsPref = bool("close_empty_tabs", true)
    private val skipAmpPref = bool("skip_amp", true)
    private val autoPipPref = bool("auto_pip", true)
    private val inAppPipPref = bool("in_app_pip", false)
    private val autoUpdatePref = bool("auto_update_check", true)
    private val videoDownloadButtonPref = bool("video_download_button", true)
    private val pullToRefreshPref = bool("pull_to_refresh", true)
    private val toolbarButtonPref = enum("toolbar_button", ToolbarButton.NONE)
    private val historyKeepPref = enum("history_keep", HistoryKeep.ALWAYS)
    private val shortVideoLimitPref = int("short_video_limit", 0)
    private val wipeOnExitPref = bool("wipe_on_exit", false)
    private val toolbarSwipePref = bool("toolbar_swipe_tabs", true)
    private val unloadTabsPref = bool("unload_inactive_tabs", true)
    private val hideToolbarPref = bool("hide_toolbar_on_scroll", true)
    private val hintsPref = bool("contextual_hints", true)
    private val diagnosticsPref = bool("diagnostics_log", true)
    private val crashPromptPref = bool("crash_prompt", true)
    private val dataSaverPref = enum("data_saver", DataSaverMode.AUTO)
    private val batterySaverPref = enum("battery_saver", BatterySaverMode.AUTO)
    private val homeWallpaperPref = enum("home_wallpaper", HomeWallpaper.NONE)
    private val dataSaverImagesPref = bool("data_saver_block_images", false)
    private val cacheSizePref = enum("cache_size", CacheSize.MB_512)
    private val smartCachePref = bool("smart_cache", true)
    private val savePasswordsPref = bool("save_passwords", true)
    private val autofillPasswordsPref = bool("autofill_passwords", true)
    private val autofillAddressesPref = bool("autofill_addresses", true)
    private val autofillCardsPref = bool("autofill_cards", true)
    private val markColorPref = string("mark_color", "yellow")
    private val textZoomPref = int("text_zoom", 100)
    private val darkSitesPref = bool("dark_sites", false)
    private val darkLookPref = Pref(
        "dark_look",
        com.gtarayici.browser.sites.DarkLook(),
        { k, d ->
            com.gtarayici.browser.sites.DarkLook(
                getInt("${k}_brightness", d.brightness), getInt("${k}_warmth", d.warmth),
                getBoolean("${k}_black", d.black), getBoolean("${k}_dim_images", d.dimImages),
            )
        },
        { k, v ->
            putInt("${k}_brightness", v.brightness)
            putInt("${k}_warmth", v.warmth)
            putBoolean("${k}_black", v.black)
            putBoolean("${k}_dim_images", v.dimImages)
        },
    )
    private val searchSuggestionsPref = bool("search_suggestions", true)
    private val vpnKeepAlivePref = bool("vpn_keep_alive", true)
    private val customSearchPref = string("custom_search_url", "")
    private val linkGuardPref = bool("link_guard", true)
    private val fileScanPref = bool("file_scan", true)
    private val appLinksPref = enum("app_links", com.gtarayici.browser.links.AppLinksMode.ASK)
    private val appLinksAllowedPref = strings("app_links_allowed")
    private val ownPlayerPref = bool("own_player", false)
    private val ownPlayerAutoPref = bool("own_player_auto", true)
    private val fingerprintPref = enum("fingerprint_guard", com.gtarayici.browser.reflex.FingerprintGuard.PRIVATE)
    private val localNetworkPref = bool("local_network_guard", false)
    private val shortReferrerPref = bool("short_referrer", false)
    private val torPrivatePref = bool("tor_private", false)
    private val torPathPref = enum("tor_path", com.gtarayici.browser.tor.TorPath.AUTO)
    private val torBridgesPref = string("tor_bridges", "")
    private val cleanLinksPref = bool("clean_links", true)
    private val menuAutoPref = bool("menu_auto", true)
    private val menuUsagePref = string("menu_usage", "")
    private val menuPinsPref = string("menu_pins_v3", DEFAULT_MENU_PINS)

    val searchEngine get() = searchEnginePref.flow
    val theme get() = themePref.flow

    /** Arayüzün tohum rengi; [AppColor.PHONE] ise telefonun renkleri. */
    val appColor get() = appColorPref.flow
    val strictTracking get() = strictPref.flow
    val httpsOnly get() = httpsPref.flow
    val globalPrivacyControl get() = gpcPref.flow

    /** Reflex'in reklam ve izleyici engelleme motoru açık mı, hangi ek listeler kullanılıyor. */
    val adBlocking get() = adBlockingPref.flow
    val reflexLists get() = reflexListsPref.flow
    val cookieBannerReject get() = cookieBannerPref.flow

    /** Sitelerin "Uygulamayı aç" bantları ve pencereleri kaldırılsın mı (bkz. helper/quiet.js). */
    val hideAppBanners get() = hideAppBannersPref.flow
    val dnsProvider get() = dnsPref.flow
    val dnsCustomUrl get() = dnsCustomPref.flow
    val dnsStrict get() = dnsStrictPref.flow
    val lockPrivateTabs get() = lockPrivatePref.flow

    /** Gizli sekmeler, uygulamadan çıkmadan normal sekmeye geçince de kilitlensin. */
    val lockPrivateOnLeave get() = lockPrivateOnLeavePref.flow

    /** Tarayıcıda parola doldurulmadan önce kimlik sorulsun. */
    /** Sitelerde geçiş anahtarları G-Tarayıcı'da oluşturulup kullanılsın. */
    val pagePasskeys get() = pagePasskeysPref.flow
    val authBeforeFill get() = authBeforeFillPref.flow
    val securePrivateTabs get() = securePrivatePref.flow
    val privateTabsKeep get() = privateKeepPref.flow
    val privateLook get() = privateLookPref.flow
    /** Gizli sekmelerde indirilenler gizli kasaya şifreli kaydedilir. */
    val encryptPrivateDownloads get() = encryptPrivateDownloadsPref.flow
    val sitePush get() = sitePushPref.flow
    val backgroundPlay get() = backgroundPlayPref.flow
    val sponsorBlock get() = sponsorBlockPref.flow
    val youtubeHideShorts get() = youtubeShortsPref.flow
    val youtubeHideRelated get() = youtubeRelatedPref.flow
    val youtubeHideComments get() = youtubeCommentsPref.flow

    /** Hiç sayfa açılmamış sekmeler bir süre sonra kendiliğinden kapansın. */
    val closeEmptyTabs get() = closeEmptyTabsPref.flow

    /** Google'ın hızlı (AMP) kopyası yerine sitenin kendi sayfası açılsın. */
    val skipAmp get() = skipAmpPref.flow
    val autoPictureInPicture get() = autoPipPref.flow
    val inAppPictureInPicture get() = inAppPipPref.flow
    val autoUpdateCheck get() = autoUpdatePref.flow
    val videoDownloadButton get() = videoDownloadButtonPref.flow
    val pullToRefresh get() = pullToRefreshPref.flow
    val toolbarButton get() = toolbarButtonPref.flow
    val historyKeep get() = historyKeepPref.flow

    /** Shorts, Reels, TikTok gibi kısa video akışları için günlük sınır (dakika); 0: sınır yok. */
    val shortVideoLimit get() = shortVideoLimitPref.flow

    /** Uygulama kullanıcı tarafından kapatılınca tarama verileri silinir. */
    val wipeOnExit get() = wipeOnExitPref.flow
    val toolbarSwipeTabs get() = toolbarSwipePref.flow
    val unloadInactiveTabs get() = unloadTabsPref.flow
    val hideToolbarOnScroll get() = hideToolbarPref.flow
    val contextualHints get() = hintsPref.flow
    val diagnosticsLog get() = diagnosticsPref.flow
    val crashPrompt get() = crashPromptPref.flow
    val dataSaver get() = dataSaverPref.flow
    val batterySaver get() = batterySaverPref.flow
    val homeWallpaper get() = homeWallpaperPref.flow
    val dataSaverBlockImages get() = dataSaverImagesPref.flow
    val cacheSize get() = cacheSizePref.flow

    /** Sayfaların durağan parçaları önbellekten hemen gelir, tazelenmesi arkada yapılır. */
    val smartCache get() = smartCachePref.flow
    val savePasswords get() = savePasswordsPref.flow
    val autofillPasswords get() = autofillPasswordsPref.flow
    val markColor get() = markColorPref.flow
    val autofillAddresses get() = autofillAddressesPref.flow
    val autofillCards get() = autofillCardsPref.flow
    /** Sayfalardaki yazıların genel boyutu (yüzde); siteye özel boyut bunu geçersiz kılar. */
    val textZoom get() = textZoomPref.flow
    /** Karanlık teması olmayan sitelere de karanlık tema (Dark Reader eklentisiyle). */
    val darkSites get() = darkSitesPref.flow
    val darkLook get() = darkLookPref.flow
    /** Yazarken arama motorundan öneri alınsın mı (gizli sekmelerde hiç alınmaz). */
    val searchSuggestions get() = searchSuggestionsPref.flow
    /** VPN açıkken uygulama arka planda kapatılmasın (ön plan hizmeti). */
    val vpnKeepAlive get() = vpnKeepAlivePref.flow
    /** Özel arama motorunun adres kalıbı (%s aranan metin). */
    val customSearchUrl get() = customSearchPref.flow
    /** Menünün ana ızgarasındaki öğeler (sırasıyla, virgülle ayrılmış kimlikler); diğerleri "Daha fazla"da. */
    val menuPins get() = menuPinsPref.flow

    /** Zararlı site, sahte adres ve riskli dosya uyarıları (Reflex). */
    val linkGuard get() = linkGuardPref.flow

    /** İnen dosyalar zararlı yazılıma karşı telefonda taransın (Reflex). */
    val fileScan get() = fileScanPref.flow
    val fingerprintGuard get() = fingerprintPref.flow

    /** Siteler evdeki modem, yazıcı gibi yerel ağ aygıtlarına izinsiz erişemesin. */
    val localNetworkGuard get() = localNetworkPref.flow

    /** Başka siteye geçerken yalnızca site adı gönderilsin (Referer). */
    val shortReferrer get() = shortReferrerPref.flow

    /** Paylaşılan ve kopyalanan bağlantılardan izleme parametreleri çıkarılsın. */
    val torPrivate get() = torPrivatePref.flow
    val torPath get() = torPathPref.flow
    val torBridges get() = torBridgesPref.flow
    val cleanLinks get() = cleanLinksPref.flow
    val appLinks get() = appLinksPref.flow

    /** "Her zaman bu uygulamada aç" denen uygulamaların paket adları. */
    val appLinksAllowed get() = appLinksAllowedPref.flow

    /** Sayfalardaki videolar uygulamanın oynatıcısında açılabilsin. */
    val ownPlayer get() = ownPlayerPref.flow

    /** Video oynatılınca oynatıcı kendiliğinden açılsın (kapalıysa yalnızca düğmeyle). */
    val ownPlayerAuto get() = ownPlayerAutoPref.flow

    fun setLinkGuard(value: Boolean) = linkGuardPref.set(value)
    fun setFileScan(value: Boolean) = fileScanPref.set(value)
    fun setFingerprintGuard(value: com.gtarayici.browser.reflex.FingerprintGuard) = fingerprintPref.set(value)
    fun setLocalNetworkGuard(value: Boolean) = localNetworkPref.set(value)
    fun setShortReferrer(value: Boolean) = shortReferrerPref.set(value)
    fun setTorPrivate(value: Boolean) = torPrivatePref.set(value)
    fun setTorPath(value: com.gtarayici.browser.tor.TorPath) = torPathPref.set(value)
    fun setTorBridges(value: String) = torBridgesPref.set(value)
    fun setCleanLinks(value: Boolean) = cleanLinksPref.set(value)

    /** Bağlantının paylaşılacak hali. */
    fun shareable(url: String): String {
        val short = com.gtarayici.browser.engine.PageLimits.cut(url, com.gtarayici.browser.engine.PageLimits.SHARE)
        return if (cleanLinks.value) com.gtarayici.browser.reflex.LinkCleaner.clean(short) else short
    }
    fun setAppLinks(value: com.gtarayici.browser.links.AppLinksMode) = appLinksPref.set(value)
    fun setAppLinksAllowed(value: Set<String>) = appLinksAllowedPref.set(value)
    fun setOwnPlayer(value: Boolean) = ownPlayerPref.set(value)
    fun setOwnPlayerAuto(value: Boolean) = ownPlayerAutoPref.set(value)
    fun setSearchEngine(value: SearchEngine) = searchEnginePref.set(value)
    fun setTheme(value: ThemeMode) = themePref.set(value)

    fun setAppColor(value: Int) {
        appColorPref.set(value)
        AppColor.seed = value
    }
    fun setStrictTracking(value: Boolean) = strictPref.set(value)
    fun setHttpsOnly(value: Boolean) = httpsPref.set(value)
    fun setGlobalPrivacyControl(value: Boolean) = gpcPref.set(value)
    fun setAdBlocking(value: Boolean) = adBlockingPref.set(value)
    fun setReflexLists(value: com.gtarayici.browser.reflex.ReflexLists) = reflexListsPref.set(value)
    fun setCookieBannerReject(value: Boolean) = cookieBannerPref.set(value)

    fun setHideAppBanners(value: Boolean) = hideAppBannersPref.set(value)
    fun setDnsProvider(value: DnsProvider) = dnsPref.set(value)
    fun setDnsCustomUrl(value: String) = dnsCustomPref.set(value.trim())
    fun setDnsStrict(value: Boolean) = dnsStrictPref.set(value)
    fun setLockPrivateTabs(value: Boolean) = lockPrivatePref.set(value)
    fun setLockPrivateOnLeave(value: Boolean) = lockPrivateOnLeavePref.set(value)
    fun setPagePasskeys(value: Boolean) = pagePasskeysPref.set(value)
    fun setAuthBeforeFill(value: Boolean) = authBeforeFillPref.set(value)
    fun setSecurePrivateTabs(value: Boolean) = securePrivatePref.set(value)
    fun setPrivateTabsKeep(value: PrivateTabsKeep) = privateKeepPref.set(value)
    fun setPrivateLook(value: PrivateLook) = privateLookPref.set(value)
    fun setEncryptPrivateDownloads(value: Boolean) = encryptPrivateDownloadsPref.set(value)
    fun setSitePush(value: Boolean) = sitePushPref.set(value)
    fun setBackgroundPlay(value: Boolean) = backgroundPlayPref.set(value)
    fun setYoutubeHideShorts(value: Boolean) = youtubeShortsPref.set(value)
    fun setYoutubeHideRelated(value: Boolean) = youtubeRelatedPref.set(value)
    fun setYoutubeHideComments(value: Boolean) = youtubeCommentsPref.set(value)
    fun setCloseEmptyTabs(value: Boolean) = closeEmptyTabsPref.set(value)
    fun setSkipAmp(value: Boolean) = skipAmpPref.set(value)
    fun setSponsorBlock(value: Boolean) = sponsorBlockPref.set(value)
    fun setAutoPictureInPicture(value: Boolean) = autoPipPref.set(value)
    fun setInAppPictureInPicture(value: Boolean) = inAppPipPref.set(value)
    fun setAutoUpdateCheck(value: Boolean) = autoUpdatePref.set(value)
    fun setVideoDownloadButton(value: Boolean) = videoDownloadButtonPref.set(value)
    fun setPullToRefresh(value: Boolean) = pullToRefreshPref.set(value)
    fun setToolbarButton(value: ToolbarButton) = toolbarButtonPref.set(value)
    fun setHistoryKeep(value: HistoryKeep) = historyKeepPref.set(value)
    fun setShortVideoLimit(minutes: Int) = shortVideoLimitPref.set(minutes)
    fun setWipeOnExit(value: Boolean) = wipeOnExitPref.set(value)
    fun setToolbarSwipeTabs(value: Boolean) = toolbarSwipePref.set(value)
    fun setUnloadInactiveTabs(value: Boolean) = unloadTabsPref.set(value)
    fun setHideToolbarOnScroll(value: Boolean) = hideToolbarPref.set(value)
    fun setContextualHints(value: Boolean) = hintsPref.set(value)
    fun setDiagnosticsLog(value: Boolean) = diagnosticsPref.set(value)
    fun setCrashPrompt(value: Boolean) = crashPromptPref.set(value)
    fun setDataSaver(value: DataSaverMode) = dataSaverPref.set(value)
    fun setBatterySaver(value: BatterySaverMode) = batterySaverPref.set(value)
    fun setHomeWallpaper(value: HomeWallpaper) = homeWallpaperPref.set(value)
    fun setDataSaverBlockImages(value: Boolean) = dataSaverImagesPref.set(value)
    fun setCacheSize(value: CacheSize) = cacheSizePref.set(value)
    fun setSmartCache(value: Boolean) = smartCachePref.set(value)
    fun setSavePasswords(value: Boolean) = savePasswordsPref.set(value)
    fun setAutofillPasswords(value: Boolean) = autofillPasswordsPref.set(value)
    fun setMarkColor(value: String) = markColorPref.set(value)
    fun setAutofillAddresses(value: Boolean) = autofillAddressesPref.set(value)
    fun setAutofillCards(value: Boolean) = autofillCardsPref.set(value)
    fun setTextZoom(value: Int) = textZoomPref.set(value)
    fun setDarkLook(value: com.gtarayici.browser.sites.DarkLook) = darkLookPref.set(value)
    fun setDarkSites(value: Boolean) = darkSitesPref.set(value)
    fun setSearchSuggestions(value: Boolean) = searchSuggestionsPref.set(value)
    fun setVpnKeepAlive(value: Boolean) = vpnKeepAlivePref.set(value)
    /** Menü sayfanın türüne göre araç önersin. */
    val menuAuto get() = menuAutoPref.flow
    fun setMenuAuto(value: Boolean) = menuAutoPref.set(value)

    /** Hangi sayfa türünde hangi aracın kaç kez kullanıldığı (bkz. MenuUsage); site adı içermez. */
    val menuUsage get() = menuUsagePref.flow
    fun setMenuUsage(value: String) = menuUsagePref.set(value)

    fun setMenuPins(ids: List<String>) = menuPinsPref.set(ids.joinToString(","))
    fun setCustomSearchUrl(value: String) {
        customSearchPref.set(value.trim())
        com.gtarayici.browser.search.CustomSearch.template = value.trim()
    }

    init {
        com.gtarayici.browser.search.CustomSearch.template = customSearchPref.flow.value
    }

    /** Yedek için ayarların ham hali (anahtar → değer). */
    fun exportAll(): Map<String, Any?> = prefs.all.toMap()

    /** Yedekten gelen ayarları yazar ve uygulamadaki değerleri tazeler. Bilinmeyen türler atlanır. */
    fun importAll(values: Map<String, Any?>) {
        prefs.edit {
            values.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
        }
        registry.forEach { it.reload() }
        AppColor.seed = appColorPref.flow.value
        com.gtarayici.browser.search.CustomSearch.template = customSearchPref.flow.value
    }

    /** Bağlamsal ipuçlarının kalıcı durumu (bkz. ui/feedback/Hints). */
    val hintStore = object : com.gtarayici.browser.ui.feedback.HintStore {
        override val enabled get() = hintsPref.flow.value
        override fun isSeen(hint: com.gtarayici.browser.ui.feedback.Hint) = hint.key in seenHints()
        override fun markSeen(hint: com.gtarayici.browser.ui.feedback.Hint) =
            prefs.edit { putStringSet("hints_seen", seenHints() + hint.key) }
    }

    private fun seenHints(): Set<String> = prefs.getStringSet("hints_seen", null).orEmpty()

    /** Seçili DNS sağlayıcısının DoH adresi; kapalıysa null. */
    fun dohUrl(): String? = when (dnsProvider.value) {
        DnsProvider.OFF -> null
        DnsProvider.CUSTOM -> dnsCustomUrl.value.takeIf { it.startsWith("https://") }
        else -> dnsProvider.value.url
    }
}
