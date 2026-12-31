package com.gtarayici.browser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Camera
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.sites.TextZoom
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.RowIconStyle
import com.gtarayici.browser.ui.designsystem.SwitchRow
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.support.ktx.kotlin.getOrigin

/** Site bilgisi penceresindeki "Bu site için" bölümü: yazı boyutu, masaüstü görünümü ve site izinleri. */
@Composable
fun SiteControls(tab: SessionState) {
    val components = LocalContext.current.components
    val url = tab.content.url
    val sites by components.siteSettings.sites.collectAsState()
    val global by components.settings.textZoom.collectAsState()
    val site = sites[com.gtarayici.browser.sites.SiteSettings.key(url)]
    val zoom = site?.zoom ?: global

    ListRow(
        leading = { Icon(Icons.Rounded.TextFields, null) },
        headline = { Text(stringResource(R.string.site_text_size)) },
        supporting = {
            Text(
                if (site?.zoom != null) stringResource(R.string.site_text_size_custom) else stringResource(R.string.site_text_size_default),
            )
        },
        trailing = {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { components.siteSettings.setZoom(url, TextZoom.step(zoom, up = false)) }, enabled = zoom > TextZoom.MIN) {
                    Icon(Icons.Rounded.Remove, contentDescription = stringResource(R.string.site_text_smaller))
                }
                val label = "%$zoom"
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = label },
                )
                FilledTonalIconButton(onClick = { components.siteSettings.setZoom(url, TextZoom.step(zoom, up = true)) }, enabled = zoom < TextZoom.MAX) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.site_text_larger))
                }
            }
        },
    )
    if (site?.zoom != null) {
        TextButton(onClick = { components.siteSettings.setZoom(url, null) }, modifier = Modifier.padding(start = 56.dp)) {
            Text(stringResource(R.string.site_text_size_reset, global))
        }
    }

    val desktop = tab.content.desktopMode
    val toggleDesktop = {
        components.siteSettings.setDesktop(url, !desktop)
        components.sessionUseCases.requestDesktopSite(!desktop, tab.id)
    }
    SwitchRow(stringResource(R.string.site_desktop), stringResource(R.string.site_desktop_summary), desktop, Icons.Rounded.DesktopWindows, RowIconStyle.Plain) {
        toggleDesktop()
    }

    // Reklam engelleme ve karartma bir siteyi bozarsa yalnızca o sitede kapatılabilir.
    val scope = rememberCoroutineScope()
    val blocking by components.settings.adBlocking.collectAsState()
    if (blocking) {
        val ads = site?.ads ?: true
        SwitchRow(
            stringResource(R.string.adblock_title),
            stringResource(if (ads) R.string.site_ads_on else R.string.site_ads_off),
            ads,
            Icons.Rounded.Block,
            RowIconStyle.Plain,
        ) {
            components.siteSettings.setAds(url, it)
            // Motor yeni ayarı aldıktan sonra yenilenir.
            scope.launch {
                kotlinx.coroutines.delay(250)
                components.sessionUseCases.reload(tab.id)
            }
        }
    }
    val darkening by components.settings.darkSites.collectAsState()
    if (darkening) {
        val dark = site?.dark ?: true
        SwitchRow(
            stringResource(R.string.site_dark),
            stringResource(if (dark) R.string.site_dark_on else R.string.site_dark_off),
            dark,
            Icons.Rounded.DarkMode,
            RowIconStyle.Plain,
        ) { components.siteSettings.setDark(url, it) }
    }

    // Sade sayfa bir siteyi bozarsa yalnızca o sitede kapatılabilir.
    val rejects by components.settings.cookieBannerReject.collectAsState()
    val hidesBanners by components.settings.hideAppBanners.collectAsState()
    if (rejects || hidesBanners) {
        val quiet = site?.quiet ?: true
        SwitchRow(
            stringResource(R.string.site_quiet),
            stringResource(if (quiet) R.string.site_quiet_on else R.string.site_quiet_off),
            quiet,
            Icons.Rounded.CleaningServices,
            RowIconStyle.Plain,
        ) {
            components.siteSettings.setQuiet(url, it)
            components.sessionUseCases.reload(tab.id)
        }
    }

    // Küçük pencere (resim içinde resim): müzik sitelerinde varsayılan olarak kapalı, yalnızca arka planda çalınır.
    val pipOn = components.siteSettings.pipAllowed(url)
    SwitchRow(
        stringResource(R.string.site_pip),
        stringResource(if (pipOn) R.string.site_pip_on else R.string.site_pip_off),
        pipOn,
        Icons.Rounded.PictureInPictureAlt,
        RowIconStyle.Plain,
    ) { components.siteSettings.setPip(url, it) }

    // G Oynatıcı kendiliğinden açılıyorsa sitede kapatılabilir.
    val player by components.settings.ownPlayer.collectAsState()
    val auto by components.settings.ownPlayerAuto.collectAsState()
    if (player && auto) {
        val on = components.siteSettings.playerAllowed(url)
        SwitchRow(
            stringResource(R.string.settings_own_player),
            stringResource(if (on) R.string.site_player_on else R.string.site_player_off),
            on,
            Icons.Rounded.SmartDisplay,
            RowIconStyle.Plain,
        ) { components.siteSettings.setPlayer(url, it) }
    }

    SitePermissionRows(tab)
}

