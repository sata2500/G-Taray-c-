package com.gtarayici.browser.extensions

import com.gtarayici.browser.diagnostics.Diagnostics
import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.settings.AppSettings
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.lib.state.ext.flow
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.support.base.log.logger.Logger
import org.json.JSONObject

/**
 * Eklentileri yönetir: hazır gelen uBlock Origin ve G-Tarayıcı yardımcısını kurar,
 * kullanıcının kurduğu eklentileri listeler, açar/kapatır, kaldırır ve günlük olarak günceller.
 */
class ExtensionManager(
    private val context: Context,
    private val engine: Engine,
    private val store: BrowserStore,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    /** Veri tasarrufu açıkken yardımcı eklenti sitelere `Save-Data: on` başlığını gönderir. */
    private val saveData: StateFlow<Boolean> = MutableStateFlow(false),
    /** VPN yalnızca gizli sekmelerde kullanılıyorsa yerel vekil portu: yardımcı eklenti gizli sekmeleri oraya yönlendirir. */
    private val router: com.gtarayici.browser.tor.ProxyRouter? = null,
    /** Videoların uygulamanın oynatıcısında açılması. */
    private val takeover: StateFlow<com.gtarayici.browser.player.TakeoverRules> = MutableStateFlow(com.gtarayici.browser.player.TakeoverRules()),
    /** Kullanıcının kendi filtreleri, yardımcı eklentinin beklediği biçimde (bkz. FilterRules.compile). */
    private val filters: kotlinx.coroutines.flow.Flow<JSONObject> = kotlinx.coroutines.flow.emptyFlow(),
    /** Akıllı önbelleğin sayıları: istenen dosyalar, önbellekten gelenler, bu sayede indirilmeyen bayt. */
    private val onCacheCount: (files: Int, hits: Int, bytes: Long) -> Unit = { _, _, _ -> },
    /** Sade sayfanın kapatıldığı siteler ("www." olmadan). */
    private val quietOff: () -> List<String> = { emptyList() },
) {
    private val logger = Logger("ExtensionManager")
    private val prefs = context.getSharedPreferences("gtarayici_extensions", Context.MODE_PRIVATE)

    private val _installed = MutableStateFlow<List<WebExtension>>(emptyList())
    val installed: StateFlow<List<WebExtension>> = _installed.asStateFlow()

    /** Kullanıcıya sormadan onaylanacak (uygulamayla birlikte gelen) eklentiler. */
    private val autoApprove = mutableSetOf<String>()

    /**
     * Gömülü uBlock Origin kurulumu sürüyor mu? Yavaş telefonlarda kurulum, açılıştaki sağlık denetiminden
     * ([ensureAdBlocker], 4 sn sonra) uzun sürebiliyor; o zaman ikinci bir kurulum başlıyor, ilk izin istemi
     * otomatik onaylanınca ikincisi kullanıcıya "uBlock Origin eklensin mi?" diye görünüyordu.
     */
    private val ublockInstalling = AtomicBoolean(false)

    fun isAutoApproved(id: String): Boolean = id in autoApprove

    private val _videoRect = MutableStateFlow<VideoRect?>(null)

    /** Oynayan videonun sayfadaki son konumu (CSS pikseli); PiP geçiş animasyonu ve son kare için. */
    val videoRect: StateFlow<VideoRect?> = _videoRect.asStateFlow()

    private val _pageGestures = MutableStateFlow(com.gtarayici.browser.engine.PageGestures())

    /** Sayfaların dikey hareketlerle ilişkisi: kısa video akışı mı, aşağı çekerek yenilenebilir mi. */
    val pageGestures: StateFlow<com.gtarayici.browser.engine.PageGestures> = _pageGestures.asStateFlow()

    private val _videoVisibility = MutableStateFlow(VideoVisibility())

    /**
     * Oynayan video var ama görünmüyor (ör. YouTube Music şarkı modu: yalnızca ses ve kapak resmi). Bu durumda
     * uygulamadan çıkınca küçük pencere (PiP) açılmaz, ses arka planda sürer.
     */
    val videoVisibility: StateFlow<VideoVisibility> = _videoVisibility.asStateFlow()

    /**
     * [url] sayfasındaki videonun konumu. Bilgi başka bir sekmenin sayfasından geldiyse null: video bilgisi tek bir
     * değer olarak tutulduğundan, ör. arka plandaki YouTube Müzik sekmesi başka sitedeki videoyu etkilemesin.
     */
    fun videoRectFor(url: String?): VideoRect? = _videoRect.value?.takeIf { samePage(it.page, url) }

    /** Son bilinen video piksel boyutu ve geldiği sayfa ("görünmüyor" bildirimleriyle silinmez). */
    @Volatile private var lastVideoSize: Triple<Int, Int, String?>? = null

    /** [url] sayfasındaki videonun son bilinen gerçek boyutu (genişlik, yükseklik). */
    fun videoSizeFor(url: String?): Pair<Int, Int>? {
        videoRectFor(url)?.takeIf { it.naturalWidth > 0 && it.naturalHeight > 0 }?.let { return it.naturalWidth to it.naturalHeight }
        val size = lastVideoSize ?: return null
        return if (samePage(size.third, url)) size.first to size.second else null
    }

    /** [url] sayfasında oynayan video yalnızca ses mi (görüntü gizli)? */
    fun videoHiddenFor(url: String?): Boolean = _videoVisibility.value.hidden(url)

    /** Yardımcı eklenti kurulunca çağrılır (ör. sayfa taraması için sekme bağlantıları). */
    var onHelperReady: (WebExtension) -> Unit = {}

    fun start() {
        // Uygulamayla gelen eklentilerin izin istemi kullanıcıya gösterilmeden onaylanır.
        scope.launch {
            store.flow().map { it.webExtensionPromptRequest }.distinctUntilChanged().collect { request ->
                if (request is WebExtensionPromptRequest.AfterInstallation.Permissions.Required &&
                    autoApprove.remove(request.extension.id)
                ) {
                    request.onConfirm(PermissionPromptResponse(isPermissionsGranted = true, isPrivateModeGranted = true))
                    store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                }
            }
        }
        installHelper()
        installBundledUBlockOnce()
        refresh()
        // Reklam engelleyicinin sağlığı: kurulu, açık ve gizli sekmelerde izinli mi? Değilse düzeltilir.
        scope.launch {
            kotlinx.coroutines.delay(4_000)
            ensureAdBlocker()
        }
        updateIfDue()
        // "Sitelere karanlık tema" ayarı Dark Reader eklentisini kurar/açar/kapatır.
        scope.launch { settings.darkSites.drop(1).collect { applyDarkReader(it) } }
    }

    /**
     * Dark Reader'ı ayara göre açar veya kapatır. Kurulu değilse addons.mozilla.org'dan kurulur (kullanıcı ayarı
     * kendisi açtığı için izin istemi sorulmadan onaylanır). Kapatınca eklenti kaldırılmaz, yalnızca devre dışı kalır.
     */
    private fun applyDarkReader(enabled: Boolean) {
        engine.listInstalledWebExtensions(onSuccess = { list ->
            val existing = list.firstOrNull { it.id == DARK_READER_ID }
            when {
                existing != null -> if (existing.isEnabled() != enabled) setEnabled(existing, enabled)
                enabled -> {
                    autoApprove += DARK_READER_ID
                    install(DARK_READER_URL) { result ->
                        result.onSuccess { setAllowedInPrivate(it, true) }
                            .onFailure {
                                logger.warn("Dark Reader kurulamadı", it)
                                autoApprove -= DARK_READER_ID
                                settings.setDarkSites(false)
                                onDarkReaderFailed(it)
                            }
                    }
                }
            }
        })
    }

    /** Dark Reader kurulamazsa (ör. internet yok) arayüze bildirilir. */
    var onDarkReaderFailed: (Throwable) -> Unit = {}

    /**
     * Motor kurulu eklentileri yükleyene kadar bekler (en fazla [timeoutMs]). Açılışta sekmeler bundan sonra geri
     * yüklenir; aksi halde ilk sayfa uBlock Origin hazır olmadan, reklamlar engellenmeden açılabiliyordu.
     */
    suspend fun awaitLoaded(timeoutMs: Long) {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
                engine.listInstalledWebExtensions(
                    onSuccess = { if (continuation.isActive) continuation.resumeWith(Result.success(Unit)) },
                    onError = { if (continuation.isActive) continuation.resumeWith(Result.success(Unit)) },
                )
            }
        }
    }

    fun refresh() {
        engine.listInstalledWebExtensions(
            // Yerleşik eklentiler (yardımcı eklenti, Mozilla'nın okuma görünümü) kullanıcıya gösterilmez; kapatılırsa
            // ilgili özellikler bozulur.
            onSuccess = { list -> _installed.value = list.filterNot { it.isBuiltIn() }.sortedBy { it.displayName() } },
            onError = { logger.warn("Eklentiler listelenemedi", it) },
        )
    }

    fun setEnabled(extension: WebExtension, enabled: Boolean) {
        // Kullanıcı reklam engelleyiciyi kendisi kapattıysa açılışta yeniden açılmaz.
        if (extension.id == UBLOCK_ID) prefs.edit { putBoolean(KEY_UBLOCK_USER_DISABLED, !enabled) }
        val done = {
            refresh()
            // Ayarlardaki ve ana sayfadaki koruma durumu da hemen güncellensin.
            if (extension.id == UBLOCK_ID) checkAdBlocker(mayEnable = false)
        }
        if (enabled) {
            engine.enableWebExtension(extension, onSuccess = { done() }, onError = { done() })
        } else {
            engine.disableWebExtension(extension, onSuccess = { done() }, onError = { done() })
        }
    }

    fun setAllowedInPrivate(extension: WebExtension, allowed: Boolean) {
        engine.setAllowedInPrivateBrowsing(extension, allowed, onSuccess = { refresh() }, onError = { refresh() })
    }

    fun uninstall(extension: WebExtension) {
        engine.uninstallWebExtension(extension, onSuccess = { refresh() }, onError = { _, _ -> refresh() })
    }

    /** AMO veya başka bir adresten (.xpi) eklenti kurar. İzin istemi arayüzde gösterilir. */
    fun install(url: String, onDone: (Result<WebExtension>) -> Unit = {}) {
        engine.installWebExtension(
            url,
            onSuccess = {
                refresh()
                onDone(Result.success(it))
            },
            onError = { onDone(Result.failure(it)) },
        )
    }

    private fun installHelper() {
        engine.installBuiltInWebExtension(
            id = HELPER_ID,
            url = "resource://android/assets/extensions/helper/",
            onSuccess = { extension ->
                registerHelperMessages(extension)
                onHelperReady(extension)
                // Arka planda oynatma ve resim içinde resim gizli sekmelerde de çalışsın.
                if (!extension.isAllowedInPrivateBrowsing()) setAllowedInPrivate(extension, true)
            },
            onError = { logger.error("Yardımcı eklenti kurulamadı", it) },
        )
    }

    /** Yardımcı eklentinin arka plan betiğine açık bağlantı; ayar değişiklikleri buradan iletilir. */
    private var helperPort: Port? = null

    private fun postSaveData(port: Port? = helperPort) {
        runCatching { port?.postMessage(JSONObject().put("type", "save-data").put("on", saveData.value)) }
    }

    private var cookieHostsReply: kotlinx.coroutines.CompletableDeferred<List<String>>? = null

    /** Çerezi olan sitelerin adları (yalnızca silme sırasında istenir); yanıt gelmezse boş liste. */
    suspend fun cookieHosts(): List<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        val port = helperPort ?: return@withContext emptyList()
        val reply = kotlinx.coroutines.CompletableDeferred<List<String>>().also { cookieHostsReply = it }
        runCatching { port.postMessage(JSONObject().put("type", "cookie-hosts")) }
        kotlinx.coroutines.withTimeoutOrNull(4_000) { reply.await() }.orEmpty()
    }

    private fun postSmartCache(port: Port? = helperPort) {
        runCatching { port?.postMessage(JSONObject().put("type", "smart-cache").put("on", settings.smartCache.value)) }
    }

    private fun postPrivateProxy(port: Port? = helperPort) {
        val route = router?.helper?.value ?: return
        runCatching {
            port?.postMessage(
                JSONObject().put("type", "private-proxy")
                    .put("port", route.private ?: JSONObject.NULL)
                    .put("normal", route.normal ?: JSONObject.NULL)
                    .put("strict", route.strict)
                    .put("salt", route.salt),
            )
        }
    }

    private fun postTakeover(port: Port? = helperPort) {
        val rules = takeover.value
        runCatching {
            port?.postMessage(JSONObject().put("type", "takeover").put("on", rules.on).put("off", org.json.JSONArray(rules.off)))
        }
    }

    private var lastFilters: JSONObject? = null

    private fun postFilters(port: Port? = helperPort) {
        val message = lastFilters ?: return
        runCatching { port?.postMessage(message) }
    }

    private fun registerHelperMessages(extension: WebExtension) {
        scope.launch { saveData.collect { postSaveData() } }
        scope.launch { settings.smartCache.collect { postSmartCache() } }
        router?.let { scope.launch { it.helper.collect { postPrivateProxy() } } }
        scope.launch { takeover.collect { postTakeover() } }
        scope.launch {
            filters.collect {
                lastFilters = it.put("type", "filters")
                postFilters()
            }
        }
        val handler = object : MessageHandler {
            override fun onPortConnected(port: Port) {
                helperPort = port
                postSaveData(port)
                postSmartCache(port)
                postPrivateProxy(port)
                postTakeover(port)
                postFilters(port)
            }

            override fun onPortDisconnected(port: Port) {
                if (helperPort == port) {
                    helperPort = null
                    router?.onHelperLost()
                }
            }

            override fun onPortMessage(message: Any, port: Port) {
                val json = message as? JSONObject ?: return
                val page = json.optString("page").ifEmpty { null }
                if (json.optString("type") == "proxy-ready") {
                    fun number(name: String) = if (json.isNull(name)) null else json.optInt(name)
                    router?.onApplied(
                        com.gtarayici.browser.tor.HelperRoute(number("port"), number("normal"), json.optBoolean("strict"), json.optString("salt")),
                    )
                    return
                }
                if (json.optString("type") == "cookie-hosts") {
                    val hosts = json.optJSONArray("hosts")
                    cookieHostsReply?.complete((0 until (hosts?.length() ?: 0)).map { hosts!!.getString(it) })
                    return
                }
                if (json.optString("type") == "cache-count") {
                    onCacheCount(json.optInt("all"), json.optInt("hit"), json.optLong("bytes"))
                    return
                }
                if (json.optString("type") == "page-gestures") {
                    val gesture = com.gtarayici.browser.engine.PageGesture(json.optBoolean("feed"), json.optBoolean("pull", true), json.optInt("bottom").coerceIn(0, 120))
                    if (com.gtarayici.browser.BuildConfig.DEBUG) android.util.Log.i("GT-yenile", "sayfa ${Integer.toHexString(page.hashCode())}: akış=${gesture.feed} çekme=${gesture.pull}")
                    if (page != null) _pageGestures.value = _pageGestures.value.with(page, gesture)
                    return
                }
                if (json.optString("type") == "video-rect" && json.optBoolean("hidden")) {
                    _videoVisibility.value = _videoVisibility.value.with(page, hidden = true)
                    if (samePage(_videoRect.value?.page, page)) _videoRect.value = null
                } else if (json.optString("type") == "video-rect") {
                    _videoVisibility.value = _videoVisibility.value.with(page, hidden = false)
                    val nw = json.optInt("nw")
                    val nh = json.optInt("nh")
                    if (nw > 0 && nh > 0) lastVideoSize = Triple(nw, nh, page)
                    _videoRect.value = VideoRect(
                        json.optDouble("x"), json.optDouble("y"), json.optDouble("w"), json.optDouble("h"),
                        json.optDouble("vw"), json.optDouble("vh"),
                        json.optInt("nw"), json.optInt("nh"),
                        page = page,
                    )
                }
            }

            // Motor yanıt olarak JSONObject kabul etmez ("Invalid event data for callback"); metin gider, eklenti çözer.
            override fun onMessage(message: Any, source: EngineSession?): Any =
                JSONObject()
                    .put("backgroundPlay", settings.backgroundPlay.value)
                    .put("sponsorBlock", settings.sponsorBlock.value)
                    .put("skipAmp", settings.skipAmp.value)
                    .put("quietCookies", settings.cookieBannerReject.value)
                    .put("quietApps", settings.hideAppBanners.value)
                    .put("quietOff", org.json.JSONArray(quietOff()))
                    .toString()
        }
        extension.registerBackgroundMessageHandler(NATIVE_APP, handler)
    }

    /** uBlock Origin ilk açılışta, internet gerektirmeden pakette gelen imzalı dosyadan kurulur. */
    private fun installBundledUBlockOnce() {
        if (prefs.getBoolean(KEY_UBLOCK_INSTALLED, false)) return
        if (!ublockInstalling.compareAndSet(false, true)) return
        scope.launch {
            val file = try {
                withContext(Dispatchers.IO) {
                    File(context.cacheDir, "ublock_origin.xpi").also { target ->
                        context.assets.open("extensions/ublock_origin.xpi").use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                    }
                }
            } catch (e: Exception) {
                ublockInstalling.set(false)
                if (e is kotlinx.coroutines.CancellationException) throw e
                logger.warn("Gömülü uBlock Origin dosyası hazırlanamadı", e)
                return@launch
            }
            autoApprove += UBLOCK_ID
            install(file.toURI().toString()) { result ->
                result.onSuccess { extension ->
                    prefs.edit { putBoolean(KEY_UBLOCK_INSTALLED, true) }
                    ublockInstalling.set(false)
                    // Reklam engelleme gizli sekmelerde de çalışsın.
                    setAllowedInPrivate(extension, true)
                    checkAdBlocker(mayEnable = true)
                }.onFailure {
                    logger.warn("Gömülü uBlock Origin kurulamadı, AMO'dan deneniyor", it)
                    autoApprove += UBLOCK_ID
                    install(UBLOCK_AMO_URL) { retry ->
                        ublockInstalling.set(false)
                        retry.onSuccess { ext ->
                            prefs.edit { putBoolean(KEY_UBLOCK_INSTALLED, true) }
                            setAllowedInPrivate(ext, true)
                        }.onFailure { autoApprove -= UBLOCK_ID }
                    }
                }
                scope.launch(Dispatchers.IO) { file.delete() }
            }
        }
    }

    /** Reklam engelleyicinin durumu (Ayarlar'da gösterilir). */
    data class AdBlockerStatus(val installed: Boolean, val enabled: Boolean, val version: String?)

    private val _adBlocker = MutableStateFlow<AdBlockerStatus?>(null)
    val adBlocker: StateFlow<AdBlockerStatus?> = _adBlocker.asStateFlow()

    /**
     * uBlock Origin'in sağlık denetimi: kaldırılmış ya da kurulumu yarım kalmışsa yeniden kurulur, kullanıcı kapatmadığı
     * hâlde kapalıysa açılır, gizli sekmelerde izni yoksa verilir. Durum tanılama kaydına yazılır.
     */
    fun ensureAdBlocker() = checkAdBlocker(mayEnable = true)

    /** Kullanıcı "tüm korumaları aç" dedi: daha önce kendisi kapatmış olsa da engelleyici açılır. */
    fun enableAdBlocker() {
        prefs.edit { putBoolean(KEY_UBLOCK_USER_DISABLED, false) }
        ensureAdBlocker()
    }

    /** Ayarlardaki anahtar: engelleyiciyi açar (kurulu değilse kurar) ya da kullanıcı kararı olarak kapatır. */
    fun setAdBlocker(on: Boolean) {
        if (on) return enableAdBlocker()
        engine.listInstalledWebExtensions(onSuccess = { list -> list.firstOrNull { it.id == UBLOCK_ID }?.let { setEnabled(it, false) } })
    }

    private fun checkAdBlocker(mayEnable: Boolean) {
        val installingBefore = ublockInstalling.get()
        val installedBefore = prefs.getBoolean(KEY_UBLOCK_INSTALLED, false)
        engine.listInstalledWebExtensions(onSuccess = { list ->
            val ublock = list.firstOrNull { it.id == UBLOCK_ID }
            when {
                // İlk açılıştaki kurulum sürerken alınan liste eskidir: yeniden kurmak yeni kurulan uBlock'u ayarlarını
                // yüklerken kapatıp baştan başlatıyordu. Kurulum bitince durum yeniden sorulur.
                ublock == null && (installingBefore || ublockInstalling.get()) -> return@listInstalledWebExtensions
                ublock == null && !installedBefore && prefs.getBoolean(KEY_UBLOCK_INSTALLED, false) -> {
                    checkAdBlocker(mayEnable)
                    return@listInstalledWebExtensions
                }
                ublock == null -> {
                    Diagnostics.log("reklam engelleyici kurulu değil; yeniden kuruluyor", "reklam")
                    prefs.edit { putBoolean(KEY_UBLOCK_INSTALLED, false) }
                    installBundledUBlockOnce()
                }
                // Motor eklentiyi kendisi kapattıysa açma isteği başarılı dönse de kapalı kalır; yalnızca bir kez denenir.
                mayEnable && !ublock.isEnabled() && !prefs.getBoolean(KEY_UBLOCK_USER_DISABLED, false) -> {
                    Diagnostics.log("reklam engelleyici kapalıydı; açılıyor", "reklam")
                    engine.enableWebExtension(ublock, onSuccess = { refresh(); checkAdBlocker(mayEnable = false) }, onError = { refresh() })
                }
                else -> {
                    if (!ublock.isAllowedInPrivateBrowsing()) setAllowedInPrivate(ublock, true)
                    val version = ublock.getMetadata()?.version
                    // Kurulu sürüm uygulamayla gelenden eskiyse (güncelleme bir şekilde yapılamadıysa) paketteki
                    // sürüme yükseltilir; ayarlar ve filtre listeleri korunur.
                    if (version != null && olderThan(version, BUNDLED_UBLOCK_VERSION)) {
                        Diagnostics.log("reklam engelleyici eski ($version); $BUNDLED_UBLOCK_VERSION sürümüne yükseltiliyor", "reklam")
                        prefs.edit { putBoolean(KEY_UBLOCK_INSTALLED, false) }
                        installBundledUBlockOnce()
                    }
                    _adBlocker.value = AdBlockerStatus(true, ublock.isEnabled(), version)
                    Diagnostics.log("reklam engelleyici: uBlock Origin ${version ?: "?"} ${if (ublock.isEnabled()) "açık" else "kapalı (kullanıcı)"}", "reklam")
                }
            }
            if (ublock == null) _adBlocker.value = AdBlockerStatus(false, false, null)
        })
    }

    /** Kurulu eklentileri en fazla 12 saatte bir günceller (reklam engelleyici dahil). */
    private fun updateIfDue() {
        val last = prefs.getLong(KEY_LAST_UPDATE, 0)
        if (System.currentTimeMillis() - last < TimeUnit.HOURS.toMillis(12)) return
        updateAll(userInitiated = false)
    }

    /** Eklentileri şimdi günceller; [onDone] güncellenen eklenti sayısını alır. */
    fun updateAll(userInitiated: Boolean, onDone: (updated: Int) -> Unit = {}) {
        prefs.edit { putLong(KEY_LAST_UPDATE, System.currentTimeMillis()) }
        engine.listInstalledWebExtensions(onSuccess = { list ->
            val targets = list.filterNot { it.isBuiltIn() }
            if (targets.isEmpty()) return@listInstalledWebExtensions onDone(0)
            var pending = targets.size
            var updated = 0
            targets.forEach { extension ->
                val before = extension.getMetadata()?.version
                engine.updateWebExtension(
                    extension,
                    onSuccess = { result ->
                        val after = result?.getMetadata()?.version
                        if (result != null && after != before) {
                            updated++
                            Diagnostics.log("eklenti güncellendi: ${extension.id.take(24)} $before → $after", "reklam")
                        }
                        if (--pending == 0) { refresh(); ensureAdBlocker(); onDone(updated) }
                    },
                    onError = { _, error ->
                        if (userInitiated) Diagnostics.log("eklenti güncellenemedi: ${error.javaClass.simpleName}", "reklam")
                        if (--pending == 0) { refresh(); onDone(updated) }
                    },
                )
            }
        })
    }

    /**
     * uBlock Origin'in filtre listeleri sayfası. Listeleri uBlock kendisi, süreleri dolunca (çoğu 1–5 günde bir)
     * günceller; bu sayfadaki "Şimdi güncelle" düğmesi hepsini hemen yeniler.
     */
    fun adBlockerFiltersUrl(onResult: (String?) -> Unit) {
        engine.listInstalledWebExtensions(onSuccess = { list ->
            val options = list.firstOrNull { it.id == UBLOCK_ID }?.getMetadata()?.optionsPageUrl?.takeIf { it.isNotBlank() }
            onResult(options?.substringBefore('#')?.let { "$it#3p-filters.html" })
        }, onError = { onResult(null) })
    }

    companion object {
        const val HELPER_ID = "helper@gtarayici.app"
        const val UBLOCK_ID = "uBlock0@raymondhill.net"
        const val DARK_READER_ID = "addon@darkreader.org"
        private const val DARK_READER_URL = "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"
        const val NATIVE_APP = "gtarayici"
        const val AMO_ANDROID_URL = "https://addons.mozilla.org/android/"
        private const val UBLOCK_AMO_URL = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
        private const val KEY_UBLOCK_INSTALLED = "ublock_installed"
        private const val KEY_UBLOCK_USER_DISABLED = "ublock_user_disabled"
        /** assets/extensions/ublock_origin.xpi içindeki sürüm. */
        const val BUNDLED_UBLOCK_VERSION = "1.78.0"

        /** "1.76.4" < "1.77.4" gibi sürüm karşılaştırması (sayısal parçalar). */
        internal fun olderThan(version: String, other: String): Boolean {
            val a = version.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val b = other.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x < y
            }
            return false
        }
        private const val KEY_LAST_UPDATE = "last_update_check"
    }
}

