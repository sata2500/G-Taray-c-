package com.gtarayici.browser.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FrontHand
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockPerson
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.FingerprintGuard
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.settings.DnsProvider
import com.gtarayici.browser.ui.components.torPathLabel
import com.gtarayici.browser.ui.feedback.UiText

// Reflex'in alt sayfaları, gizli sekmeler, kilitler ve bağlantı.

/** Reflex → Reklam ve izleyiciler. */
@Composable
internal fun trackerSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val adBlocker by components.extensions.adBlocker.collectAsState()
    val strict by settings.strictTracking.collectAsState()
    val cookies by settings.cookieBannerReject.collectAsState()
    val banners by settings.hideAppBanners.collectAsState()
    LaunchedEffect(Unit) { components.extensions.ensureAdBlocker() }
    val status = adBlocker
    return listOf(
        SettingSection(
            null,
            listOf(
                SettingItem.Toggle(
                    stringResource(R.string.adblock_title),
                    when {
                        status == null -> stringResource(R.string.adblock_checking)
                        !status.installed -> stringResource(R.string.adblock_missing)
                        !status.enabled -> stringResource(R.string.adblock_row_off)
                        else -> stringResource(R.string.adblock_row_on, status.version.orEmpty())
                    },
                    Icons.Rounded.Block,
                    status?.enabled ?: true,
                ) { components.extensions.setAdBlocker(it) },
                SettingItem.Toggle(stringResource(R.string.settings_strict_tracking), stringResource(R.string.settings_strict_tracking_summary), Icons.Rounded.Shield, strict) {
                    settings.setStrictTracking(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_cookie_banner), stringResource(R.string.settings_cookie_banner_summary), Icons.Rounded.Cookie, cookies) {
                    settings.setCookieBannerReject(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_app_banners), stringResource(R.string.settings_app_banners_summary), Icons.Rounded.CleaningServices, banners) {
                    settings.setHideAppBanners(it)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_lists),
            listOf(
                SettingItem.Action(stringResource(R.string.adblock_lists), stringResource(R.string.adblock_lists_summary), Icons.AutoMirrored.Rounded.PlaylistAddCheck, opensPage = true) {
                    components.extensions.adBlockerFiltersUrl { url ->
                        if (url != null) actions.onOpenUrl(url) else components.extensions.ensureAdBlocker()
                    }
                },
                SettingItem.Action(stringResource(R.string.adblock_update), stringResource(R.string.adblock_update_summary), Icons.Rounded.Update) {
                    components.messenger.info(UiText.res(R.string.adblock_updating))
                    components.extensions.updateAll(userInitiated = true) { updated ->
                        components.messenger.success(if (updated > 0) UiText.res(R.string.adblock_updated, updated) else UiText.res(R.string.adblock_up_to_date))
                    }
                },
            ),
        ),
    )
}

/** Reflex → Zararlı ve güvensiz siteler. */
@Composable
internal fun threatSections(): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val guard by settings.linkGuard.collectAsState()
    val https by settings.httpsOnly.collectAsState()
    val localNetwork by settings.localNetworkGuard.collectAsState()
    return listOf(
        SettingSection(
            null,
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_link_guard), stringResource(R.string.settings_link_guard_summary), Icons.Rounded.GppMaybe, guard) {
                    settings.setLinkGuard(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_https_only), stringResource(R.string.settings_https_only_summary), Icons.Rounded.Lock, https) {
                    settings.setHttpsOnly(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_local_network), stringResource(R.string.settings_local_network_summary), Icons.Rounded.Router, localNetwork) {
                    settings.setLocalNetworkGuard(it)
                    components.applyPrivacySettings()
                },
            ),
        ),
    )
}

/** Reflex → Kimliğim ve izlerim. */
@Composable
internal fun identitySections(): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val fingerprint by settings.fingerprintGuard.collectAsState()
    val gpc by settings.globalPrivacyControl.collectAsState()
    val referrer by settings.shortReferrer.collectAsState()
    val cleanLinks by settings.cleanLinks.collectAsState()
    val skipAmp by settings.skipAmp.collectAsState()
    return listOf(
        SettingSection(
            null,
            listOf(
                SettingItem.Segments(
                    stringResource(R.string.settings_fingerprint),
                    stringResource(R.string.fingerprint_short),
                    Icons.Rounded.Fingerprint,
                    listOf(
                        FingerprintGuard.OFF to stringResource(R.string.fingerprint_off),
                        FingerprintGuard.PRIVATE to stringResource(R.string.fingerprint_private),
                        FingerprintGuard.ALWAYS to stringResource(R.string.fingerprint_always),
                    ),
                    fingerprint,
                ) {
                    settings.setFingerprintGuard(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_short_referrer), stringResource(R.string.settings_short_referrer_summary), Icons.AutoMirrored.Rounded.CallSplit, referrer) {
                    settings.setShortReferrer(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_gpc), stringResource(R.string.settings_gpc_summary), Icons.Rounded.FrontHand, gpc) {
                    settings.setGlobalPrivacyControl(it)
                    components.applyPrivacySettings()
                },
                SettingItem.Toggle(stringResource(R.string.settings_clean_links), stringResource(R.string.settings_clean_links_summary), Icons.Rounded.Link, cleanLinks) {
                    settings.setCleanLinks(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_skip_amp), stringResource(R.string.settings_skip_amp_summary), Icons.Rounded.Bolt, skipAmp) { settings.setSkipAmp(it) },
            ),
        ),
    )
}

