package com.gtarayici.browser.sync

import com.gtarayici.browser.catching
import android.content.Context
import androidx.core.content.edit
import com.gtarayici.browser.BuildConfig
import com.gtarayici.browser.autofill.FormStore
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.passwords.LoginCipher
import com.gtarayici.browser.passwords.PasswordStore
import java.io.File
import java.net.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Ayarlarda gösterilen eşitleme durumu. */
sealed interface SyncStatus {
    /** Eşitleme kurulmamış. */
    data object Off : SyncStatus

    data object Running : SyncStatus

    /** [lastSync]: son başarılı eşitlemenin zamanı (hiç olmadıysa null). */
    data class Ready(val lastSync: Long?, val lastResult: SyncResult? = null) : SyncStatus

    data class Failed(val reason: SyncException.Reason, val lastSync: Long?) : SyncStatus
}

/** Hangi verilerin eşitleneceği. Profiller her zaman eşitlenir (kayıtlar profillere aittir). */
data class SyncChoices(val bookmarks: Boolean = true, val passwords: Boolean = true, val history: Boolean = false, val forms: Boolean = true)

/**
 * Cihazlar arası eşitlemeyi yönetir: kurulum (yeni eşitleme ya da mevcut olana katılma), anahtarın saklanması,
 * düzenli eşitleme ve kapatma. Anahtar bu cihazda anahtar deposuyla şifreli durur.
 *
 * Ne zaman eşitlenir: uygulama açılınca, uygulamaya her dönüşte (en fazla 2 dakikada bir), uygulama açıkken 15
 * dakikada bir ve "Şimdi eşitle" ile.
 */
