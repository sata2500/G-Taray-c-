package com.gtarayici.browser.ui.screens.settings

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.settings.CacheSize
import com.gtarayici.browser.settings.DataSaverMode
import com.gtarayici.browser.network.DataSaverPolicy
import com.gtarayici.browser.network.LinkInfo
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.feedback.InputValidation
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.screens.passwordError

/** Tek seçimli liste penceresi (arama motoru, tema, DNS sağlayıcısı). */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    /** Seçeneklerin altındaki açıklama. */
    note: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(label, modifier = Modifier.padding(start = Spacing.md))
                    }
                }
                note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.sm))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun themeLabel(mode: ThemeMode) = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)

@Composable
fun fingerprintLabel(guard: com.gtarayici.browser.reflex.FingerprintGuard) = stringResource(
    when (guard) {
        com.gtarayici.browser.reflex.FingerprintGuard.OFF -> R.string.fingerprint_off
        com.gtarayici.browser.reflex.FingerprintGuard.PRIVATE -> R.string.fingerprint_private
        com.gtarayici.browser.reflex.FingerprintGuard.ALWAYS -> R.string.fingerprint_always
    },
)

@Composable
fun privateLookLabel(look: com.gtarayici.browser.settings.PrivateLook) = stringResource(
    when (look) {
        com.gtarayici.browser.settings.PrivateLook.ACCENT -> R.string.private_look_accent
        com.gtarayici.browser.settings.PrivateLook.FULL -> R.string.private_look_full
        com.gtarayici.browser.settings.PrivateLook.NONE -> R.string.private_look_none
    },
)

@Composable
fun privateKeepLabel(keep: com.gtarayici.browser.settings.PrivateTabsKeep) = stringResource(
    when (keep) {
        com.gtarayici.browser.settings.PrivateTabsKeep.APP_CLOSED -> R.string.private_keep_app
        com.gtarayici.browser.settings.PrivateTabsKeep.MINUTES_15 -> R.string.private_keep_15m
        com.gtarayici.browser.settings.PrivateTabsKeep.HOUR_1 -> R.string.private_keep_1h
        com.gtarayici.browser.settings.PrivateTabsKeep.HOURS_12 -> R.string.private_keep_12h
        com.gtarayici.browser.settings.PrivateTabsKeep.DAY_1 -> R.string.private_keep_1d
        com.gtarayici.browser.settings.PrivateTabsKeep.WEEK_1 -> R.string.private_keep_1w
        com.gtarayici.browser.settings.PrivateTabsKeep.ALWAYS -> R.string.private_keep_always
    },
)

/** Gizli sekmelerin ne zaman kapanacağı; ayarlardan ve gizli sekmeler listesinden açılır. */
@Composable
fun PrivateKeepDialog(settings: com.gtarayici.browser.settings.AppSettings, onDismiss: () -> Unit) = ChoiceDialog(
    title = stringResource(R.string.settings_private_keep),
    options = com.gtarayici.browser.settings.PrivateTabsKeep.entries.map { it to privateKeepLabel(it) },
    selected = settings.privateTabsKeep.collectAsState().value,
    onSelect = { settings.setPrivateTabsKeep(it); onDismiss() },
    onDismiss = onDismiss,
    note = stringResource(R.string.settings_private_keep_note),
)

@Composable
fun appLinksLabel(mode: com.gtarayici.browser.links.AppLinksMode) = stringResource(
    when (mode) {
        com.gtarayici.browser.links.AppLinksMode.ASK -> R.string.app_links_ask
        com.gtarayici.browser.links.AppLinksMode.ALWAYS -> R.string.app_links_always
        com.gtarayici.browser.links.AppLinksMode.NEVER -> R.string.app_links_never
    },
)

@Composable
fun dataSaverLabel(mode: DataSaverMode) = stringResource(
    when (mode) {
        DataSaverMode.OFF -> R.string.data_saver_off
        DataSaverMode.AUTO -> R.string.data_saver_auto
        DataSaverMode.ON -> R.string.data_saver_on
    },
)

@Composable
fun cacheSizeLabel(size: CacheSize) =
    if (size == CacheSize.AUTO) stringResource(R.string.cache_size_auto)
    else if (size.megabytes >= 1024) "${size.megabytes / 1024} GB" else "${size.megabytes} MB"

@Composable
fun connectionLabel(link: LinkInfo?): String {
    if (link == null) return stringResource(R.string.data_saver_link_none)
    val parts = buildList {
        add(stringResource(if (link.metered) R.string.data_saver_link_metered else R.string.data_saver_link_unmetered))
        if (link.downstreamKbps in 1 until DataSaverPolicy.SLOW_KBPS) add(stringResource(R.string.data_saver_link_slow))
        if (link.systemSaver) add(stringResource(R.string.data_saver_link_system))
    }
    return parts.joinToString(" · ")
}

