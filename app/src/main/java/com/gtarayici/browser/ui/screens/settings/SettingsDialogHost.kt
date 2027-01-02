package com.gtarayici.browser.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.search.SearchEngine
import com.gtarayici.browser.settings.CacheSize
import com.gtarayici.browser.settings.DnsProvider
import com.gtarayici.browser.ui.designsystem.ChoiceSheet

// Ayarlar ekranında açılan pencereler (seçim, DNS, parola, önbellek…).

@Composable
internal fun SettingsDialogs(
    dialog: SettingsDialog?,
    onDismiss: () -> Unit,
    open: (SettingsDialog) -> Unit,
    onClearData: () -> Unit,
) {
    val components = LocalContext.current.components
    val settings = components.settings
    when (dialog) {
        null -> Unit
        SettingsDialog.ENGINE -> ChoiceSheet(
            title = stringResource(R.string.settings_search_engine),
            options = SearchEngine.entries.map { it to if (it == SearchEngine.CUSTOM) stringResource(R.string.search_engine_custom) else it.title },
            selected = settings.searchEngine.collectAsState().value,
            onSelect = {
                if (it == SearchEngine.CUSTOM) open(SettingsDialog.CUSTOM_ENGINE) else { settings.setSearchEngine(it); onDismiss() }
            },
            onDismiss = onDismiss,
        )
        SettingsDialog.CUSTOM_ENGINE -> CustomSearchDialog(
            initial = settings.customSearchUrl.collectAsState().value,
            onSave = {
                settings.setCustomSearchUrl(it)
                settings.setSearchEngine(SearchEngine.CUSTOM)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        SettingsDialog.TOR_PATH -> ChoiceSheet(
            title = stringResource(R.string.tor_path),
            options = com.gtarayici.browser.tor.TorPath.entries.map { it to com.gtarayici.browser.ui.components.torPathLabel(it) },
            selected = settings.torPath.collectAsState().value,
            onSelect = {
                // Kendi köprüleri, geçerli satır kaydedilince seçilmiş olur.
                if (it == com.gtarayici.browser.tor.TorPath.CUSTOM) open(SettingsDialog.TOR_BRIDGES) else { settings.setTorPath(it); onDismiss() }
            },
            onDismiss = onDismiss,
            note = stringResource(R.string.tor_path_note),
        )
        SettingsDialog.TOR_BRIDGES -> com.gtarayici.browser.ui.components.TorBridgesDialog(
            initial = settings.torBridges.collectAsState().value,
            onSave = {
                settings.setTorBridges(it)
                settings.setTorPath(com.gtarayici.browser.tor.TorPath.CUSTOM)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        SettingsDialog.DNS -> ChoiceSheet(
            title = stringResource(R.string.settings_dns),
            options = DnsProvider.entries.map { it to it.title },
            selected = settings.dnsProvider.collectAsState().value,
            onSelect = {
                settings.setDnsProvider(it)
                if (it == DnsProvider.CUSTOM) open(SettingsDialog.DNS_CUSTOM) else { components.secureDns.setUnfiltered(false); components.applyDnsSettings(); onDismiss() }
            },
            onDismiss = onDismiss,
        )
        SettingsDialog.DNS_CUSTOM -> DnsCustomDialog(
            initial = settings.dnsCustomUrl.collectAsState().value,
            onSave = {
                settings.setDnsCustomUrl(it)
                components.applyDnsSettings()
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        SettingsDialog.PASSWORD -> PasswordDialog(onDismiss)
        SettingsDialog.CLEAR_DATA -> com.gtarayici.browser.ui.components.FireSheet(null, onConfirm = { onDismiss(); onClearData() }, onDismiss = onDismiss)
        SettingsDialog.WALLPAPER -> com.gtarayici.browser.ui.components.WallpaperSheet(onDismiss)
        SettingsDialog.APP_COLOR -> com.gtarayici.browser.ui.components.AppColorSheet(onDismiss)
        SettingsDialog.APP_SCAN -> com.gtarayici.browser.ui.components.AppScanSheet(onDismiss)
        SettingsDialog.APP_ICON -> com.gtarayici.browser.ui.components.AppIconSheet(onDismiss)
        SettingsDialog.TOOLBAR_BUTTON -> com.gtarayici.browser.ui.components.ToolbarButtonSheet(settings.toolbarButton.collectAsState().value, settings::setToolbarButton, onDismiss)
        SettingsDialog.LOG -> DiagnosticsLogDialog(onDismiss)
        SettingsDialog.PRIVATE_KEEP -> PrivateKeepDialog(settings, onDismiss)
        SettingsDialog.SITES -> SitePrefsDialog(onDismiss)
        SettingsDialog.HISTORY_KEEP -> ChoiceSheet(
            title = stringResource(R.string.settings_history_keep),
            options = com.gtarayici.browser.settings.HistoryKeep.entries.map { it to historyKeepLabel(it) },
            selected = settings.historyKeep.collectAsState().value,
            onSelect = { settings.setHistoryKeep(it); onDismiss() },
            onDismiss = onDismiss,
            note = stringResource(R.string.settings_history_keep_note),
        )
        SettingsDialog.SHORT_LIMIT -> ChoiceSheet(
            title = stringResource(R.string.settings_short_limit),
            options = com.gtarayici.browser.sites.ShortVideoLimit.CHOICES.map { it to shortLimitLabel(it) },
            selected = settings.shortVideoLimit.collectAsState().value,
            onSelect = { settings.setShortVideoLimit(it); onDismiss() },
            onDismiss = onDismiss,
            note = stringResource(R.string.settings_short_limit_note),
        )
        SettingsDialog.CACHE_SIZE -> ChoiceSheet(
            title = stringResource(R.string.settings_cache_size),
            options = CacheSize.entries.map { it to cacheSizeLabel(it) },
            selected = settings.cacheSize.collectAsState().value,
            onSelect = { settings.setCacheSize(it); onDismiss() },
            onDismiss = onDismiss,
        )
    }
}
