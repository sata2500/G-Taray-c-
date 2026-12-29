package com.gtarayici.browser.tabs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.JsonWriter
import com.gtarayici.browser.R
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.settings.AppSettings
import com.gtarayici.browser.settings.PrivateTabsKeep
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText
import java.io.File
import java.io.StringWriter
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.privateTabs
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.recover.RecoverableTab
import mozilla.components.browser.state.state.recover.TabState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.mediasession.MediaSession
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

/**
 * Gizli sekmelerin ömrü ([PrivateTabsKeep]).
 *
 * Gizli sekmeler yalnızca bellekte durur; Android uygulamayı arka planda kapatınca kaybolurlar. Kullanıcı bir süre (ya da
 * "ben kapatana kadar") seçtiyse açık sekmeler cihazdan çıkmayan bir anahtarla (Android Keystore) şifrelenip yedeğe
 * girmeyen klasöre yazılır, uygulama açılınca geri yüklenir. Süre, gizli sekmeler son kullanıldığından beri sayılır;
 * dolunca sekmeler ve kayıt silinir. Son gizli sekme kapanınca kayıt da hemen silinir.
 */
class PrivateTabs(
    context: Context,
    private val store: BrowserStore,
    private val engine: Engine,
    private val tabs: TabsUseCases,
    private val settings: AppSettings,
    private val messenger: Messenger,
    private val scope: CoroutineScope,
    /** Kendi oynatıcımızda gizli sekmeden bir video açık mı. */
    private val playingPrivate: () -> Boolean,
) {
    private val file = File(context.noBackupFilesDir, "private-tabs")
    private val writing = Mutex()

    /** Tarayıcı ekranı görünüyor mu. */
    var visible = false
        set(value) {
            if (field && !value) touch()
            field = value
            if (started) scope.launch { if (value) closeIfExpired() else save() }
        }

    private var lastUsed = System.currentTimeMillis()
    private var started = false

    private fun inUse(state: BrowserState) =
        visible && state.selectedTab?.content?.private == true ||
            state.privateTabs.any { it.mediaSessionState?.playbackState == MediaSession.PlaybackState.PLAYING } ||
            playingPrivate()

    /** Kullanım anını ilerletir; uzun aradan sonra dönülürken süre dolmuşsa ilerletmez, sekmeler önce kapanır. */
    private fun touch() {
        val now = System.currentTimeMillis()
        if (inUse(store.state) && !settings.privateTabsKeep.value.expired(lastUsed, now)) lastUsed = now
    }

    /** Kayıtlı sekmeleri geri yükler; olağan sekmelerden önce çağrılır ki açık bırakılan gizli sekme seçili kalsın. */
    suspend fun restore() {
        val keep = settings.privateTabsKeep.value
        val saved = if (keep.stored) withContext(Dispatchers.IO) { runCatching { read() }.onFailure { file.delete() }.getOrNull() } else null
        if (!keep.stored) withContext(Dispatchers.IO) { file.delete() }
        if (saved != null) {
            lastUsed = saved.lastUsed
            if (keep.expired(saved.lastUsed, System.currentTimeMillis())) {
                withContext(Dispatchers.IO) { file.delete() }
                messenger.info(UiText.res(R.string.private_tabs_expired))
            } else {
                tabs.restore(saved.tabs, saved.selected)
                Diagnostics.log("${saved.tabs.size} gizli sekme geri yüklendi", "sekmeler")
            }
        }
        start()
    }

    @OptIn(FlowPreview::class)
    private fun start() {
        started = true
        scope.launch {
            // Sekmenin adresi, başlığı ya da konumu değişince (kısa bir beklemeyle) yazılır.
            store.flow()
                .map { state -> state.privateTabs.map { Triple(it.id, it.content.url, it.engineState.engineSessionState) } to state.selectedTabId }
                .distinctUntilChanged()
                .combine(settings.privateTabsKeep) { state, keep -> state to keep }
                .debounce { (state, _) -> if (state.first.isEmpty()) 0 else SAVE_DELAY_MS }
                .collect { save() }
        }
        scope.launch {
            while (true) {
                delay(CHECK_MS)
                closeIfExpired()
            }
        }
    }

    private suspend fun closeIfExpired() {
        // Gizli sekme yokken süre işlemez.
        if (store.state.privateTabs.isEmpty()) {
            lastUsed = System.currentTimeMillis()
            return
        }
        if (!settings.privateTabsKeep.value.expired(lastUsed, System.currentTimeMillis())) return touch()
        tabs.removePrivateTabs()
        messenger.info(UiText.res(R.string.private_tabs_expired))
        save()
    }

    private suspend fun save() {
        touch()
        val state = store.state
        val open = state.privateTabs.filter { it.content.url != "about:blank" }
        val used = lastUsed
        val keep = settings.privateTabsKeep.value.stored
        withContext(Dispatchers.IO) {
            writing.withLock {
                if (!keep || open.isEmpty()) {
                    file.delete()
                    return@withLock
                }
                runCatching {
                    val text = StringWriter()
                    JsonWriter(text).use { json ->
                        json.beginObject()
                        json.name("lastUsed").value(used)
                        state.selectedTabId?.takeIf { id -> open.any { it.id == id } }?.let { json.name("selected").value(it) }
                        json.name("tabs").beginArray()
                        open.forEach { tab ->
                            json.beginObject()
                            json.name("id").value(tab.id)
                            json.name("url").value(tab.content.url)
                            json.name("title").value(tab.content.title)
                            json.name("context").value(tab.contextId)
                            json.name("parent").value(tab.parentId)
                            json.name("access").value(tab.lastAccess)
                            json.name("created").value(tab.createdAt)
                            json.name("desktop").value(tab.content.desktopMode)
                            tab.engineState.engineSessionState?.let {
                                json.name("state")
                                it.writeTo(json)
                            }
                            json.endObject()
                        }
                        json.endArray().endObject()
                    }
                    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
                    val sealed = cipher.iv + cipher.doFinal(text.toString().toByteArray())
                    val fresh = File(file.path + ".yeni")
                    fresh.writeBytes(sealed)
                    fresh.renameTo(file)
                }.onFailure { Diagnostics.log("gizli sekmeler kaydedilemedi: ${it.javaClass.simpleName}", "sekmeler") }
            }
        }
    }

    private class Saved(val tabs: List<RecoverableTab>, val selected: String?, val lastUsed: Long)

    private fun read(): Saved? {
        if (!file.exists()) return null
        val sealed = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.copyOf(IV_BYTES))) }
        val json = JSONObject(String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)))
        val array = json.getJSONArray("tabs")
        val tabs = (0 until array.length()).map { array.getJSONObject(it) }.mapIndexed { index, tab ->
            RecoverableTab(
                // Tor açıkken oturum geri yüklenmez, adres yeniden açılır: bağlantı hazır olana kadar bekletilebilsin.
                engineSessionState = tab.optJSONObject("state")?.takeUnless { settings.torPrivate.value }?.let { runCatching { engine.createSessionState(it) }.getOrNull() },
                state = TabState(
                    id = tab.getString("id"),
                    url = tab.getString("url"),
                    title = tab.optString("title"),
                    contextId = tab.text("context"),
                    parentId = tab.text("parent"),
                    lastAccess = tab.optLong("access"),
                    createdAt = tab.optLong("created"),
                    private = true,
                    index = index,
                    desktopMode = tab.optBoolean("desktop"),
                ),
            )
        }
        return if (tabs.isEmpty()) null else Saved(tabs, json.text("selected"), json.getLong("lastUsed"))
    }

    private fun JSONObject.text(name: String) = if (isNull(name)) null else getString(name)

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keystore.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "gtarayici_private_tabs"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val SAVE_DELAY_MS = 2_000L
        const val CHECK_MS = 30_000L
    }
}