/** Siteye özel ayarlar (yazı boyutu, masaüstü görünümü) olan siteler; her biri sıfırlanabilir. */
@Composable
fun SitePrefsDialog(onDismiss: () -> Unit) {
    val sites = LocalContext.current.components.siteSettings
    val list by sites.sites.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_site_prefs)) },
        text = {
            if (list.isEmpty()) {
                Text(stringResource(R.string.settings_site_prefs_empty))
            } else {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    list.toSortedMap().forEach { (host, prefs) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(host, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    listOfNotNull(
                                        prefs.zoom?.let { stringResource(R.string.site_prefs_zoom, it) },
                                        stringResource(R.string.site_desktop).takeIf { prefs.desktop },
                                        prefs.pip?.let { stringResource(if (it) R.string.site_prefs_pip_on else R.string.site_prefs_pip_off) },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { sites.reset(host) }) { Text(stringResource(R.string.site_prefs_reset)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

/** Özel arama motoru: arama sonuç sayfasının adresi, aranan metnin yerinde %s. */
@Composable
fun CustomSearchDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial.ifBlank { "https://" }) }
    val valid = com.gtarayici.browser.search.CustomSearch.isValid(value)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.search_engine_custom)) },
        text = {
            Column {
                Text(stringResource(R.string.search_engine_custom_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    isError = value.length > 8 && !valid,
                    placeholder = { Text("https://ornek.com/ara?q=%s") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value) }, enabled = valid) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Özel DNS-over-HTTPS adresi; yazarken denetlenir. */
@Composable
fun DnsCustomDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    val problem = InputValidation.dohUrl(value)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_dns_custom_title)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.settings_dns_custom_hint)) },
                isError = problem != null,
                supportingText = problem?.let { { Text(stringResource(it)) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        },
        confirmButton = {
            TextButton(enabled = value.isNotBlank() && problem == null, onClick = { onSave(value) }) {
                Text(stringResource(R.string.profile_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Tarama verilerini silme onayı: geri alınamaz bir işlem olduğu için onay istenir. */
@Composable
fun ClearDataDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_clear_data)) },
        text = { Text(stringResource(R.string.settings_clear_data_confirm)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Tanılama kaydının tamamı: seçilebilir metin, paylaş ve kopyala. */
@Composable
fun DiagnosticsLogDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val text = remember { Diagnostics.dump().ifBlank { resources.getString(R.string.diag_empty) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diag_log_title)) },
        text = {
            SelectionContainer {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE)),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, null)) }
            }) { Text(stringResource(R.string.action_share)) }
        },
        dismissButton = {
            TextButton(onClick = {
                com.gtarayici.browser.diagnostics.ReportActions.copy(context, "G-Tarayıcı tanılama", text)
                context.components.messenger.copied(UiText.res(R.string.diag_copied))
            }) { Text(stringResource(R.string.diag_copy)) }
        },
    )
}

/** Uygulama parolasını belirleme, değiştirme veya kaldırma. */
@Composable
fun PasswordDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lock = context.components.appLock
    val hasPassword = lock.hasPassword
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { try { action() } finally { busy = false } }
    }
    val field = @Composable { value: String, label: Int, onChange: (String) -> Unit ->
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it); error = null },
            singleLine = true,
            label = { Text(stringResource(label)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (hasPassword) R.string.password_change_title else R.string.password_set_title)) },
        text = {
            Column {
                if (hasPassword) field(current, R.string.password_current) { current = it }
                field(new, R.string.password_new) { new = it }
                field(repeat, R.string.password_repeat) { repeat = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (hasPassword) {
                    TextButton(enabled = !busy, onClick = {
                        run {
                            if (lock.tryPassword(current)) {
                                lock.removePassword()
                                context.components.messenger.success(UiText.res(R.string.password_removed))
                                onDismiss()
                            } else {
                                error = passwordError(lock, resources)
                            }
                        }
                    }) { Text(stringResource(R.string.password_remove), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                run {
                    // Önce yeni parola denetlenir: yazım hatası, eski parolanın deneme hakkından düşmesin.
                    error = when {
                        new.length < AppLock.MIN_PASSWORD_LENGTH -> resources.getString(R.string.password_too_short)
                        new != repeat -> resources.getString(R.string.password_mismatch)
                        hasPassword && !lock.tryPassword(current) -> passwordError(lock, resources)
                        else -> null
                    }
                    if (error == null) {
                        lock.setPassword(new)
                        context.components.messenger.success(UiText.res(R.string.password_saved))
                        onDismiss()
                    }
                }
            }) { Text(stringResource(R.string.profile_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
