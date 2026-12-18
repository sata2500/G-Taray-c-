package com.gtarayici.browser.extensions

import android.content.Context
import android.net.Uri
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.Request
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/**
 * Firefox Eklentileri sitesindeki (AMO) her eklentiyi kurar: Android için işaretlenmemiş, yalnızca masaüstü için
 * yapılmış olanlar dahil. Ayrıca başka bir sitedeki ya da telefondaki imzalı .xpi dosyasını kurar.
 *
 * Akış: eklentiyi bul → dosyasını indir → manifest'ini ve betiklerini tara ([AddonCompatibility]) → kullanıcıya neyin
 * çalışmayacağını göster → onaylarsa motora kur (motorun izin istemi her zamanki gibi ardından gelir).
 *
 * Motor (GeckoView) yalnızca Mozilla imzalı eklentileri kurar; bu değişmez ve iyi bir şeydir. AMO'daki her eklenti
 * imzalıdır.
 */
class DesktopAddonInstaller(
    private val context: Context,
    private val client: Client,
    private val extensions: ExtensionManager,
    private val store: BrowserStore,
    private val messenger: Messenger,
    private val scope: CoroutineScope,
) {
    /** Kuruluma hazır eklenti. */
    data class Prepared(
        val name: String,
        val version: String?,
        val id: String?,
        /** Dosyanın geldiği yer (ör. addons.mozilla.org ya da telefondaki dosya). */
        val source: String,
        val report: AddonCompatibility.Report,
        val file: File,
    )

    sealed interface State {
        data object Idle : State
        data class Working(val text: UiText) : State
        data class Review(val addon: Prepared) : State
        data class Failed(val text: UiText) : State
    }

    class AddonException(val text: UiText, cause: Throwable? = null) : Exception(text.toString(), cause)

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /** Bağlantı, kısa ad ya da eklenti adıyla başlatır (Eklentiler ekranı ya da AMO sayfasındaki menü kutucuğu). */
    fun start(input: String) {
        val ref = AmoLink.parse(input)
        if (ref == null) {
            _state.value = State.Failed(UiText.res(R.string.addon_error_not_addon_link))
            return
        }
        run { prepare(ref) }
    }

    /** Telefondaki bir .xpi dosyasından başlatır. */
    fun startFromFile(uri: Uri) {
        run {
            val target = newCacheFile()
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw AddonException(UiText.res(R.string.addon_error_file))
                input.use { copyLimited(it, target) }
            }
            inspect(target, context.getString(R.string.addon_source_file), amoName = null, amoVersion = null, amoAndroid = null)
        }
    }

    private fun run(block: suspend () -> Prepared) {
        job?.cancel()
        _state.value = State.Working(UiText.res(R.string.addon_working))
        job = scope.launch {
            _state.value = try {
                State.Review(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: AddonException) {
                State.Failed(e.text)
            } catch (e: Exception) {
                Diagnostics.log("eklenti hazırlanamadı: ${e.javaClass.simpleName}", "eklenti")
                State.Failed(UiText.res(R.string.addon_error_network))
            }
        }
    }

    /** Kullanıcı "Kur" dedi: dosya motora verilir. İzin istemi ardından [ExtensionPrompts] ile gösterilir. */
    fun confirm() {
        val addon = (_state.value as? State.Review)?.addon ?: return
        _state.value = State.Working(UiText.res(R.string.addon_installing))
        install(addon) { result ->
            _state.value = result.fold(
                onSuccess = { State.Idle },
                onFailure = { State.Failed(installError(it)) },
            )
        }
    }

    /** Hazırlanan dosyayı motora kurar (testler de bunu kullanır). Dosya sonunda silinir. */
    fun install(addon: Prepared, onDone: (Result<mozilla.components.concept.engine.webextension.WebExtension>) -> Unit) {
        extensions.install(addon.file.toURI().toString()) { result ->
            addon.file.delete()
            result.onFailure { Diagnostics.log("masaüstü eklentisi kurulamadı: ${it.javaClass.simpleName}", "eklenti") }
            onDone(result)
        }
    }

    fun dismiss() {
        job?.cancel()
        (_state.value as? State.Review)?.addon?.file?.delete()
        _state.value = State.Idle
    }

    /** Eklentiyi bulur, indirir ve inceler. Ağ işi kendi içinde arka planda yapılır. */
    suspend fun prepare(ref: AmoRef): Prepared = when (ref) {
        is AmoRef.File -> {
            val file = download(ref.url)
            inspect(file, hostOf(ref.url), amoName = null, amoVersion = null, amoAndroid = null)
        }
        is AmoRef.Addon -> fromAmo(lookup(ref.idOrSlug) ?: search(ref.idOrSlug))
        is AmoRef.Query -> fromAmo(search(ref.text))
    }

    private suspend fun fromAmo(addon: JSONObject): Prepared {
        val type = addon.optString("type")
        if (type.isNotEmpty() && type != "extension") throw AddonException(UiText.res(R.string.addon_error_not_extension))
        val version = addon.optJSONObject("current_version")
            ?: throw AddonException(UiText.res(R.string.addon_error_not_found))
        val fileUrl = version.optJSONObject("file")?.optString("url").orEmpty()
        if (!fileUrl.startsWith("https://")) throw AddonException(UiText.res(R.string.addon_error_not_found))
        val compatibility = version.optJSONObject("compatibility")
        val file = download(fileUrl)
        return inspect(
            file,
            AmoLink.HOST,
            amoName = translated(addon, "name"),
            amoVersion = version.optString("version").ifEmpty { null },
            amoAndroid = compatibility?.has("android"),
        )
    }

    /** AMO'da kimlik ya da kısa adla eklenti; yoksa null. */
    private suspend fun lookup(idOrSlug: String): JSONObject? {
        val (status, body) = getJson("${AmoLink.API}/addon/${Uri.encode(idOrSlug)}/?lang=tr")
        return when (status) {
            200 -> body
            404, 401, 403 -> null
            else -> throw AddonException(UiText.res(R.string.addon_error_network))
        }
    }

    /** Ada göre ilk (en uygun) eklenti. */
    private suspend fun search(text: String): JSONObject {
        val url = "${AmoLink.API}/search/?q=${Uri.encode(text)}&type=extension&app=firefox&lang=tr&page_size=1"
        val (status, body) = getJson(url)
        if (status != 200) throw AddonException(UiText.res(R.string.addon_error_network))
        return body?.optJSONArray("results")?.optJSONObject(0)
            ?: throw AddonException(UiText.res(R.string.addon_error_not_found))
    }

    private suspend fun getJson(url: String): Pair<Int, JSONObject?> = withContext(Dispatchers.IO) {
        client.fetch(
            Request(
                url = url,
                connectTimeout = 15L to TimeUnit.SECONDS,
                readTimeout = 20L to TimeUnit.SECONDS,
                cookiePolicy = Request.CookiePolicy.OMIT,
                private = true,
            ),
        ).use { response ->
            val body = if (response.status == 200) runCatching { JSONObject(response.body.string()) }.getOrNull() else null
            response.status to body
        }
    }

    private suspend fun download(url: String): File = withContext(Dispatchers.IO) {
        val target = newCacheFile()
        client.fetch(
            Request(
                url = url,
                connectTimeout = 15L to TimeUnit.SECONDS,
                readTimeout = 60L to TimeUnit.SECONDS,
                cookiePolicy = Request.CookiePolicy.OMIT,
                private = true,
            ),
        ).use { response ->
            if (response.status != 200) throw AddonException(UiText.res(R.string.addon_error_network))
            response.body.useStream { copyLimited(it, target) }
        }
        target
    }

    /** Dosyayı açıp manifest'i ve betikleri tarar. */
    private suspend fun inspect(
        file: File,
        source: String,
        amoName: String?,
        amoVersion: String?,
        amoAndroid: Boolean?,
    ): Prepared = withContext(Dispatchers.IO) {
        try {
            ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry("manifest.json")
                    ?: throw AddonException(UiText.res(R.string.addon_error_not_extension))
                val manifest = runCatching {
                    AddonCompatibility.parseManifest(zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() })
                }.getOrElse { throw AddonException(UiText.res(R.string.addon_error_file)) }
                if (manifest.has("theme") && !manifest.has("background") && !manifest.has("content_scripts")) {
                    throw AddonException(UiText.res(R.string.addon_error_not_extension))
                }
                val found = mutableSetOf<AddonCompatibility.Feature>()
                var budget = MAX_SCAN_BYTES
                for (entry in zip.entries()) {
                    if (entry.isDirectory || budget <= 0) continue
                    val name = entry.name.lowercase()
                    if (!(name.endsWith(".js") || name.endsWith(".mjs"))) continue
                    val text = zip.getInputStream(entry).use { readUpTo(it, budget) }
                    budget -= text.length
                    found += AddonCompatibility.scanScript(text)
                }
                val report = AddonCompatibility.analyze(manifest, found, amoAndroid)
                Prepared(
                    name = amoName ?: localizedName(zip, manifest) ?: file.nameWithoutExtension,
                    version = amoVersion ?: manifest.optString("version").ifEmpty { null },
                    id = AddonCompatibility.id(manifest),
                    source = source,
                    report = report,
                    file = file,
                )
            }
        } catch (e: AddonException) {
            file.delete()
            throw e
        } catch (e: IOException) {
            file.delete()
            throw AddonException(UiText.res(R.string.addon_error_file), e)
        }
    }

    /** `__MSG_extName__` biçimindeki adı eklentinin kendi dil dosyasından çözer. */
    private fun localizedName(zip: ZipFile, manifest: JSONObject): String? {
        val raw = manifest.optString("name").ifEmpty { return null }
        val key = Regex("^__MSG_(.+)__$").find(raw)?.groupValues?.get(1) ?: return raw
        val locales = listOf("tr", manifest.optString("default_locale").ifEmpty { "en" }, "en", "en_US")
        for (locale in locales) {
            val entry = zip.getEntry("_locales/$locale/messages.json") ?: continue
            val messages = runCatching { JSONObject(zip.getInputStream(entry).bufferedReader().use { it.readText() }.removePrefix("\uFEFF")) }
                .getOrNull() ?: continue
            val match = messages.keys().asSequence().firstOrNull { it.equals(key, ignoreCase = true) } ?: continue
            messages.optJSONObject(match)?.optString("message")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    /**
     * Açık sekme AMO'da Android'de kurulamayan bir eklentinin sayfasına geçince bir kez "Kur" önerir. Böylece kullanıcı
     * sitede düğme görmediğinde ne yapacağını bilir.
     */
    fun watchAmoPages() {
        val offered = mutableSetOf<String>()
        scope.launch {
            store.flow().map { runCatching { AmoLink.addonPageSlug(it.selectedTab?.content?.url) }.getOrNull() }.distinctUntilChanged().collect { slug ->
                if (slug == null || !offered.add(slug)) return@collect
                val addon = runCatching { lookup(slug) }.getOrNull() ?: return@collect
                val android = addon.optJSONObject("current_version")?.optJSONObject("compatibility")?.has("android") == true
                if (android || addon.optString("type") != "extension") return@collect
                messenger.info(
                    UiText.res(R.string.addon_offer, translated(addon, "name") ?: slug),
                    MessageAction(UiText.res(R.string.addon_offer_action)) { start(slug) },
                )
            }
        }
    }

    private fun installError(error: Throwable): UiText {
        val name = error.javaClass.simpleName + " " + error.message.orEmpty()
        return when {
            name.contains("NotSigned", true) || name.contains("signature", true) -> UiText.res(R.string.addon_error_unsigned)
            name.contains("Blocklist", true) || name.contains("Blocked", true) -> UiText.res(R.string.addon_error_blocked)
            name.contains("Incompatible", true) -> UiText.res(R.string.addon_error_incompatible)
            name.contains("Corrupt", true) -> UiText.res(R.string.addon_error_file)
            name.contains("Network", true) -> UiText.res(R.string.addon_error_network)
            else -> UiText.res(R.string.extension_install_failed)
        }
    }

    private fun newCacheFile(): File {
        val dir = File(context.cacheDir, "addons").apply { mkdirs() }
        return File.createTempFile("eklenti", ".xpi", dir)
    }

    private fun copyLimited(input: InputStream, target: File) {
        var total = 0L
        target.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_FILE_BYTES) {
                    target.delete()
                    throw AddonException(UiText.res(R.string.addon_error_too_big))
                }
                out.write(buffer, 0, read)
            }
        }
    }

    private fun readUpTo(input: InputStream, limit: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url

    companion object {
        private const val MAX_FILE_BYTES = 80L * 1024 * 1024
        private const val MAX_SCAN_BYTES = 24 * 1024 * 1024

        /** AMO'nun çevrilebilir alanları dizgi ya da {"tr": "...", "en-US": "..."} biçiminde gelir. */
        internal fun translated(obj: JSONObject, key: String): String? {
            return when (val value = obj.opt(key)) {
                is String -> value.takeIf { it.isNotBlank() && it != "null" }
                // AMO çevirisi olmayan dili null olarak verir ("_default" ise yalnızca dil kodudur).
                is JSONObject -> (listOf("tr", "en-US", "en") + value.keys().asSequence().filterNot { it.startsWith("_") })
                    .firstNotNullOfOrNull { lang -> (value.opt(lang) as? String)?.takeIf { it.isNotBlank() } }
                else -> null
            }
        }
    }
}
