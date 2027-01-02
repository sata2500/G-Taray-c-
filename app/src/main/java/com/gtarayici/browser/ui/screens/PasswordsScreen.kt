package com.gtarayici.browser.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.SavedLogin
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.designsystem.AddFab
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.launch

/** Parolalar ekranının kilit anahtarı: ekran her açılışta (uygulama arka plana gidince) yeniden kilitlenir. */
const val PASSWORDS_LOCK_KEY = "passwords"

@Composable
fun PasswordsScreen(onOpen: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val components = context.components
    val lock = components.appLock
    // Doğrudan kilitten okunur: uygulama arka plana gidince ekran açık kalsa da yeniden kilitlenir.
    val unlocked = lock.isUnlocked(PASSWORDS_LOCK_KEY)
    val title = stringResource(R.string.passwords_title)
    val authenticate = {
        (context as? FragmentActivity)?.let { activity ->
            lock.authenticate(activity, PASSWORDS_LOCK_KEY, title, passwordField = true) { }
        }
    }
    LaunchedEffect(unlocked) { if (!unlocked) authenticate() }
    // Sayfadan çıkınca bir dakika sonra kilitlenir; kısa süre içinde geri dönülürse yeniden sorulmaz.
    androidx.compose.runtime.DisposableEffect(Unit) {
        lock.keep(PASSWORDS_LOCK_KEY)
        onDispose { lock.lockLater(PASSWORDS_LOCK_KEY) }
    }

    // Dosya seçilirken uygulama arka plana geçip ekran kilitlenir; sonuç yine işlensin diye kilidin dışında durur.
    val scope = components.applicationScope
    val app = context.applicationContext
    val failed = { components.messenger.error(UiText.res(R.string.passwords_csv_failed)) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { PasswordFiles.import(app, uri) }.getOrNull()
                ?.let { components.messenger.success(UiText.plural(R.plurals.passwords_imported, it, it)) } ?: failed()
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            runCatching { PasswordFiles.export(app, uri) }
                .onSuccess { components.messenger.success(UiText.plural(R.plurals.passwords_exported, it, it)) }.onFailure { failed() }
        }
    }

    OverlayScaffold(title = title, onBack = onBack) { modifier ->
        if (unlocked) {
            PasswordList(onOpen, modifier, onImport = { import.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }, onExport = { export.launch("parolalar.csv") })
        } else {
            LockScreen(stringResource(R.string.passwords_locked_title), PASSWORDS_LOCK_KEY, modifier, body = stringResource(R.string.passwords_locked)) {
                authenticate()
            }
        }
    }
}

