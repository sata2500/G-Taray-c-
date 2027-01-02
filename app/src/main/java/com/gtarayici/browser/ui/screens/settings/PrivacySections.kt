package com.gtarayici.browser.ui.screens.settings

import kotlinx.coroutines.launch
import android.text.format.DateUtils
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FrontHand
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockPerson
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Share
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
import java.text.NumberFormat

// Reflex'in alt sayfaları, gizli sekmeler, kilitler ve bağlantı.

/** Reflex → Reklam ve izleyiciler. */
@Composable
internal fun trackerSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val engine by components.reflexEngine.state.collectAsState()
    val lists by settings.reflexLists.collectAsState()
    val strict by settings.strictTracking.collectAsState()
    val cookies by settings.cookieBannerReject.collectAsState()
    val banners by settings.hideAppBanners.collectAsState()
    LaunchedEffect(Unit) {
        components.reflexEngine.updated.collect { count ->
            components.messenger.success(if (count > 0) UiText.res(R.string.reflex_lists_updated, count) else UiText.res(R.string.reflex_lists_fresh))
        }
    }
    return listOfNotNull(
        SettingSection(
            null,
            listOf(
                SettingItem.Toggle(
                    stringResource(R.string.adblock_title),
                    when {
                        !engine.on -> stringResource(R.string.adblock_row_off)
                        !engine.ready -> stringResource(R.string.adblock_starting)
                        else -> stringResource(R.string.adblock_row_on, NumberFormat.getIntegerInstance().format(engine.rules))
                    },
                    Icons.Rounded.Block,
                    engine.on,
                ) { settings.setAdBlocking(it) },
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
        if (!engine.on) null else SettingSection(
            stringResource(R.string.section_lists),
            listOf(
                SettingItem.Action(
                    stringResource(R.string.reflex_lists_update),
                    when {
                        engine.updating -> stringResource(R.string.reflex_lists_updating)
                        engine.updatedAt > 0 -> stringResource(
                            R.string.reflex_lists_when, engine.lists,
                            DateUtils.getRelativeTimeSpanString(engine.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                        )
                        else -> stringResource(R.string.reflex_lists_auto)
                    },
                    Icons.Rounded.Update,
                ) { if (engine.ready && !engine.updating) components.reflexEngine.update() },
                SettingItem.Toggle(stringResource(R.string.reflex_list_links), stringResource(R.string.reflex_list_links_summary), Icons.Rounded.Link, lists.links) {
                    settings.setReflexLists(lists.copy(links = it))
                },
                SettingItem.Toggle(stringResource(R.string.reflex_list_annoyances), stringResource(R.string.reflex_list_annoyances_summary), Icons.Rounded.FrontHand, lists.annoyances) {
                    settings.setReflexLists(lists.copy(annoyances = it))
                },
                SettingItem.Toggle(stringResource(R.string.reflex_list_cookies), stringResource(R.string.reflex_list_cookies_summary), Icons.Rounded.Cookie, lists.cookies) {
                    settings.setReflexLists(lists.copy(cookies = it))
                },
                SettingItem.Toggle(stringResource(R.string.reflex_list_social), stringResource(R.string.reflex_list_social_summary), Icons.Rounded.Share, lists.social) {
                    settings.setReflexLists(lists.copy(social = it))
                },
            ),
        ),
    )
}

/** Reflex → Zararlı ve güvensiz siteler. */
@Composable
internal fun threatSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val guard by settings.linkGuard.collectAsState()
    val https by settings.httpsOnly.collectAsState()
    val localNetwork by settings.localNetworkGuard.collectAsState()
    val danger by components.dangerList.state.collectAsState()
    val scan by settings.fileScan.collectAsState()
    val signatures by components.fileGuard.list.collectAsState()
    val caged by components.fileGuard.quarantine.entries.collectAsState()
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    return listOfNotNull(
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
        SettingSection(
            null,
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.scan_setting), stringResource(R.string.scan_setting_summary), Icons.Rounded.BugReport, scan, settings::setFileScan),
                SettingItem.Action(stringResource(R.string.apps_title), stringResource(R.string.apps_setting), Icons.Rounded.PhonelinkSetup) { actions.open(SettingsDialog.APP_SCAN) },
                SettingItem.Action(
                    stringResource(R.string.scan_quarantine),
                    if (caged.isEmpty()) stringResource(R.string.scan_quarantine_empty) else androidx.compose.ui.res.pluralStringResource(R.plurals.scan_quarantine_count, caged.size, caged.size),
                    Icons.Rounded.Lock,
                ) { context.startActivity(com.gtarayici.browser.reflex.scan.FileReportActivity.list(context)) },
                if (!scan) null else SettingItem.Action(
                    stringResource(R.string.scan_list),
                    when {
                        signatures.updating -> stringResource(R.string.reflex_lists_updating)
                        signatures.failed -> stringResource(R.string.scan_list_failed)
                        signatures.count == 0 -> stringResource(R.string.scan_list_empty)
                        else -> stringResource(
                            R.string.scan_list_state, java.text.NumberFormat.getIntegerInstance().format(signatures.count),
                            DateUtils.getRelativeTimeSpanString(signatures.date, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString(),
                        )
                    },
                    Icons.Rounded.Update,
                ) { if (!signatures.updating) scope.launch { components.fileGuard.update() } },
                if (!scan) null else SettingItem.Info(stringResource(R.string.scan_list_source), stringResource(R.string.scan_list_note), Icons.Rounded.Link),
            ),
        ),
        if (!guard) null else SettingSection(
            null,
            listOf(
                SettingItem.Action(
                    stringResource(R.string.danger_list_title),
                    when {
                        danger.updating -> stringResource(R.string.reflex_lists_updating)
                        danger.failed -> stringResource(R.string.danger_list_failed)
                        danger.count == 0 -> stringResource(R.string.danger_list_empty)
                        else -> stringResource(
                            R.string.danger_list_state, java.text.NumberFormat.getIntegerInstance().format(danger.count),
                            DateUtils.getRelativeTimeSpanString(danger.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                        )
                    },
                    Icons.Rounded.Update,
                ) { if (!danger.updating) scope.launch { components.dangerList.update() } },
                SettingItem.Info(stringResource(R.string.danger_list_source), stringResource(R.string.danger_list_note), Icons.Rounded.Link),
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
    val lockOnLeave by settings.lockPrivateOnLeave.collectAsState()
    val secure by settings.securePrivateTabs.collectAsState()
    val tor by settings.torPrivate.collectAsState()
    val torPath by settings.torPath.collectAsState()
    val encrypt by settings.encryptPrivateDownloads.collectAsState()
    val guarded = rememberGuard()
    val lockTitle = stringResource(R.string.lock_title_private)
    return listOf(
        SettingSection(
            stringResource(R.string.section_when_leaving),
            listOfNotNull(
                SettingItem.Choice(stringResource(R.string.settings_private_keep), privateKeepLabel(keep), Icons.Rounded.Timer) { actions.open(SettingsDialog.PRIVATE_KEEP) },
                SettingItem.Toggle(stringResource(R.string.settings_lock_private), stringResource(R.string.settings_lock_private_summary), Icons.Rounded.LockPerson, lock) {
                    // Kilidi kapatmak, kilidi açabilmeyi gerektirir.
                    if (it) settings.setLockPrivateTabs(true) else guarded(AppLock.PRIVATE, lockTitle) { settings.setLockPrivateTabs(false) }
                },
                if (lock) {
                    SettingItem.Toggle(stringResource(R.string.settings_lock_on_leave), stringResource(R.string.settings_lock_on_leave_summary), Icons.AutoMirrored.Rounded.ExitToApp, lockOnLeave) {
                        if (it) settings.setLockPrivateOnLeave(true) else guarded(AppLock.PRIVATE, lockTitle) { settings.setLockPrivateOnLeave(false) }
                    }
                } else null,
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
                SettingItem.Action(stringResource(R.string.forms_title), stringResource(R.string.forms_summary), Icons.Rounded.CreditCard, opensPage = true, onClick = actions.onForms),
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
    val dnsState by components.secureDns.state.collectAsState()
    val unfiltered by components.secureDns.unfiltered.collectAsState()
    val phoneDns = androidx.compose.runtime.remember(dnsState) { components.secureDns.phoneDns() }
    androidx.compose.runtime.LaunchedEffect(Unit) { components.secureDns.check(wait = 0) }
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
                    dnsSummary(if (provider == DnsProvider.CUSTOM) custom.ifBlank { provider.title } else provider.title, provider, dnsState, phoneDns),
                    Icons.Rounded.Dns,
                ) { actions.open(SettingsDialog.DNS) },
                if (provider != DnsProvider.OFF) {
                    SettingItem.Toggle(stringResource(R.string.settings_dns_strict), stringResource(R.string.settings_dns_strict_summary), Icons.Rounded.GppGood, strict) {
                        settings.setDnsStrict(it)
                        components.applyDnsSettings()
                    }
                } else null,
                if (unfiltered) {
                    SettingItem.Toggle(stringResource(R.string.dns_unfiltered_title), stringResource(R.string.dns_unfiltered_summary), Icons.Rounded.Dns, true) {
                        components.secureDns.setUnfiltered(it)
                    }
                } else null,
            ),
            note = stringResource(R.string.note_dns),
        ),
    )
}

/** Seçilen hizmet ve gerçekte ne olduğu: çalışıyor, ulaşılamıyor ya da telefonun DNS'i kullanılıyor. */
@Composable
private fun dnsSummary(name: String, provider: DnsProvider, state: com.gtarayici.browser.network.DnsState, phoneDns: String?): String {
    val status = when {
        provider == DnsProvider.OFF -> phoneDns?.let { stringResource(R.string.dns_state_phone, it) }
        else -> when (state) {
            com.gtarayici.browser.network.DnsState.OFF, com.gtarayici.browser.network.DnsState.CHECKING -> stringResource(R.string.dns_state_checking)
            com.gtarayici.browser.network.DnsState.WORKING -> stringResource(R.string.dns_state_working)
            com.gtarayici.browser.network.DnsState.FALLBACK ->
                if (phoneDns != null) stringResource(R.string.dns_state_fallback_named, phoneDns) else stringResource(R.string.dns_state_fallback)
            com.gtarayici.browser.network.DnsState.FAILED -> stringResource(R.string.dns_state_failed)
            com.gtarayici.browser.network.DnsState.VPN -> stringResource(R.string.dns_state_vpn)
        }
    }
    return if (status == null) name else "$name\n$status"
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