/** İki sayfa adresi aynı sayfa mı (# sonrası yok sayılır); adreslerden biri bilinmiyorsa eşit sayılır. */
internal fun samePage(a: String?, b: String?): Boolean {
    if (a == null || b == null) return true
    // Site adına göre: aynı sitede adres sık değişir (Shorts'ta kaydırınca, oynatma listesinde sıradaki videoda);
    // amaç yalnızca başka bir sitenin (ör. arka plandaki YouTube Müzik) bilgisinin karışmasını önlemek.
    fun host(url: String) = runCatching { java.net.URI(url).host?.removePrefix("www.")?.removePrefix("m.") }.getOrNull() ?: url
    return host(a) == host(b)
}

/**
 * Sayfaların "oynayan medyanın görüntüsü yok" bildirimleri (en yenisi sonda). Sayfa başına tutulur: tek değer
 * olsaydı arka planda (uygulama içi küçük oynatıcıda) süren bir video, öndeki sayfanın "yalnızca ses" bilgisini silerdi.
 */
data class VideoVisibility(private val pages: List<Pair<String?, Boolean>> = emptyList()) {
    fun with(page: String?, hidden: Boolean): VideoVisibility =
        VideoVisibility((pages.filter { it.first != page } + (page to hidden)).takeLast(MAX_PAGES))