@Composable
private fun PasswordList(onOpen: (String) -> Unit, modifier: Modifier, onImport: () -> Unit, onExport: () -> Unit) {
    val context = LocalContext.current
    val components = context.components
    val store = components.passwords
    val settings = components.settings
    // Ekran kapansa da iş yarıda kalmaz (silme, içe aktarma, "Geri al").
    val scope = components.applicationScope
    val profile by components.profiles.active.collectAsState()
    val logins by remember(profile.id) { store.logins(profile.id) }.collectAsState(initial = null)
    val saveOn by settings.savePasswords.collectAsState()
    val autofillOn by settings.autofillPasswords.collectAsState()
    val authOn by settings.authBeforeFill.collectAsState()
    val neverVersion by store.neverSaveVersion.collectAsState()
    val never = remember(neverVersion, profile.id) { store.neverSave().sorted() }
    val upgrade by store.upgradeProgress.collectAsState()
    // Uygulama adları telefondan sorulur; her çizimde değil, liste değişince bir kez.
    val names by androidx.compose.runtime.produceState(emptyMap<String, String>(), logins) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { logins.orEmpty().associate { it.guid to loginName(context, it) } }
    }
    LaunchedEffect(Unit) { scope.launch { runCatching { store.upgrade() } } }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<SavedLogin?>(null) }
    var editing by remember { mutableStateOf<SavedLogin?>(null) }
    var adding by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val delete = { login: SavedLogin ->
        selected = null
        scope.launch {
            val removed = store.delete(login.guid) ?: return@launch
            components.messenger.undoable(UiText.res(R.string.passwords_deleted), "parola-sil-${login.guid}") {
                scope.launch { store.restore(removed) }
            }
        }
    }

    OverlayScaffoldContent(modifier, fab = { AddFab(stringResource(R.string.passwords_add)) { adding = true } }) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                SectionCard(
                    listOf(
                        {
                            SwitchRow(stringResource(R.string.passwords_save), stringResource(R.string.passwords_save_summary), saveOn, Icons.Rounded.Password) {
                                settings.setSavePasswords(it)
                            }
                        },
                        {
                            SwitchRow(stringResource(R.string.passwords_autofill), stringResource(R.string.passwords_autofill_summary), autofillOn, Icons.Rounded.AutoAwesome) {
                                settings.setAutofillPasswords(it)
                            }
                        },
                        if (autofillOn) { {
                            SwitchRow(stringResource(R.string.passwords_auth_fill), stringResource(R.string.passwords_auth_fill_summary), authOn, Icons.Rounded.Fingerprint) {
                                settings.setAuthBeforeFill(it)
                                components.applyPrivacySettings()
                            }
                        } } else null,
                        { PhoneFillRow() },
                        { PasskeyRow() },
                        { PasswordTileRow() },
                        if (logins.isNullOrEmpty()) null else {
                            { NavRow(stringResource(R.string.passwords_check), stringResource(R.string.passwords_check_summary), Icons.Rounded.HealthAndSafety) { checking = true } }
                        },
                    ),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            upgrade?.let { (done, total) ->
                item {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.passwords_upgrading, done, total), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        androidx.compose.material3.LinearProgressIndicator(progress = { done / total.coerceAtLeast(1).toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            val list = logins
            if (list != null && list.isNotEmpty()) {
                item { FilterField(query) { query = it } }
                val shown = list.filter { query.isBlank() || TextMatch.containsAny(query, names[it.guid] ?: it.host, it.host, it.username) }
                item { SectionHeader(pluralStringResource(R.plurals.passwords_count, list.size, list.size)) }
                items(shown, key = { it.guid }) { login ->
                    ListRow(
                        headline = { Text(names[login.guid] ?: login.host, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = {
                            Text(
                                login.username.ifEmpty { stringResource(R.string.passwords_no_username) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leading = { LoginIcon(login.origin, 28.dp) },
                        modifier = Modifier.clickable { selected = login },
                    )
                }
            } else if (list != null && upgrade == null) {
                item {
                    EmptyState(
                        stringResource(R.string.passwords_empty),
                        icon = Icons.Rounded.Key,
                        modifier = Modifier.height(320.dp),
                    )
                }
            }
            if (never.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.passwords_never_title)) }
                items(never, key = { "never-$it" }) { origin ->
                    ListRow(
                        headline = { Text(LoginMatching.displayHost(origin), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leading = { Icon(Icons.Rounded.Block, contentDescription = null) },
                        trailing = {
                            IconButton(onClick = { store.removeNeverSave(origin) }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.passwords_never_remove))
                            }
                        },
                    )
                }
            }
            item {
                SectionHeader(stringResource(R.string.passwords_move))
                SectionCard(
                    listOf(
                        { NavRow(stringResource(R.string.passwords_import), stringResource(R.string.passwords_import_summary), Icons.Rounded.FileDownload, onClick = onImport) },
                        if (logins.isNullOrEmpty()) null else {
                            { NavRow(stringResource(R.string.passwords_export), stringResource(R.string.passwords_export_summary), Icons.Rounded.FileUpload) { exporting = true } }
                        },
                    ),
                )
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }

    if (checking) PasswordCheckSheet(logins.orEmpty(), onPick = { checking = false; selected = it }, onDismiss = { checking = false })
    if (exporting) {
        AlertDialog(
            onDismissRequest = { exporting = false },
            title = { Text(stringResource(R.string.passwords_export)) },
            text = { Text(stringResource(R.string.passwords_export_warning)) },
            confirmButton = { TextButton(onClick = { exporting = false; onExport() }) { Text(stringResource(R.string.passwords_export_go)) } },
            dismissButton = { TextButton(onClick = { exporting = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    selected?.let { login ->
        LoginDetailDialog(
            login,
            onOpen = { selected = null; onOpen(login.origin) },
            onEdit = { selected = null; editing = login },
            onDelete = { delete(login) },
            onDismiss = { selected = null },
        )
    }
    editing?.let { login ->
        LoginEditDialog(
            initialSite = login.origin,
            initialUser = login.username,
            initialPassword = login.password,
            siteEditable = false,
            onSave = { _, user, pw -> scope.launch { store.edit(login.guid, user, pw) }; editing = null },
            onDismiss = { editing = null },
        )
    }
    if (adding) {
        LoginEditDialog(
            initialSite = "",
            initialUser = "",
            initialPassword = "",
            siteEditable = true,
            onSave = { site, user, pw ->
                scope.launch {
                    val app = LoginMatching.packageOf(site)
                    val guid = store.add(if (app.isEmpty()) normalizeSite(site) else site, user, pw)
                    if (app.isNotEmpty() && guid != null) com.gtarayici.browser.passwords.AppLinks(context).link(app, guid)
                }
                adding = false
            },
            onDismiss = { adding = false },
        )
    }
}

/** OverlayScaffold içeriği + ekleme düğmesi (iskelet tek bir yerde kalsın diye küçük yardımcı). */
@Composable
private fun OverlayScaffoldContent(modifier: Modifier, fab: @Composable () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(modifier) {
        content()
        androidx.compose.foundation.layout.Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) { fab() }
    }
}

@Composable
private fun LoginDetailDialog(
    login: SavedLogin,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { LoginIcon(login.origin, 40.dp) },
        title = { Text(loginName(context, login), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DetailLine(
                    label = stringResource(R.string.passwords_username),
                    value = login.username.ifEmpty { stringResource(R.string.passwords_no_username) },
                ) { copy(context, login.username, sensitive = false) }
                DetailLine(
                    label = stringResource(R.string.passwords_password),
                    value = if (reveal) login.password else "•".repeat(login.password.length.coerceIn(6, 16)),
                    extra = {
                        IconButton(onClick = { reveal = !reveal }) {
                            Icon(
                                if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(if (reveal) R.string.passwords_hide else R.string.passwords_show),
                            )
                        }
                    },
                ) { copy(context, login.password, sensitive = true) }
                if (!LoginMatching.isApp(login.origin)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onOpen) {
                        Icon(Icons.Rounded.OpenInBrowser, null)
                        Text(stringResource(R.string.passwords_open_site), Modifier.padding(start = 6.dp))
                    }
                }
                LinkedApps(login)
            }
        },
        confirmButton = {
            TextButton(onClick = onEdit) {
                Icon(Icons.Rounded.Edit, null)
                Text(stringResource(R.string.action_edit), Modifier.padding(start = 6.dp))
            }
        },
        dismissButton = {
            TextButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.action_delete), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String, extra: @Composable () -> Unit = {}, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        extra()
        IconButton(onClick = onCopy) { Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.action_copy)) }
    }
}

@Composable
private fun LoginEditDialog(
    initialSite: String,
    initialUser: String,
    initialPassword: String,
    siteEditable: Boolean,
    onSave: (site: String, user: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var site by remember { mutableStateOf(initialSite) }
    var user by remember { mutableStateOf(initialUser) }
    var password by remember { mutableStateOf(initialPassword) }
    var reveal by remember { mutableStateOf(false) }
    var app by remember { mutableStateOf<AppChoice?>(null) }
    var forApp by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val siteValid = !siteEditable || if (forApp) app != null else LoginMatching.hostOf(normalizeSite(site)).contains('.')
    val target = if (forApp) app?.let { LoginMatching.appOrigin(it.packageName) }.orEmpty() else site
    if (picking) AppPickerSheet(onPick = { app = it; picking = false }, onDismiss = { picking = false })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (siteEditable) R.string.passwords_add else R.string.passwords_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (siteEditable) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(R.string.passwords_site, R.string.passwords_app).forEachIndexed { index, label ->
                            val chosen = forApp == (index == 1)
                            SegmentedButton(chosen, { forApp = index == 1; if (forApp && app == null) picking = true }, SegmentedButtonDefaults.itemShape(index, 2)) { Text(stringResource(label)) }
                        }
                    }
                }
                if (siteEditable && forApp) {
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                        app?.let { AppIcon(it.packageName) }
                        Text(app?.label ?: stringResource(R.string.passwords_app_pick), Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else if (siteEditable) {
                    OutlinedTextField(
                        value = site,
                        onValueChange = { site = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.passwords_site)) },
                        placeholder = { Text("example.com") },
                        isError = site.isNotBlank() && !siteValid,
                        supportingText = if (site.isNotBlank() && !siteValid) {
                            { Text(stringResource(R.string.passwords_site_invalid)) }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.passwords_username)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.passwords_password)) },
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { reveal = !reveal }) {
                            Icon(
                                if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                stringResource(if (reveal) R.string.passwords_hide else R.string.passwords_show),
                            )
                        }
                    },
                )
                PasswordMakerRow { password = it; reveal = true }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(target, user, password) }, enabled = password.isNotEmpty() && siteValid && target.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** "example.com" → "https://example.com" (elle eklenen kayıtların kökeni). */
internal fun normalizeSite(input: String): String {
    val trimmed = input.trim()
    val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    return LoginMatching.normalizeOrigin(withScheme)
}

/** Parola panoya hassas olarak kopyalanır: Android 13+ önizlemede göstermez. */
private fun copy(context: Context, text: String, sensitive: Boolean) {
    val clip = ClipData.newPlainText(if (sensitive) "Parola" else "Kullanıcı adı", text)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    // Android 13+ kopyalamayı kendisi bildirir; eskilerde kısa bir mesaj gösterilir.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        context.components.messenger.info(UiText.res(R.string.passwords_copied))
    }
}