/** Bu sitenin izinleri: kamera, mikrofon, konum, bildirim (karar verilmişse) ve otomatik oynatma. */
@Composable
private fun SitePermissionRows(tab: SessionState) {
    val components = LocalContext.current.components
    val scope = rememberCoroutineScope()
    val origin = tab.content.url.getOrigin() ?: return
    val private = tab.content.private
    var permissions by remember(origin) { mutableStateOf<SitePermissions?>(null) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(origin, version) {
        permissions = components.permissionStorage.findSitePermissionsBy(origin, includeTemporary = false, private = private)
    }

    fun change(update: (SitePermissions) -> SitePermissions) {
        scope.launch {
            val storage = components.permissionStorage
            val current = permissions
            if (current == null) {
                storage.save(update(SitePermissions(origin = origin, savedAt = System.currentTimeMillis())), request = null, private = private)
            } else {
                storage.update(update(current), private)
            }
            version++
        }
    }

    val p = permissions
    PermissionRow(Icons.Rounded.Camera, R.string.site_perm_camera, p?.camera) { allow -> change { it.copy(camera = status(allow)) } }
    PermissionRow(Icons.Rounded.Mic, R.string.site_perm_microphone, p?.microphone) { allow -> change { it.copy(microphone = status(allow)) } }
    PermissionRow(Icons.Rounded.LocationOn, R.string.site_perm_location, p?.location) { allow -> change { it.copy(location = status(allow)) } }
    PermissionRow(Icons.Rounded.Notifications, R.string.site_perm_notification, p?.notification) { allow -> change { it.copy(notification = status(allow)) } }

    // Otomatik oynatma her zaman gösterilir: varsayılan olarak sesli oynatma engellidir.
    val autoplay = p?.autoplayAudible == SitePermissions.AutoplayStatus.ALLOWED
    SwitchRow(
        stringResource(R.string.site_perm_autoplay),
        stringResource(if (autoplay) R.string.site_perm_allowed else R.string.site_perm_autoplay_blocked),
        autoplay,
        Icons.Rounded.PlayCircle,
        RowIconStyle.Plain,
    ) { allow ->
        change {
            val s = if (allow) SitePermissions.AutoplayStatus.ALLOWED else SitePermissions.AutoplayStatus.BLOCKED
            it.copy(autoplayAudible = s, autoplayInaudible = if (allow) s else it.autoplayInaudible)
        }
    }
}

/** Yalnızca site bu izni daha önce istemişse (izin verilmiş veya engellenmişse) gösterilir. */
@Composable
private fun PermissionRow(icon: ImageVector, title: Int, status: SitePermissions.Status?, onChange: (Boolean) -> Unit) {
    if (status == null || status == SitePermissions.Status.NO_DECISION) return
    val allowed = status == SitePermissions.Status.ALLOWED
    SwitchRow(
        stringResource(title),
        stringResource(if (allowed) R.string.site_perm_allowed else R.string.site_perm_blocked),
        allowed,
        icon,
        RowIconStyle.Plain,
        onChange,
    )
}

private fun status(allow: Boolean) = if (allow) SitePermissions.Status.ALLOWED else SitePermissions.Status.BLOCKED
