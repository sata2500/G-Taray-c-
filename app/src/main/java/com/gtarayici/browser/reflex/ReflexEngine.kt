package com.gtarayici.browser.reflex

import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.extensions.BuiltInPart
import com.gtarayici.browser.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.Engine
import org.json.JSONArray
import org.json.JSONObject

/** İsteğe bağlı liste kümeleri; motordaki karşılıkları reflex-engine/src/kopru.js içindedir. */
data class ReflexLists(
    val annoyances: Boolean = false,
    val social: Boolean = false,
    val cookies: Boolean = false,
    val links: Boolean = true,
) {
    /** Açık kümelerin adları; hem saklanan hem motora giden biçim bunlardan kurulur. */
    fun names(): Set<String> = buildSet {
        if (annoyances) add("annoyances")
        if (social) add("social")
        if (cookies) add("cookies")
        if (links) add("links")
    }

    fun toJson(): JSONObject = JSONObject().also { json -> names().forEach { json.put(it, true) } }

    companion object {
        fun of(names: Set<String>) = ReflexLists("annoyances" in names, "social" in names, "cookies" in names, "links" in names)
    }
}

/** Motorun durumu. [updatedAt]: listelerin en son yenilendiği an (hiç yenilenmediyse 0). */
data class ReflexEngineState(
    val on: Boolean,
    val ready: Boolean = false,
    val rules: Int = 0,
    val lists: Int = 0,
    val updatedAt: Long = 0,
    val updating: Boolean = false,
) {
    /** Motordan gelen "state" iletisi. */
    fun with(json: JSONObject): ReflexEngineState {
        val lists = json.optJSONArray("lists") ?: JSONArray()
        return copy(
            ready = true,
            rules = (0 until lists.length()).sumOf { lists.optJSONObject(it)?.optInt("rules") ?: 0 },
            lists = lists.length(),
            updatedAt = json.optLong("updated"),
            updating = json.optBoolean("updating"),
        )
    }
}

/**
 * Reflex'in reklam ve izleyici engelleme motoru: uBlock Origin'in açık kaynak çekirdeği, uygulamanın içinde gelen
 * yerleşik bir parça olarak çalışır (kaynağı ve üretimi: reflex-engine/). Bütün ayarları uygulamanın Reflex
 * ekranındadır. Kapatılınca motor bütünüyle durur, bellekte yer tutmaz.
 */
class ReflexEngine(
    engine: Engine,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    /** Kullanıcının reklam engellemeyi kapattığı siteler. */
    private val trusted: Flow<List<String>>,
    private val onBlocked: (Int) -> Unit,
    /** Motor ilk kez hazır oldu: eskiden kurulan ayrı reklam engelleyiciye gerek kalmadı. */
    private val onReady: () -> Unit,
) {
    private val _state = MutableStateFlow(ReflexEngineState(on = settings.adBlocking.value))
    val state: StateFlow<ReflexEngineState> = _state.asStateFlow()

    private val _updated = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** Elle istenen güncelleme bitti: yenilenen liste sayısı. */
    val updated: SharedFlow<Int> = _updated.asSharedFlow()

    private val part = BuiltInPart(engine, ID, "resource://android/assets/extensions/reflex/", "gtreflex", ::received)

    private var asked = false

    fun start() {
        scope.launch {
            combine(trusted, settings.reflexLists) { sites, lists ->
                JSONObject().put("type", "config").put("trusted", JSONArray(sites.sorted())).put("groups", lists.toJson())
            }.distinctUntilChanged { a, b -> a.toString() == b.toString() }.collect(part::configure)
        }
        part.install(settings.adBlocking.value) { Diagnostics.log("Reflex motoru başlatılamadı: ${it.javaClass.simpleName}", "reklam") }
        scope.launch {
            settings.adBlocking.collect { on ->
                _state.value = if (on) _state.value.copy(on = true) else ReflexEngineState(on = false)
                part.enable(on)
            }
        }
    }

    /** Listeleri şimdi yeniler; sonuç [updated] ile bildirilir. */
    fun update() {
        asked = true
        _state.value = _state.value.copy(updating = true)
        part.post(JSONObject().put("type", "update"))
    }

    private fun received(json: JSONObject) {
        when (json.optString("type")) {
            "blocked" -> onBlocked(json.optInt("count").coerceAtLeast(0))
            "state" -> {
                val first = !_state.value.ready
                _state.value = _state.value.with(json)
                if (first) {
                    Diagnostics.log("Reflex motoru hazır: ${json.optString("ready")}, ${_state.value.lists} liste, ${_state.value.rules} kural", "reklam")
                    onReady()
                }
            }
            // Kendiliğinden yapılan yenileme bildirilmez.
            "updated" -> if (asked) {
                asked = false
                _updated.tryEmit(json.optInt("count"))
            }
        }
    }

    companion object {
        const val ID = "reflex@gtarayici.app"

        /** Eski sürümlerde ayrı eklenti kapatılmışsa reklam engelleme kapalı başlar. */
        fun migrateChoice(context: Context, settings: AppSettings) {
            val old = context.getSharedPreferences("gtarayici_extensions", Context.MODE_PRIVATE)
            if (!old.contains(KEY_OLD_DISABLED)) return
            if (old.getBoolean(KEY_OLD_DISABLED, false)) settings.setAdBlocking(false)
            old.edit { remove(KEY_OLD_DISABLED) }
        }

        private const val KEY_OLD_DISABLED = "ublock_user_disabled"
    }
}