@Composable
internal fun privateSections(actions: SettingsActions): List<SettingSection> {
    val context = LocalContext.current
    val components = context.components
    val settings = components.settings
    val keep by settings.privateTabsKeep.collectAsState()
    val lock by settings.lockPrivateTabs.collectAsState()
    val secure by settings.securePrivateTabs.collectAsState()
    val tor by settings.torPrivate.collectAsState()
    val torPath by settings.torPath.collectAsState()
    val encrypt by settings.encryptPrivateDownloads.collectAsState()
    val guarded = rememberGuard()
    val lockTitle = stringResource(R.string.lock_title_private)
    return listOf(
        SettingSection(
            stringResource(R.string.section_when_leaving),
            listOf(
                SettingItem.Choice(stringResource(R.string.settings_private_keep), privateKeepLabel(keep), Icons.Rounded.Timer) { actions.open(SettingsDialog.PRIVATE_KEEP) },
                SettingItem.Toggle(stringResource(R.string.settings_lock_private), stringResource(R.string.settings_lock_private_summary), Icons.Rounded.LockPerson, lock) {
                    // Kilidi kapatmak, kilidi açabilmeyi gerektirir.
                    if (it) settings.setLockPrivateTabs(true) else guarded(AppLock.PRIVATE, lockTitle) { settings.setLockPrivateTabs(false) }
                },
                SettingItem.Toggle(stringResource(R.string.settings_secure_private), stringResource(R.string.settings_secure_private_summary), Icons.Rounded.ScreenLockPortrait, secure) {
                    settings.setSecurePrivateTabs(it)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_hide_network),
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.tor_title), stringResource(R.string.tor_summary), Icons.Rounded.TravelExplore, tor) { components.tor.request(it) },
                if (tor) SettingItem.Choice(stringResource(R.string.tor_path), torPathLabel(torPath), Icons.Rounded.Route) { actions.open(SettingsDialog.TOR_PATH) } else null,
                SettingItem.Toggle(
                    stringResource(R.string.settings_encrypt_private_downloads),
                    stringResource(R.string.settings_encrypt_private_downloads_summary),
                    Icons.Rounded.EnhancedEncryption,
                    encrypt,
                ) { settings.setEncryptPrivateDownloads(it) },
            ),
        ),
    )
}

@Composable
internal fun lockSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val hasPassword = components.appLock.hasPassword
    val guarded = rememberGuard()
    val title = stringResource(R.string.settings_app_password)
    return listOf(
        SettingSection(
            null,
            listOf(
                SettingItem.Action(title, stringResource(if (hasPassword) R.string.settings_app_password_on else R.string.settings_app_password_off), Icons.Rounded.Password) {
                    // İlk kez parola koymak da bütün kilitleri açar hale getirir: önce cihazın kilidi sorulur.
                    if (hasPassword) actions.open(SettingsDialog.PASSWORD) else guarded(AppLock.APP_PASSWORD, title) { actions.open(SettingsDialog.PASSWORD) }
                },
                SettingItem.Action(stringResource(R.string.passwords_title), stringResource(R.string.passwords_summary), Icons.Rounded.Key, opensPage = true, onClick = actions.onPasswords),
            ),
        ),
    )
}

@Composable
internal fun connectionSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val keepAlive by settings.vpnKeepAlive.collectAsState()
    val provider by settings.dnsProvider.collectAsState()
    val custom by settings.dnsCustomUrl.collectAsState()
    val strict by settings.dnsStrict.collectAsState()
    return listOf(
        SettingSection(
            stringResource(R.string.section_vpn),
            listOf(
                SettingItem.Action(stringResource(R.string.settings_vpn_servers), stringResource(R.string.settings_vpn_servers_summary), Icons.Rounded.VpnKey, opensPage = true, onClick = actions.onVpn),
                SettingItem.Toggle(stringResource(R.string.settings_vpn_keep_alive), stringResource(R.string.settings_vpn_keep_alive_summary), Icons.Rounded.VpnLock, keepAlive) {
                    settings.setVpnKeepAlive(it)
                    components.vpnNotifier.onKeepAliveChanged(it)
                },
            ),
            note = stringResource(R.string.note_vpn_keep).takeIf { keepAlive },
        ),
        SettingSection(
            stringResource(R.string.section_dns),
            listOfNotNull(
                SettingItem.Choice(
                    stringResource(R.string.settings_dns),
                    if (provider == DnsProvider.CUSTOM) custom.ifBlank { provider.title } else provider.title,
                    Icons.Rounded.Dns,
                ) { actions.open(SettingsDialog.DNS) },
                if (provider != DnsProvider.OFF) {
                    SettingItem.Toggle(stringResource(R.string.settings_dns_strict), stringResource(R.string.settings_dns_strict_summary), Icons.Rounded.GppGood, strict) {
                        settings.setDnsStrict(it)
                        components.applyPrivacySettings()
                    }
                } else null,
            ),
            note = stringResource(R.string.note_dns),
        ),
    )
}

/** Eylemi yalnızca verilen alanın kilidi açıksa ya da kimlik doğrulanınca çalıştırır. */
@Composable
private fun rememberGuard(): (key: String, title: String, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    return { key, title, action ->
        val activity = context as? FragmentActivity
        if (activity == null) action() else context.components.appLock.authenticate(activity, key, title) { ok -> if (ok) action() }
    }
}
