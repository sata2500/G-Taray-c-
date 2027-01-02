package com.gtarayici.browser.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.ui.graphics.vector.ImageVector
import com.gtarayici.browser.R

/**
 * Ayar sayfaları. Her sayfa tek bir konudur ve bir iki ekrana sığar; [parent] verilen sayfalar o sayfanın içinden açılır,
 * diğerleri ayarların girişinde [group] başlığının altında durur.
 */
enum class SettingsPage(
    val icon: ImageVector,
    val title: Int,
    val summary: Int,
    val hue: Long,
    val group: SettingsGroup? = null,
    private val parentName: String? = null,
) {
    /** Girişin en üstünde durum kartıyla gösterilir. */
    REFLEX(Icons.Rounded.Shield, R.string.reflex_title, R.string.settings_page_privacy_summary, 0xFF2F8A52),
    TRACKERS(Icons.Rounded.Block, R.string.page_trackers, R.string.page_trackers_summary, 0xFF2F8A52, parentName = "REFLEX"),
    THREATS(Icons.Rounded.GppMaybe, R.string.page_threats, R.string.page_threats_summary, 0xFFC9524B, parentName = "REFLEX"),
    IDENTITY(Icons.Rounded.Fingerprint, R.string.page_identity, R.string.page_identity_summary, 0xFF3F72C9, parentName = "REFLEX"),

    PRIVATE(Icons.Rounded.VisibilityOff, R.string.page_private, R.string.page_private_summary, 0xFF8E52BE, SettingsGroup.PRIVACY),
    LOCKS(Icons.Rounded.Key, R.string.page_locks, R.string.page_locks_summary, 0xFFD8901C, SettingsGroup.PRIVACY),
    CONNECTION(Icons.Rounded.VpnLock, R.string.page_connection, R.string.page_connection_summary, 0xFF2A8C9A, SettingsGroup.PRIVACY),

    SEARCH(Icons.Rounded.Search, R.string.page_search, R.string.page_search_summary, 0xFF3F72C9, SettingsGroup.BROWSER),
    APPEARANCE(Icons.Rounded.Palette, R.string.page_appearance, R.string.page_appearance_summary, 0xFF8E52BE, SettingsGroup.BROWSER),
    BROWSING(Icons.Rounded.Swipe, R.string.page_browsing, R.string.page_browsing_summary, 0xFF2A8C9A, SettingsGroup.BROWSER),
    MEDIA(Icons.Rounded.PlayCircle, R.string.page_media, R.string.page_media_summary, 0xFFC9524B, SettingsGroup.BROWSER),

    BACKUP(Icons.Rounded.Backup, R.string.page_backup, R.string.page_backup_summary, 0xFF3F72C9, SettingsGroup.APP),
    STORAGE(Icons.Rounded.Storage, R.string.page_storage, R.string.page_storage_summary, 0xFF2F8A52, SettingsGroup.APP),
    HELP(Icons.AutoMirrored.Rounded.Help, R.string.page_help, R.string.page_help_summary, 0xFFD8901C, SettingsGroup.APP),
    BRIDGE(Icons.Rounded.PhonelinkSetup, R.string.bridge_title, R.string.bridge_summary, 0xFF2A8C9A, SettingsGroup.APP),
    ABOUT(Icons.Rounded.Info, R.string.page_about, R.string.page_about_summary, 0xFF67707C, SettingsGroup.APP),
    ;

    /** Geri dönülünce açılacak sayfa; null ise ayarların girişi. */
    val parent: SettingsPage? get() = parentName?.let(::valueOf)
}

/** Girişteki başlıklar. */
enum class SettingsGroup(val title: Int) {
    PRIVACY(R.string.page_group_privacy),
    BROWSER(R.string.page_group_browser),
    APP(R.string.page_group_app),
}

/** Açık pencere: her seferinde en fazla biri. */
internal enum class SettingsDialog { ENGINE, CUSTOM_ENGINE, DNS, DNS_CUSTOM, PASSWORD, CLEAR_DATA, TOOLBAR_BUTTON, WALLPAPER, APP_COLOR, APP_SCAN, APP_ICON, LOG, CACHE_SIZE, SITES, PRIVATE_KEEP, HISTORY_KEEP, SHORT_LIMIT, TOR_PATH, TOR_BRIDGES }

/** Satırların ekran dışına çıkan eylemleri. */
internal class SettingsActions(
    val open: (SettingsDialog) -> Unit,
    val goTo: (SettingsPage) -> Unit,
    val onReport: () -> Unit,
    val onPasswords: () -> Unit,
    val onForms: () -> Unit,
    val onFilters: () -> Unit,
    val onGuide: () -> Unit,
    val onVpn: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)
