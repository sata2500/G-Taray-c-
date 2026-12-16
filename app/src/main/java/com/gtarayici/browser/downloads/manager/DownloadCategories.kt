package com.gtarayici.browser.downloads.manager

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * İndirmelerin kategorisi. Dosyalar telefonun İndirilenler klasöründe "G-Tarayıcı/<kategori>" altına kaydedilir
 * (ör. İndirilenler/G-Tarayıcı/Videolar); İndirilenler ekranındaki süzgeçler de bu kategorileri kullanır.
 */
enum class DownloadCategory(val folder: String) {
    VIDEO("Videolar"),
    MUSIC("Müzik"),
    DOCUMENT("Belgeler"),
    IMAGE("Resimler"),
    ARCHIVE("Arşivler"),
    APP("Uygulamalar"),
    OTHER("Diğer"),
}

object DownloadCategories {
    /** İndirilenler içindeki uygulama klasörü. */
    const val ROOT = "G-Tarayıcı"

    fun of(kind: MediaKind): DownloadCategory = when (kind) {
        MediaKind.VIDEO, MediaKind.STREAM -> DownloadCategory.VIDEO
        MediaKind.AUDIO -> DownloadCategory.MUSIC
        MediaKind.DOCUMENT -> DownloadCategory.DOCUMENT
        MediaKind.IMAGE -> DownloadCategory.IMAGE
        MediaKind.ARCHIVE -> DownloadCategory.ARCHIVE
        MediaKind.APP -> DownloadCategory.APP
        MediaKind.OTHER -> DownloadCategory.OTHER
    }

    /** Kaydedilmiş bir dosyanın kategorisi (ada ve içerik türüne göre). */
    fun of(fileName: String?, mime: String?): DownloadCategory = of(DownloadNames.kindOfName(fileName, mime))

    /** İndirilenler'e göre klasör: "G-Tarayıcı/Videolar". */
    fun folder(category: DownloadCategory): String = "$ROOT/${category.folder}"

    /** Klasör yolundan (ör. "/storage/emulated/0/Download/G-Tarayıcı/Müzik") kategori; G-Tarayıcı klasörü değilse null. */
    fun fromDirectory(directoryPath: String?): DownloadCategory? {
        val dir = directoryPath?.trimEnd('/') ?: return null
        val marker = "/$ROOT/"
        val index = dir.indexOf(marker)
        if (index < 0) return null
        val name = dir.substring(index + marker.length).substringBefore('/')
        return DownloadCategory.entries.firstOrNull { it.folder == name }
    }
}

/** Ekranda gösterilecek bağlantı sayısı seçenekleri. */
val CONNECTION_CHOICES = listOf(1, 4, 8, 16)

/**
 * İndirme yöneticisi ayarları. Uygulama ayarlarıyla aynı dosyada saklanır; böylece yedeğe de girer.
 */
class DownloadPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("gtarayici_settings", Context.MODE_PRIVATE)

    private val _categorize = MutableStateFlow(prefs.getBoolean(KEY_CATEGORIZE, true))
    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, false))
    private val _autoResume = MutableStateFlow(prefs.getBoolean(KEY_AUTO_RESUME, true))
    private val _connections = MutableStateFlow(prefs.getInt(KEY_CONNECTIONS, DownloadQueue.DEFAULT_CONNECTIONS).coerceIn(1, 16))

    /** Dosyalar İndirilenler/G-Tarayıcı/<kategori> altına mı kaydedilsin (kapalıysa doğrudan İndirilenler'e)? */
    val categorize: StateFlow<Boolean> = _categorize.asStateFlow()

    /** Yalnızca Wi-Fi gibi ölçümsüz bağlantıda indir; mobil veride indirmeler bekler. */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    /** Bağlantı kesilince veya uygulama kapanınca indirmeler kendiliğinden sürdürülsün mü? */
    val autoResume: StateFlow<Boolean> = _autoResume.asStateFlow()

    /** Bir indirme için aynı anda açılacak bağlantı sayısı. */
    val connections: StateFlow<Int> = _connections.asStateFlow()

    fun setCategorize(value: Boolean) {
        prefs.edit { putBoolean(KEY_CATEGORIZE, value) }
        _categorize.value = value
    }

    fun setWifiOnly(value: Boolean) {
        prefs.edit { putBoolean(KEY_WIFI_ONLY, value) }
        _wifiOnly.value = value
    }

    fun setAutoResume(value: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_RESUME, value) }
        _autoResume.value = value
    }

    fun setConnections(value: Int) {
        val clean = value.coerceIn(1, 16)
        prefs.edit { putInt(KEY_CONNECTIONS, clean) }
        _connections.value = clean
    }

    /** Yeni dosyanın İndirilenler içindeki klasörü; kategoriler kapalıysa null. */
    fun folderFor(name: String?, mime: String?, kind: MediaKind? = null): String? {
        if (!_categorize.value) return null
        val byName = DownloadCategories.of(name, mime)
        val category = if (byName == DownloadCategory.OTHER && kind != null) DownloadCategories.of(kind) else byName
        return DownloadCategories.folder(category)
    }

    private companion object {
        const val KEY_CATEGORIZE = "downloads_categorize"
        const val KEY_WIFI_ONLY = "downloads_wifi_only"
        const val KEY_AUTO_RESUME = "downloads_auto_resume"
        const val KEY_CONNECTIONS = "downloads_connections"
    }
}
