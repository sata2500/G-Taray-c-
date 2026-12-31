package com.gtarayici.browser.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Spacing
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.text.style.TextOverflow
import com.gtarayici.browser.ui.feedback.UiText
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Public
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.gtarayici.browser.extensions.AddonCompatibility
import com.gtarayici.browser.extensions.AmoLink
import com.gtarayici.browser.extensions.DesktopAddonInstaller
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.gtarayici.browser.ui.designsystem.ListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import androidx.compose.foundation.layout.Box
import com.gtarayici.browser.extensions.ExtensionManager
import com.gtarayici.browser.extensions.ExtensionPermissions
import com.gtarayici.browser.extensions.displayName
import com.gtarayici.browser.ui.BrowserController
import com.gtarayici.browser.ui.components.observe
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.concept.engine.webextension.WebExtension

@Composable
fun ExtensionsScreen(controller: BrowserController, onBack: () -> Unit) {
    val components = LocalContext.current.components
    val extensions by components.extensions.installed.collectAsState()
    LaunchedEffect(Unit) { components.extensions.refresh() }
    var askLink by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { components.desktopAddons.startFromFile(it) }
    }
    if (askLink) AddonLinkDialog(onDismiss = { askLink = false }) { text ->
        askLink = false
        components.desktopAddons.start(text)
    }

    OverlayScaffold(title = stringResource(R.string.extensions_title), onBack = onBack) { modifier ->
        LazyColumn(modifier) {
            item {
                // Masaüstü eklentileri: sitede Android için kurma düğmesi çıkmaz; menüdeki "Eklentiyi kur" ya da
                // son iki yol onları da kurar (bkz. DesktopAddonInstaller).
                SectionCard(
                    listOf(
                        {
                            NavRow(stringResource(R.string.extensions_get_more), stringResource(R.string.extensions_get_more_summary), Icons.Rounded.Search, hue = Color(0xFF3F72C9)) {
                                controller.loadUrl(ExtensionManager.AMO_ANDROID_URL, inNewTab = true)
                            }
                        },
                        {
                            NavRow(stringResource(R.string.extensions_all), stringResource(R.string.extensions_all_summary), Icons.Rounded.Public, hue = Color(0xFF8E52BE)) {
                                controller.loadUrl(AmoLink.ALL_EXTENSIONS_URL, inNewTab = true)
                            }
                        },
                        {
                            NavRow(stringResource(R.string.adblock_update), stringResource(R.string.adblock_update_summary), Icons.Rounded.Update, hue = Color(0xFF2F8A52)) {
                                components.messenger.info(UiText.res(R.string.adblock_updating))
                                components.extensions.updateAll(userInitiated = true) { updated ->
                                    components.messenger.success(if (updated > 0) UiText.res(R.string.adblock_updated, updated) else UiText.res(R.string.adblock_up_to_date))
                                }
                            }
                        },
                        {
                            NavRow(stringResource(R.string.extensions_from_link), stringResource(R.string.extensions_from_link_summary), Icons.Rounded.Link, hue = Color(0xFF23917F)) {
                                askLink = true
                            }
                        },
                        {
                            NavRow(stringResource(R.string.extensions_from_file), stringResource(R.string.extensions_from_file_summary), Icons.Rounded.FolderOpen, hue = Color(0xFFD8901C)) {
                                pickFile.launch(arrayOf("application/x-xpinstall", "application/zip", "application/octet-stream"))
                            }
                        },
                    ),
                )
                if (extensions.isNotEmpty()) SectionHeader(stringResource(R.string.extensions_installed))
            }
            if (extensions.isEmpty()) {
                item {
                    com.gtarayici.browser.ui.designsystem.EmptyState(
                        stringResource(R.string.extensions_empty),
                        Modifier.heightIn(min = 280.dp),
                        icon = Icons.Rounded.Extension,
                    )
                }
            }
            if (extensions.isNotEmpty()) {
                item { SectionCard(extensions.map { extension -> { ExtensionRow(extension, controller) } }) }
                item { Spacer(Modifier.height(Spacing.xl)) }
            }
        }
    }
}