class SyncManager(
    context: Context,
    private val db: AppDatabase,
    private val passwords: PasswordStore,
    private val forms: FormStore,
    private val cipher: LoginCipher,
    private val scope: CoroutineScope,
    private val proxy: () -> Proxy,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences("gtarayici_sync", Context.MODE_PRIVATE)
    private val stateFile = File(context.filesDir, "sync-state.json")
    private val mutex = Mutex()
    private var started = false

    private val _status = MutableStateFlow(initialStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _choices = MutableStateFlow(
        SyncChoices(prefs.getBoolean(KEY_BOOKMARKS, true), prefs.getBoolean(KEY_PASSWORDS, true), prefs.getBoolean(KEY_HISTORY, false), prefs.getBoolean(KEY_FORMS, true)),
    )
    val choices: StateFlow<SyncChoices> = _choices.asStateFlow()

    val isConfigured: Boolean get() = server() != null && key() != null

    /** Kurulumda önerilen sunucu adresi: daha önce kullanılan ya da sürüme yazılmış olan. */
    val suggestedServer: String
        get() = prefs.getString(KEY_SERVER, null) ?: prefs.getString(KEY_LAST_SERVER, null) ?: BuildConfig.SYNC_SERVER_URL

    fun server(): String? = prefs.getString(KEY_SERVER, null)

    private fun key(): SyncKey? = prefs.getString(KEY_KEY, null)
        ?.let { runCatching { cipher.decrypt(it) }.getOrNull() }
        ?.let(SyncKey::parse)

    /** Başka cihaza aktarmak için (QR ve elle yazılacak anahtar). */
    fun link(): SyncLink? {
        val server = server() ?: return null
        val key = key() ?: return null
        return SyncLink(server, key)
    }

    fun start() {
        if (started) return
        started = true
        scope.launch {
            delay(STARTUP_DELAY)
            while (true) {
                if (isConfigured && due(PERIOD)) syncNow()
                delay(TICK)
            }
        }
    }

    /** Uygulamaya dönünce: son eşitlemenin üzerinden biraz zaman geçtiyse eşitler. */
    fun syncSoon() {
        if (!isConfigured || !due(RESUME_GAP)) return
        scope.launch { syncNow() }
    }

    /** Yeni eşitleme başlatır: anahtar üretir, sunucuda hesabı açar ve ilk eşitlemeyi yapar. */
    suspend fun create(serverInput: String): Result<SyncKey> = catching {
        val server = SyncLink.normalizeServer(serverInput) ?: throw IllegalArgumentException("adres")
        val key = SyncKey.generate()
        HttpSyncTransport(server, key.derive(), proxy).account(create = true)
        save(server, key)
        key
    }.onSuccess { scope.launch { syncNow() } }

    /** Bu cihazı mevcut bir eşitlemeye bağlar. Hesap yoksa (anahtar ya da adres yanlış) hata döner. */
    suspend fun join(serverInput: String, key: SyncKey): Result<Unit> = catching {
        val server = SyncLink.normalizeServer(serverInput) ?: throw IllegalArgumentException("adres")
        HttpSyncTransport(server, key.derive(), proxy).account(create = false)
        save(server, key)
    }.onSuccess { scope.launch { syncNow() } }

    /** Bu cihazda eşitlemeyi kapatır; [deleteRemote] ise sunucudaki bütün eşitleme verisi de silinir. */
    suspend fun disconnect(deleteRemote: Boolean): Result<Unit> = catching {
        mutex.withLock {
            val server = server()
            val key = key()
            if (deleteRemote && server != null && key != null) HttpSyncTransport(server, key.derive(), proxy).deleteAccount()
            prefs.edit {
                remove(KEY_SERVER)
                remove(KEY_KEY)
                remove(KEY_LAST_SYNC)
                server?.let { putString(KEY_LAST_SERVER, it) }
            }
            withContext(Dispatchers.IO) { stateFile.delete() }
            _status.value = SyncStatus.Off
        }
    }

    fun setChoices(choices: SyncChoices) {
        val old = _choices.value
        prefs.edit {
            putBoolean(KEY_BOOKMARKS, choices.bookmarks)
            putBoolean(KEY_PASSWORDS, choices.passwords)
            putBoolean(KEY_HISTORY, choices.history)
            putBoolean(KEY_FORMS, choices.forms)
        }
        _choices.value = choices
        // Yeniden açılan veri türü için ayna unutulur ve sunucudakiler baştan çekilir (kapalıyken gelenler kaçmasın).
        scope.launch {
            mutex.withLock {
                val state = loadState() ?: return@withLock
                if (choices.bookmarks && !old.bookmarks) state.forget(SyncEngine.BOOKMARKS)
                if (choices.passwords && !old.passwords) state.forget(SyncEngine.LOGINS)
                if (choices.history && !old.history) state.forget(SyncEngine.HISTORY)
                if (choices.forms && !old.forms) state.forget(SyncEngine.FORMS)
                saveState(state)
            }
            syncNow()
        }
    }

    suspend fun syncNow(): Result<SyncResult> = mutex.withLock {
        val server = server()
        val key = key()
        if (server == null || key == null) {
            _status.value = SyncStatus.Off
            return@withLock Result.failure(IllegalStateException("kurulmamış"))
        }
        _status.value = SyncStatus.Running
        val keys = key.derive()
        catching {
            withContext(Dispatchers.IO) {
                val state = loadState()?.takeIf { it.account == keys.account } ?: SyncState(account = keys.account)
                // 0.69 öncesinde adres ve kartlar eşitlenmiyordu: o sırada gelmiş olanlar bir kez baştan çekilir.
                if (!prefs.getBoolean(KEY_FORMS_SEEN, false)) state.forget(SyncEngine.FORMS)
                val engine = SyncEngine(SyncCrypto(keys), HttpSyncTransport(server, keys, proxy))
                val result = engine.sync(collections(), state)
                saveState(state)
                prefs.edit { putBoolean(KEY_FORMS_SEEN, true) }
                result
            }
        }.onSuccess { result ->
            val now = clock()
            prefs.edit { putLong(KEY_LAST_SYNC, now) }
            _status.value = SyncStatus.Ready(now, result)
        }.onFailure { error ->
            val reason = (error as? SyncException)?.reason ?: SyncException.Reason.SERVER
            _status.value = SyncStatus.Failed(reason, lastSync())
        }
    }

    private fun collections(): List<SyncCollection> {
        val c = _choices.value
        return buildList {
            add(ProfileSyncCollection(db))
            if (c.bookmarks) add(BookmarkSyncCollection(db))
            if (c.passwords) add(LoginSyncCollection(db, passwords))
            if (c.forms) add(FormSyncCollection(db, forms))
            if (c.history) add(HistorySyncCollection(db))
        }
    }

    private fun save(server: String, key: SyncKey) {
        prefs.edit {
            putString(KEY_SERVER, server)
            putString(KEY_KEY, cipher.encrypt(key.text))
            remove(KEY_LAST_SYNC)
        }
        stateFile.delete()
        _status.value = SyncStatus.Ready(null)
    }

    private fun lastSync(): Long? = prefs.getLong(KEY_LAST_SYNC, 0).takeIf { it > 0 }

    private fun due(gap: Long): Boolean {
        if (_status.value == SyncStatus.Running) return false
        val last = lastSync() ?: return true
        return clock() - last >= gap
    }

    private fun initialStatus(): SyncStatus =
        if (prefs.getString(KEY_SERVER, null) != null && prefs.getString(KEY_KEY, null) != null) SyncStatus.Ready(lastSync()) else SyncStatus.Off

    private fun loadState(): SyncState? =
        runCatching { SyncState.fromJson(JSONObject(stateFile.readText())) }.getOrNull()

    private fun saveState(state: SyncState) {
        val tmp = File(stateFile.parentFile, stateFile.name + ".tmp")
        tmp.writeText(state.toJson().toString())
        if (!tmp.renameTo(stateFile)) {
            stateFile.delete()
            tmp.renameTo(stateFile)
        }
    }

    private companion object {
        const val KEY_SERVER = "server"
        const val KEY_LAST_SERVER = "last_server"
        const val KEY_KEY = "key"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_BOOKMARKS = "sync_bookmarks"
        const val KEY_PASSWORDS = "sync_passwords"
        const val KEY_HISTORY = "sync_history"
        const val KEY_FORMS = "sync_forms"
        const val KEY_FORMS_SEEN = "forms_seen"
        const val STARTUP_DELAY = 8_000L
        const val TICK = 60_000L
        const val PERIOD = 15 * 60_000L
        const val RESUME_GAP = 2 * 60_000L
    }
}
