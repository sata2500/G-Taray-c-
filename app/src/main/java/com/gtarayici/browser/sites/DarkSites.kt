package com.gtarayici.browser.sites

import com.gtarayici.browser.extensions.BuiltInPart
import com.gtarayici.browser.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.Engine
import org.json.JSONArray
import org.json.JSONObject

/** Karartılan sayfaların görünümü. [brightness] ve [warmth] yüzde; [black] tam siyah zemin (OLED). */
data class DarkLook(
    val brightness: Int = 100,
    val warmth: Int = 0,
    val black: Boolean = false,
    val dimImages: Boolean = false,
) {
    fun toJson(on: Boolean, off: List<String>): JSONObject = JSONObject()
        .put("on", on)
        .put("brightness", brightness.coerceIn(BRIGHTNESS.first(), BRIGHTNESS.last()))
        .put("contrast", 100)
        .put("sepia", warmth.coerceIn(0, 100))
        .put("black", black)
        .put("dimImages", dimImages)
        .put("off", JSONArray(off.sorted()))

    companion object {
        val BRIGHTNESS = listOf(60, 70, 80, 90, 100, 110)
        val WARMTH = listOf(0, 10, 20, 35, 50)
    }
}

/**
 * Karanlık teması olmayan siteleri karartır. Motor, Dark Reader'ın açık kaynak çekirdeğidir ve uygulamanın içinde gelir
 * (kaynağı ve üretimi: dark-engine/); ayar kapalıyken hiç çalışmaz.
 */
class DarkSites(
    engine: Engine,
    private val settings: AppSettings,
    private val off: Flow<List<String>>,
    private val scope: CoroutineScope,
) {
    private val part = BuiltInPart(engine, ID, "resource://android/assets/extensions/dark/", "gtkarartma")

    fun start() {
        scope.launch {
            // Hiç açılmadıysa motor kurulmaz bile.
            settings.darkSites.first { it }
            combine(settings.darkSites, settings.darkLook, off) { on, look, sites -> look.toJson(on, sites) }
                .distinctUntilChanged { a, b -> a.toString() == b.toString() }.onEach(part::configure).launchIn(scope)
            part.install(on = true)
            settings.darkSites.collectLatest { on ->
                // Kapanırken açık sayfalar önce eski renklerine döner.
                if (!on) delay(800)
                part.enable(on)
            }
        }
    }

    private companion object {
        const val ID = "dark@gtarayici.app"
    }
}