@Composable
private fun ExtensionRow(extension: WebExtension, controller: BrowserController) {
    val components = LocalContext.current.components
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val metadata = extension.getMetadata()
    // Menü satıra bağlı açılsın diye satır ve menü aynı kutuda; aksi halde menü listenin dibinde açılır.
    Box {
    ListRow(
        leading = { ExtensionActionIcon(remember(extension.id) { { size: Int -> extension.loadIcon(size) } }) },
        headline = { Text(extension.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supporting = {
            Text(
                listOfNotNull(
                    metadata?.version?.let { "v$it" },
                    stringResource(R.string.extension_replaced).takeIf { !extension.isEnabled() && extension.id in ExtensionManager.REPLACED },
                ).joinToString(" · ") + (metadata?.description?.let { "\n$it" } ?: ""),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            // Ayar satırlarındaki anahtarlarla aynı sağ boşluk.
            Switch(
                checked = extension.isEnabled(),
                onCheckedChange = { components.extensions.setEnabled(extension, it) },
                modifier = Modifier.padding(end = 12.dp),
            )
        },
        modifier = Modifier.clickable { menu = true },
    )
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        metadata?.optionsPageUrl?.takeIf { it.isNotBlank() }?.let { url ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.extension_settings)) },
                leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                onClick = {
                    menu = false
                    controller.loadUrl(url, inNewTab = true)
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.extension_private)) },
            leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
            trailingIcon = { Checkbox(checked = extension.isAllowedInPrivateBrowsing(), onCheckedChange = null) },
            onClick = {
                menu = false
                components.extensions.setAllowedInPrivate(extension, !extension.isAllowedInPrivateBrowsing())
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.extension_remove), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
            onClick = {
                menu = false
                confirmRemove = true
            },
        )
    }
    }
    // Kaldırma geri alınamaz (eklenti ve ayarları silinir): bu yüzden yalnızca burada onay istenir.
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            text = { Text(stringResource(R.string.extension_remove_confirm, extension.displayName())) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    components.extensions.uninstall(extension)
                }) { Text(stringResource(R.string.extension_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Eklenti kurulum izinleri, hata ve bilgi istemleri. */
@Composable
fun ExtensionPrompts() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val components = context.components
    val request by components.store.observe { it.webExtensionPromptRequest }
    val consume = { components.store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction) }

    when (val current = request) {
        null -> Unit
        is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> {
            if (components.extensions.isAutoApproved(current.extension.id)) return
            var allowPrivate by remember(current) { mutableStateOf(false) }
            val permissions = ExtensionPermissions.describe(current.permissions + current.origins)
            AlertDialog(
                onDismissRequest = {
                    current.onConfirm(PermissionPromptResponse(isPermissionsGranted = false))
                    consume()
                },
                title = { Text(stringResource(R.string.extension_install_title, current.extension.displayName())) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (permissions.isEmpty()) {
                            Text(stringResource(R.string.extension_no_permissions))
                        } else {
                            Text(stringResource(R.string.extension_permissions))
                            permissions.take(12).forEach { PermissionLine(it) }
                            if (permissions.size > 12) Text("• …", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp).toggleable(allowPrivate, role = Role.Checkbox) { allowPrivate = it },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = allowPrivate, onCheckedChange = null, modifier = Modifier.padding(14.dp))
                            Text(stringResource(R.string.extension_allow_private))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        current.onConfirm(PermissionPromptResponse(isPermissionsGranted = true, isPrivateModeGranted = allowPrivate))
                        consume()
                        components.extensions.refresh()
                    }) { Text(stringResource(R.string.extension_add)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        current.onConfirm(PermissionPromptResponse(isPermissionsGranted = false))
                        consume()
                    }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
        is WebExtensionPromptRequest.AfterInstallation.Permissions.Optional -> {
            AlertDialog(
                onDismissRequest = { current.onConfirm(false); consume() },
                title = { Text(current.extension.displayName()) },
                text = {
                    Column {
                        Text(stringResource(R.string.extension_permissions))
                        ExtensionPermissions.describe(current.permissions + current.origins).forEach { PermissionLine(it) }
                    }
                },
                confirmButton = { TextButton(onClick = { current.onConfirm(true); consume() }) { Text(stringResource(R.string.action_ok)) } },
                dismissButton = { TextButton(onClick = { current.onConfirm(false); consume() }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
        is WebExtensionPromptRequest.AfterInstallation.PostInstallation -> LaunchedEffect(current) {
            context.components.messenger.success(UiText.res(R.string.extension_installed, current.extension.displayName()))
            components.extensions.refresh()
            consume()
        }
        is WebExtensionPromptRequest.BeforeInstallation.InstallationFailed -> LaunchedEffect(current) {
            context.components.messenger.error(UiText.res(R.string.extension_install_failed))
            consume()
        }
        is WebExtensionPromptRequest.InstallationRequested -> LaunchedEffect(current) {
            components.extensions.install(current.url)
            consume()
        }
        else -> LaunchedEffect(current) { consume() }
    }
}

/** Eklenti simgesine (ör. uBlock Origin) dokununca açılan paneli alttan açılır sayfada gösterir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionPopupSheet() {
    val components = LocalContext.current.components
    val popup by components.store.observe { state ->
        state.extensions.values.firstOrNull { it.popupSession != null }?.let { it.id to it.popupSession }
    }
    val (extensionId, session) = popup ?: return
    session ?: return
    val close = { components.store.dispatch(WebExtensionAction.UpdatePopupSessionAction(extensionId, popupSession = null)) }
    ModalBottomSheet(
        onDismissRequest = { close() },
        sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState(),
    ) {
        PopupEngineView(session, Modifier.fillMaxWidth().height(520.dp).navigationBarsPadding())
    }
}

@Composable
private fun PopupEngineView(session: EngineSession, modifier: Modifier) {
    val components = LocalContext.current.components
    AndroidView(
        factory = { context ->
            components.engine.createView(context).also { it.render(session) }.asView()
        },
        onRelease = { view -> (view as? EngineView)?.release() },
        modifier = modifier,
    )
}

@Composable
private fun PermissionLine(line: ExtensionPermissions.Line) {
    val text = when (line) {
        is ExtensionPermissions.Line.Text -> stringResource(line.res)
        is ExtensionPermissions.Line.WithArg -> stringResource(line.res, line.arg)
        is ExtensionPermissions.Line.Raw -> line.text
    }
    Text("• $text", style = MaterialTheme.typography.bodySmall)
}

/** Menüde gösterilen eklenti düğmesi simgesi. */
@Composable
fun ExtensionActionIcon(loadIcon: (suspend (Int) -> android.graphics.Bitmap?)?) {
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(loadIcon) { bitmap = runCatching { loadIcon?.invoke(64)?.asImageBitmap() }.getOrNull() }
    val current = bitmap
    if (current != null) Image(current, null, modifier = Modifier.size(24.dp)) else Icon(Icons.Rounded.Extension, null)
}

/** Eklentinin bağlantısını ya da adını sorar. */
@Composable
private fun AddonLinkDialog(onDismiss: () -> Unit, onFind: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.extensions_from_link)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.addon_link_hint)) },
                keyboardOptions = com.gtarayici.browser.ui.designsystem.Keyboards.link.copy(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) onFind(text) }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onFind(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.addon_link_find)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * Masaüstü eklentisi kurulumunun pencereleri: indirilirken bekleme, kurmadan önce Android'de neyin çalışmayacağı,
 * hata. Kullanıcı "Kur" deyince motorun her zamanki izin penceresi ([ExtensionPrompts]) gelir.
 */
@Composable
fun DesktopAddonDialog() {
    val installer = LocalContext.current.components.desktopAddons
    val state by installer.state.collectAsState()
    when (val current = state) {
        DesktopAddonInstaller.State.Idle -> Unit
        is DesktopAddonInstaller.State.Working -> AlertDialog(
            onDismissRequest = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(current.text.resolve(LocalContext.current), modifier = Modifier.padding(start = 16.dp))
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { installer.dismiss() }) { Text(stringResource(R.string.action_cancel)) } },
        )
        is DesktopAddonInstaller.State.Failed -> AlertDialog(
            onDismissRequest = { installer.dismiss() },
            text = { Text(current.text.resolve(LocalContext.current)) },
            confirmButton = { TextButton(onClick = { installer.dismiss() }) { Text(stringResource(R.string.action_ok)) } },
        )
        is DesktopAddonInstaller.State.Review -> {
            val addon = current.addon
            val report = addon.report
            val required = report.limits.filterNot { it.optional }
            AlertDialog(
                onDismissRequest = { installer.dismiss() },
                title = { Text(listOfNotNull(addon.name, addon.version?.let { "v$it" }).joinToString(" ")) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            stringResource(
                                when (report.verdict) {
                                    AddonCompatibility.Verdict.MADE_FOR_ANDROID -> R.string.addon_verdict_android
                                    AddonCompatibility.Verdict.LIKELY_WORKS -> R.string.addon_verdict_likely
                                    AddonCompatibility.Verdict.PARTIAL -> R.string.addon_verdict_partial
                                    AddonCompatibility.Verdict.MAIN_UI_MISSING -> R.string.addon_verdict_main_ui
                                },
                            ),
                        )
                        val shown = if (report.verdict == AddonCompatibility.Verdict.PARTIAL ||
                            report.verdict == AddonCompatibility.Verdict.MAIN_UI_MISSING
                        ) report.limits else emptyList()
                        shown.forEach { limit ->
                            Text(
                                "• " + stringResource(limit.feature.label) +
                                    if (limit.optional) " " + stringResource(R.string.addon_optional) else "",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (shown.isNotEmpty()) {
                            Text(
                                stringResource(R.string.addon_limits_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        Text(
                            stringResource(R.string.addon_source, addon.source),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { installer.confirm() }) {
                        Text(stringResource(if (required.isEmpty()) R.string.addon_install else R.string.addon_install_anyway))
                    }
                },
                dismissButton = { TextButton(onClick = { installer.dismiss() }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
    }
}
