package com.gtarayici.browser.ui.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gtarayici.browser.Components
import com.gtarayici.browser.R
import com.gtarayici.browser.reflex.FilterRules
import com.gtarayici.browser.reflex.ParsedFilter
import com.gtarayici.browser.sites.SiteSettings
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.EngineSession
import org.json.JSONObject

/** Bölüm seçicinin sayfadan gelen durumu (bkz. picker.js); [selector] boşsa kullanıcı daha bir yere dokunmadı. */
data class PickerState(
    val selector: String = "",
    val count: Int = 0,
    /** Aynı türden bölüm sayısı; benzeri yoksa 0. */
    val similar: Int = 0,
    val similarOn: Boolean = false,
    val canGrow: Boolean = false,
    val canShrink: Boolean = false,
    /** Seçilen bölüm sayfanın büyük kısmı. */
    val big: Boolean = false,
    /** Site, ekranı kaplayan bu bölüm yüzünden kaydırmayı kapatmış. */
    val unlock: Boolean = false,
    val preview: Boolean = false,
) {
    val picked get() = selector.isNotEmpty()

    companion object {
        fun from(json: JSONObject) = if (json.optString("state") != "picked") PickerState() else PickerState(
            selector = json.optString("selector"),
            count = json.optInt("count"),
            similar = json.optInt("similar"),
            similarOn = json.optBoolean("similarOn"),
            canGrow = json.optBoolean("canGrow"),
            canShrink = json.optBoolean("canShrink"),
            big = json.optBoolean("big"),
            unlock = json.optBoolean("unlock"),
            preview = json.optBoolean("preview"),
        )
    }
}

/** "Bölüm gizle": seçimi sayfada başlatır, çubuktaki düğmeleri sayfaya iletir, seçileni filtre olarak kaydeder. */
class PickerController(
    private val components: Components,
    private val tab: () -> SessionState?,
    private val onStart: () -> Unit,
) {
    var state by mutableStateOf<PickerState?>(null)
        private set
    private var session: EngineSession? = null

    /** Seçim filtre olmak yerine buraya verilecek (sayfayı izle); "Bölüm gizle"de null. */
    private var onPicked: ((String) -> Unit)? = null

    /** Seçilen bölüm gizlenmeyecek, izlenecek. */
    val forWatch get() = onPicked != null

    fun start(onPicked: ((String) -> Unit)? = null) {
        onStart()
        this.onPicked = onPicked
        val engineSession = tab()?.engineState?.engineSession
        if (engineSession == null || !components.resourceScanner.send(engineSession, command("start"))) {
            components.messenger.warning(UiText.res(R.string.picker_unavailable))
            return
        }
        session = engineSession
        state = PickerState()
        components.resourceScanner.onPicker = { source, json ->
            // Sayfa kapandıysa ya da yenilendiyse (json null) seçim de biter.
            if (source == session && state != null) if (json == null) close() else state = PickerState.from(json)
        }
    }

    fun grow() = send(command("grow"))
    fun shrink() = send(command("shrink"))
    fun similar(on: Boolean) = send(command("similar").put("on", on))
    fun preview(on: Boolean) = send(command("preview").put("on", on))

    fun stop() {
        if (state == null) return
        send(command("stop"))
        close()
    }

    fun save() {
        val picked = state?.takeIf { it.picked } ?: return
        onPicked?.let { done ->
            stop()
            return done(picked.selector)
        }
        val current = tab() ?: return stop()
        val page = session
        val lines = FilterRules.linesFor(SiteSettings.key(current.content.url), picked.selector, picked.unlock)
        if (lines.any { FilterRules.parse(it) !is ParsedFilter.Valid }) {
            components.messenger.warning(UiText.res(R.string.picker_failed))
            return
        }
        val filters = components.myFilters
        if (current.content.private) {
            filters.addToSession(lines)
            components.messenger.success(
                UiText.res(R.string.picker_saved_private),
                MessageAction(UiText.res(R.string.picker_keep)) { filters.keep(lines) },
            )
        } else {
            val added = filters.add(lines).added
            components.messenger.undoable(UiText.res(R.string.picker_saved), KEY) { filters.remove(added) }
        }
        close()
        // Filtre sayfaya işlesin, sonra önizleme kaldırılsın; bölüm bir an geri görünmesin.
        components.applicationScope.launch {
            delay(400)
            if (page != null) components.resourceScanner.send(page, command("stop"))
        }
    }

    private fun close() {
        state = null
        session = null
        components.resourceScanner.onPicker = null
    }

    private fun send(message: JSONObject) {
        session?.let { components.resourceScanner.send(it, message) }
    }

    private fun command(name: String) = JSONObject().put("type", "picker").put("cmd", name)

    private companion object {
        const val KEY = "bolum-gizle"
    }
}
