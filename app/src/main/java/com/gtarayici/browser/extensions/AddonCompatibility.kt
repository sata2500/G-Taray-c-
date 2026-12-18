package com.gtarayici.browser.extensions

import com.gtarayici.browser.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * Masaüstü için yapılmış bir eklentinin Android'de (GeckoView) neyinin çalışmayacağını, kurmadan önce dosyasından
 * çıkarır: manifest.json'daki izinler ve anahtarlar ile betiklerde çağrılan tarayıcı arayüzleri.
 *
 * Bu arayüzler Gecko'nun içinde tanımlıdır; Android sürümünde hiç yoktur (Mozilla'nın listesi:
 * extensionworkshop.com, "Differences between desktop and Android extensions"). Uygulama bunları sonradan
 * ekleyemez; eklenti dosyası imzalı olduğu için içine yama da yapılamaz. Bu yüzden kullanıcıya dürüstçe söylenir.
 */
object AddonCompatibility {

    /** Android'de bulunmayan bir özellik. [label]: kullanıcıya gösterilen açıklama. */
    enum class Feature(val label: Int) {
        MENUS(R.string.addon_limit_menus),
        SIDEBAR(R.string.addon_limit_sidebar),
        SHORTCUTS(R.string.addon_limit_shortcuts),
        BOOKMARKS(R.string.addon_limit_bookmarks),
        HISTORY(R.string.addon_limit_history),
        SESSIONS(R.string.addon_limit_sessions),
        WINDOWS(R.string.addon_limit_windows),
        TAB_GROUPS(R.string.addon_limit_tab_groups),
        NATIVE_APP(R.string.addon_limit_native),
        DEVTOOLS(R.string.addon_limit_devtools),
        NEW_TAB(R.string.addon_limit_new_tab),
        SEARCH_SETTINGS(R.string.addon_limit_search_settings),
        OMNIBOX(R.string.addon_limit_omnibox),
        THEME(R.string.addon_limit_theme),
        CONTAINERS(R.string.addon_limit_containers),
    }

    /** [optional]: eklenti bunu yalnızca isterseniz açılan bir seçenek için kullanıyor. */
    data class Limit(val feature: Feature, val optional: Boolean)

    enum class Verdict {
        /** Geliştiricisi Android'i de destekliyor. */
        MADE_FOR_ANDROID,

        /** Masaüstü için yapılmış ama Android'de olmayan bir şey kullanmıyor; büyük ihtimalle çalışır. */
        LIKELY_WORKS,

        /** Kurulur, bazı bölümleri çalışmaz. */
        PARTIAL,

        /** Asıl ekranı (kenar çubuğu, yeni sekme sayfası, geliştirici paneli) Android'de yok. */
        MAIN_UI_MISSING,
    }

    data class Report(val verdict: Verdict, val limits: List<Limit>)

    private val PERMISSIONS = mapOf(
        "menus" to Feature.MENUS,
        "contextMenus" to Feature.MENUS,
        "menus.overrideContext" to Feature.MENUS,
        "bookmarks" to Feature.BOOKMARKS,
        "history" to Feature.HISTORY,
        "sessions" to Feature.SESSIONS,
        "tabGroups" to Feature.TAB_GROUPS,
        "nativeMessaging" to Feature.NATIVE_APP,
        "theme" to Feature.THEME,
        "contextualIdentities" to Feature.CONTAINERS,
    )

    private val KEYS = mapOf(
        "sidebar_action" to Feature.SIDEBAR,
        "commands" to Feature.SHORTCUTS,
        "devtools_page" to Feature.DEVTOOLS,
        "chrome_url_overrides" to Feature.NEW_TAB,
        "chrome_settings_overrides" to Feature.SEARCH_SETTINGS,
        "omnibox" to Feature.OMNIBOX,
    )

    private val API_NAMES = mapOf(
        "menus" to Feature.MENUS,
        "contextMenus" to Feature.MENUS,
        "sidebarAction" to Feature.SIDEBAR,
        "commands" to Feature.SHORTCUTS,
        "bookmarks" to Feature.BOOKMARKS,
        "history" to Feature.HISTORY,
        "sessions" to Feature.SESSIONS,
        "windows" to Feature.WINDOWS,
        "tabGroups" to Feature.TAB_GROUPS,
        "omnibox" to Feature.OMNIBOX,
        "devtools" to Feature.DEVTOOLS,
        "theme" to Feature.THEME,
        "contextualIdentities" to Feature.CONTAINERS,
    )

