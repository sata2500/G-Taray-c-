package com.gtarayici.browser.extensions

import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.support.base.log.logger.Logger
import org.json.JSONObject

/**
 * Uygulamanın içinde gelen, motorda çalışan bir parça (reklam engelleme, karartma). Kullanıcıya eklenti olarak
 * gösterilmez; ayarları uygulamadadır. Kapatılınca bütünüyle durur, bellekte yer tutmaz.
 */
class BuiltInPart(
    private val engine: Engine,
    private val id: String,
    private val url: String,
    private val nativeApp: String,
    private val onMessage: (JSONObject) -> Unit = {},
) {
    private val logger = Logger("BuiltInPart")
    private var extension: WebExtension? = null
    private var port: Port? = null
    private var last: JSONObject? = null
    private var wanted = true

    fun install(on: Boolean, onError: (Throwable) -> Unit = {}) {
        wanted = on
        engine.installBuiltInWebExtension(
            id = id,
            url = url,
            onSuccess = { installed ->
                attach(installed)
                if (!installed.isAllowedInPrivateBrowsing()) {
                    engine.setAllowedInPrivateBrowsing(installed, true, onSuccess = ::attach, onError = { logger.warn("Gizli sekme izni verilemedi: $id", it) })
                }
                enable(wanted)
            },
            onError = {
                logger.error("Yerleşik parça başlatılamadı: $id", it)
                onError(it)
            },
        )
    }

    /** Son ayarlar saklanır: parça yeniden başlarsa bağlanır bağlanmaz verilir. */
    fun configure(config: JSONObject) {
        last = config
        post(config)
    }

    fun post(message: JSONObject) {
        runCatching { port?.postMessage(message) }
    }

    fun enable(on: Boolean) {
        wanted = on
        val current = extension ?: return
        if (current.isEnabled() == on) return
        val done = { changed: WebExtension ->
            attach(changed)
            // İstek sürerken ayar yeniden değiştiyse.
            if (wanted != on) enable(wanted)
        }
        val failed = { error: Throwable -> logger.warn("$id ${if (on) "açılamadı" else "kapatılamadı"}", error) }
        if (on) engine.enableWebExtension(current, onSuccess = done, onError = failed)
        else engine.disableWebExtension(current, onSuccess = done, onError = failed)
    }

    private fun attach(installed: WebExtension) {
        extension = installed
        installed.registerBackgroundMessageHandler(nativeApp, handler)
    }

    private val handler = object : MessageHandler {
        override fun onPortConnected(port: Port) {
            this@BuiltInPart.port = port
            last?.let(::post)
        }

        override fun onPortDisconnected(port: Port) {
            if (this@BuiltInPart.port == port) this@BuiltInPart.port = null
        }

        override fun onPortMessage(message: Any, port: Port) {
            (message as? JSONObject)?.let(onMessage)
        }
    }
}