    /** Önce tam adres; adres değiştiyse (sıradaki şarkı, kaydırılan Shorts) aynı sitenin son bildirimi geçerlidir. */
    fun hidden(url: String?): Boolean =
        (pages.lastOrNull { it.first == url } ?: pages.lastOrNull { samePage(it.first, url) })?.second ?: false

    private companion object {
        const val MAX_PAGES = 20
    }
}

/** Videonun görünür alan (viewport) içindeki konumu, CSS pikseli cinsinden. */
data class VideoRect(
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val viewportWidth: Double,
    val viewportHeight: Double,
    /** Videonun gerçek piksel boyutu (bilinmiyorsa 0); küçük pencerenin en-boy oranı bundan alınır. */
    val naturalWidth: Int = 0,
    val naturalHeight: Int = 0,
    /** Bilginin geldiği sayfanın adresi (bilinmiyorsa null). */
    val page: String? = null,
) {
    /** Bu dikdörtgeni, genişliği [viewWidth] piksel olan motor görünümünün piksel koordinatlarına çevirir. */
    fun toViewPixels(viewWidth: Int, viewHeight: Int): android.graphics.Rect? {
        if (viewportWidth <= 0 || viewWidth <= 0) return null
        val scale = viewWidth / viewportWidth
        val rect = android.graphics.Rect(
            (x * scale).toInt(), (y * scale).toInt(), ((x + w) * scale).toInt(), ((y + h) * scale).toInt(),
        )
        return if (rect.intersect(0, 0, viewWidth, viewHeight) && rect.width() > 16 && rect.height() > 16) rect else null
    }
}

fun WebExtension.displayName(): String = getMetadata()?.name?.takeIf { it.isNotBlank() } ?: id