    /** `browser.bookmarks…` / `chrome.windows…` gibi çağrılar. (`window.history` ile karışmasın diye önek şart.) */
    private val API_CALL = Regex("\\b(?:browser|chrome)\\s*\\.\\s*(${API_NAMES.keys.joinToString("|")})\\b")
    private val NATIVE_CALL = Regex("\\b(?:connectNative|sendNativeMessage)\\s*\\(")

    /** Betik metninde geçen, Android'de olmayan arayüzler. */
    fun scanScript(text: CharSequence): Set<Feature> {
        val found = mutableSetOf<Feature>()
        API_CALL.findAll(text).forEach { match -> API_NAMES[match.groupValues[1]]?.let(found::add) }
        if (NATIVE_CALL.containsMatchIn(text)) found += Feature.NATIVE_APP
        return found
    }

    /**
     * [manifest]: eklentinin manifest.json'ı. [scriptFeatures]: betiklerde bulunanlar ([scanScript]).
     * [amoAndroid]: AMO "Android ile uyumlu" diyorsa true, bilinmiyorsa null.
     */
    fun analyze(manifest: JSONObject, scriptFeatures: Set<Feature> = emptySet(), amoAndroid: Boolean? = null): Report {
        val required = mutableSetOf<Feature>()
        val optional = mutableSetOf<Feature>()
        strings(manifest.optJSONArray("permissions")).forEach { PERMISSIONS[it]?.let(required::add) }
        strings(manifest.optJSONArray("optional_permissions")).forEach { PERMISSIONS[it]?.let(optional::add) }
        KEYS.forEach { (key, feature) -> if (manifest.has(key) && !isEmpty(manifest.opt(key))) required += feature }
        // `theme` anahtarı bir tema paketidir; temalar ayrıca reddedilir. Betik taraması izinle gelenleri tamamlar.
        required += scriptFeatures.filter { it !in optional || it == Feature.WINDOWS }
        optional -= required

        val limits = Feature.entries.mapNotNull { feature ->
            when (feature) {
                in required -> Limit(feature, optional = false)
                in optional -> Limit(feature, optional = true)
                else -> null
            }
        }
        val androidDeclared = manifest.optJSONObject("browser_specific_settings")?.has("gecko_android") == true
        val hasMainUi = listOf("browser_action", "action", "page_action", "options_ui", "options_page").any { manifest.has(it) }
        val verdict = when {
            !hasMainUi && required.any { it == Feature.SIDEBAR || it == Feature.NEW_TAB || it == Feature.DEVTOOLS } ->
                Verdict.MAIN_UI_MISSING
            amoAndroid == true || (amoAndroid == null && androidDeclared) ->
                if (limits.any { !it.optional }) Verdict.PARTIAL else Verdict.MADE_FOR_ANDROID
            limits.none { !it.optional } -> Verdict.LIKELY_WORKS
            else -> Verdict.PARTIAL
        }
        return Report(verdict, limits)
    }

    /** Eklenti kimliği (manifest'te yazıyorsa). */
    fun id(manifest: JSONObject): String? {
        val settings = manifest.optJSONObject("browser_specific_settings") ?: manifest.optJSONObject("applications")
        return settings?.optJSONObject("gecko")?.optString("id")?.takeIf { it.isNotBlank() }
    }

    /**
     * manifest.json'ı okur. Firefox manifest'te `//` yorumlarına izin verir; JSONObject vermez, o yüzden satır
     * yorumları (dizgilerin dışındakiler) atılır.
     */
    fun parseManifest(text: String): JSONObject = JSONObject(stripComments(text.removePrefix("\uFEFF")))

    internal fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < text.length) {
                    out.append(text[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
                out.append(c)
            } else if (c == '/' && i + 1 < text.length && text[i + 1] == '/') {
                while (i < text.length && text[i] != '\n') i++
                continue
            } else {
                out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.opt(it) as? String }

    private fun isEmpty(value: Any?): Boolean = when (value) {
        null, JSONObject.NULL -> true
        is JSONObject -> value.length() == 0
        is JSONArray -> value.length() == 0
        is String -> value.isBlank()
        else -> false
    }
}
