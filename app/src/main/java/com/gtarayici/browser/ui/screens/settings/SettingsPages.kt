package com.gtarayici.browser.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.settings.DnsProvider
import com.gtarayici.browser.ui.components.isDefaultBrowser
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader

/** Tüm sayfaların satırları; arama da aynı satırları gösterir. Reflex'in kendisi [ReflexPage] ile çizilir. */
@Composable
internal fun settingsPages(actions: SettingsActions, backup: BackupUi, sync: SyncUi): Map<SettingsPage, List<SettingSection>> = mapOf(
    SettingsPage.REFLEX to emptyList(),
    SettingsPage.TRACKERS to trackerSections(actions),
    SettingsPage.THREATS to threatSections(actions),
    SettingsPage.IDENTITY to identitySections(),
    SettingsPage.PRIVATE to privateSections(actions),
    SettingsPage.LOCKS to lockSections(actions),
    SettingsPage.CONNECTION to connectionSections(actions),
    SettingsPage.SEARCH to searchSections(actions),
    SettingsPage.APPEARANCE to appearanceSections(actions),
    SettingsPage.BROWSING to browsingSections(actions),
    SettingsPage.MEDIA to mediaSections(actions),
    SettingsPage.BACKUP to listOf(
        SettingSection(stringResource(R.string.sync_section), sync.items),
        SettingSection(stringResource(R.string.backup_section), backup.items),
    ),
    SettingsPage.STORAGE to storageSections(actions),
    SettingsPage.HELP to helpSections(actions),
    SettingsPage.BRIDGE to emptyList(),
    SettingsPage.ABOUT to aboutSections(),
)

/** Ayarların girişi: üstte Reflex'in durumu, altında konu konu sayfalar; her satır o sayfanın şu anki halini söyler. */
@Composable
internal fun SettingsHome(reflex: ReflexState, sync: SyncUi, actions: SettingsActions) {
    ReflexHero(reflex) { actions.goTo(SettingsPage.REFLEX) }
    SettingsGroup.entries.forEach { group ->
        SectionHeader(stringResource(group.title))
        val rows = SettingsPage.entries.filter { it.group == group }.map { page ->
            val row = @Composable { NavRow(stringResource(page.title), pageStatus(page, sync), page.icon, hue = Color(page.hue)) { actions.goTo(page) } }
            row
        }
        val clear = @Composable {
            NavRow(stringResource(R.string.settings_clear_data), stringResource(R.string.settings_clear_data_summary), Icons.Rounded.CleaningServices, showChevron = false, hue = Color(0xFFC9524B)) {
                actions.open(SettingsDialog.CLEAR_DATA)
            }
        }
        // En sık kullanılan gizlilik işi: sayfa açmadan, doğrudan girişten.
        SectionCard(if (group == SettingsGroup.PRIVACY) rows + clear else rows)
    }
}

/** Sayfanın şu anki halini anlatan tek satır; anlatacak bir durumu yoksa içindekiler yazar. */
@Composable
private fun pageStatus(page: SettingsPage, sync: SyncUi): String {
    val context = LocalContext.current
    val components = context.components
    val settings = components.settings
    return when (page) {
        SettingsPage.PRIVATE -> {
            val keep by settings.privateTabsKeep.collectAsState()
            val lock by settings.lockPrivateTabs.collectAsState()
            val tor by settings.torPrivate.collectAsState()
            joined(
                stringResource(R.string.status_closing, privateKeepLabel(keep).lowercase(java.util.Locale.forLanguageTag("tr"))),
                stringResource(R.string.status_locked).takeIf { lock },
                stringResource(R.string.status_tor).takeIf { tor },
            )
        }
        SettingsPage.LOCKS -> stringResource(if (components.appLock.hasPassword) R.string.status_password_on else R.string.status_password_off)
        SettingsPage.CONNECTION -> {
            val provider by settings.dnsProvider.collectAsState()
            if (provider == DnsProvider.OFF) stringResource(R.string.status_dns_off) else stringResource(R.string.status_dns, provider.title.substringBefore(" ("))
        }
        SettingsPage.SEARCH -> joined(searchEngineLabel(), stringResource(R.string.status_default_browser).takeIf { remember { isDefaultBrowser(context) } })
        SettingsPage.APPEARANCE -> {
            val theme by settings.theme.collectAsState()
            val zoom by settings.textZoom.collectAsState()
            stringResource(R.string.status_theme, themeLabel(theme), zoom)
        }
        SettingsPage.MEDIA -> {
            val player by settings.ownPlayer.collectAsState()
            val background by settings.backgroundPlay.collectAsState()
            joined(stringResource(R.string.status_player).takeIf { player }, stringResource(R.string.status_background).takeIf { background })
                .ifEmpty { stringResource(page.summary) }
        }
        SettingsPage.BACKUP -> sync.status.ifEmpty { stringResource(R.string.status_sync_off) }
        SettingsPage.STORAGE -> {
            val mode by settings.dataSaver.collectAsState()
            stringResource(R.string.status_saver, dataSaverLabel(mode).lowercase(java.util.Locale.forLanguageTag("tr")))
        }
        SettingsPage.BRIDGE -> bridgeStatusLabel()
        SettingsPage.ABOUT -> updateLabel(stringResource(R.string.status_version, components.updater.currentVersion))
        else -> stringResource(page.summary)
    }
}

private fun joined(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag("tr")) }
