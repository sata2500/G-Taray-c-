package com.gtarayici.browser.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.qr.QrScannerScreen
import com.gtarayici.browser.sync.SyncException
import com.gtarayici.browser.sync.SyncKey
import com.gtarayici.browser.sync.SyncLink
import com.gtarayici.browser.sync.SyncStatus
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.screens.PASSWORDS_LOCK_KEY
import kotlinx.coroutines.launch

/** Ayarlar → Yedek ve eşitleme satırları ve pencereleri. */
class SyncUi(
    val items: List<SettingItem>,
    /** Eşitlemenin tek satırlık durumu; kurulu değilse boş. */
    val status: String,
    val dialogs: @Composable () -> Unit,
)

private sealed interface SyncDialog {
    data object Choose : SyncDialog
    data class Setup(val join: Boolean, val server: String = "", val key: String = "") : SyncDialog
    data class Scan(val previous: Setup) : SyncDialog
    data class ShowKey(val link: SyncLink, val fresh: Boolean) : SyncDialog
    data object Disconnect : SyncDialog
}

@Composable
fun rememberSyncUi(): SyncUi {
    val context = LocalContext.current
    val components = context.components
    val sync = components.sync
    val messenger = components.messenger
    // Ekran kapansa da iş yarıda kalmaz (silme, içe aktarma, "Geri al").
    val scope = components.applicationScope
    val status by sync.status.collectAsState()
    val choices by sync.choices.collectAsState()
    var dialog by remember { mutableStateOf<SyncDialog?>(null) }
    val title = stringResource(R.string.sync_title)

    // Anahtar bütün parolaları açar: göstermeden önce kilit sorulur (parolalar ekranıyla aynı kilit).
    fun showKey() {
        val link = sync.link() ?: return
        val activity = context as? FragmentActivity
        if (activity == null) {
            dialog = SyncDialog.ShowKey(link, fresh = false)
            return
        }
        components.appLock.authenticate(activity, PASSWORDS_LOCK_KEY, title) { ok ->
            if (ok) dialog = SyncDialog.ShowKey(link, fresh = false) else messenger.error(UiText.res(R.string.sync_key_locked))
        }
    }

    val items = if (status is SyncStatus.Off) {
        listOf(
            SettingItem.Action(stringResource(R.string.sync_set_up), stringResource(R.string.sync_set_up_summary), Icons.Rounded.Sync) {
                dialog = SyncDialog.Choose
            },
        )
    } else {
        listOf(
            SettingItem.Action(stringResource(R.string.sync_now), statusText(status), Icons.Rounded.Sync) {
                scope.launch {
                    sync.syncNow().onFailure { error ->
                        (error as? SyncException)?.let { messenger.error(UiText.res(reasonText(it.reason))) }
                    }
                }
            },
            SettingItem.Toggle(stringResource(R.string.sync_bookmarks), null, Icons.Rounded.Bookmarks, choices.bookmarks) {
                sync.setChoices(choices.copy(bookmarks = it))
            },
            SettingItem.Toggle(stringResource(R.string.sync_passwords), stringResource(R.string.sync_passwords_summary), Icons.Rounded.Password, choices.passwords) {
                sync.setChoices(choices.copy(passwords = it))
            },
            SettingItem.Toggle(stringResource(R.string.sync_forms), null, Icons.Rounded.CreditCard, choices.forms) {
                sync.setChoices(choices.copy(forms = it))
            },
            SettingItem.Toggle(stringResource(R.string.sync_history), null, Icons.Rounded.History, choices.history) {
                sync.setChoices(choices.copy(history = it))
            },
            SettingItem.Action(stringResource(R.string.sync_add_device), stringResource(R.string.sync_add_device_summary), Icons.Rounded.QrCode2) {
                showKey()
            },
            SettingItem.Action(stringResource(R.string.sync_disconnect), stringResource(R.string.sync_disconnect_summary), Icons.Rounded.CloudOff) {
                dialog = SyncDialog.Disconnect
            },
        )
    }

    val dialogs: @Composable () -> Unit = {
        when (val d = dialog) {
            null -> Unit
            SyncDialog.Choose -> ChooseDialog(
                onNew = { dialog = SyncDialog.Setup(join = false, server = sync.suggestedServer) },
                onJoin = { dialog = SyncDialog.Setup(join = true, server = sync.suggestedServer) },
                onDismiss = { dialog = null },
            )
            is SyncDialog.Setup -> SetupDialog(
                initial = d,
                onScan = { current -> dialog = SyncDialog.Scan(current) },
                onCreate = { server, done ->
                    scope.launch {
                        sync.create(server)
                            .onSuccess { key -> dialog = SyncDialog.ShowKey(SyncLink(sync.server() ?: server, key), fresh = true) }
                            .onFailure { done(errorText(it)) }
                    }
                },
                onJoin = { server, key, done ->
                    scope.launch {
                        sync.join(server, key)
                            .onSuccess {
                                dialog = null
                                messenger.success(UiText.res(R.string.sync_joined))
                            }
                            .onFailure { done(errorText(it)) }
                    }
                },
                onDismiss = { dialog = null },
            )
            is SyncDialog.Scan -> Dialog(
                onDismissRequest = { dialog = d.previous },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Box(Modifier.fillMaxSize()) {
                    QrScannerScreen(
                        onOpen = {},
                        onSearch = {},
                        onBack = { dialog = d.previous },
                        onRawResult = { text ->
                            val link = SyncLink.parse(text)
                            if (link != null) {
                                dialog = d.previous.copy(server = link.server, key = link.key.text)
                            } else {
                                messenger.error(UiText.res(R.string.sync_qr_invalid))
                                dialog = d.previous
                            }
                        },
                    )
                }
            }
            is SyncDialog.ShowKey -> ShowKeyDialog(d.link, d.fresh) {
                dialog = null
                if (d.fresh) messenger.success(UiText.res(R.string.sync_started))
            }
            SyncDialog.Disconnect -> DisconnectDialog(
                onConfirm = { deleteRemote ->
                    scope.launch {
                        sync.disconnect(deleteRemote)
                            .onSuccess {
                                dialog = null
                                messenger.success(UiText.res(if (deleteRemote) R.string.sync_disconnected_deleted else R.string.sync_disconnected))
                            }
                            .onFailure {
                                dialog = null
                                messenger.error(UiText.res(errorText(it)))
                            }
                    }
                },
                onDismiss = { dialog = null },
            )
        }
    }
    return SyncUi(items, statusText(status), dialogs)
}

@Composable
private fun statusText(status: SyncStatus): String = when (status) {
    SyncStatus.Off -> ""
    SyncStatus.Running -> stringResource(R.string.sync_running)
    is SyncStatus.Ready -> status.lastSync?.let { stringResource(R.string.sync_last, relative(it)) } ?: stringResource(R.string.sync_never)
    is SyncStatus.Failed -> stringResource(R.string.sync_failed, stringResource(reasonText(status.reason)))
}

private fun relative(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private fun reasonText(reason: SyncException.Reason) = when (reason) {
    SyncException.Reason.NETWORK -> R.string.sync_err_network
    SyncException.Reason.NO_ACCOUNT -> R.string.sync_err_no_account
    SyncException.Reason.UNAUTHORIZED -> R.string.sync_err_unauthorized
    SyncException.Reason.FULL -> R.string.sync_err_full
    SyncException.Reason.SERVER -> R.string.sync_err_server
}

private fun errorText(error: Throwable): Int = when (error) {
    is SyncException -> reasonText(error.reason)
    is IllegalArgumentException -> R.string.sync_err_address
    else -> R.string.sync_err_server
}

@Composable
private fun ChooseDialog(onNew: () -> Unit, onJoin: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.sync_intro), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sync_new)) }
                OutlinedButton(onClick = onJoin, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sync_join)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SetupDialog(
    initial: SyncDialog.Setup,
    onScan: (SyncDialog.Setup) -> Unit,
    onCreate: (String, (Int) -> Unit) -> Unit,
    onJoin: (String, SyncKey, (Int) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var server by remember(initial) { mutableStateOf(initial.server) }
    var keyText by remember(initial) { mutableStateOf(initial.key) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(initial) { mutableStateOf<Int?>(null) }
    val serverOk = SyncLink.normalizeServer(server) != null
    val key = SyncKey.parse(keyText)
    val keyBad = keyText.count { it.isLetterOrDigit() } >= 28 && key == null
    val ready = serverOk && !busy && (!initial.join || key != null)
    val done: (Int) -> Unit = { busy = false; error = it }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(if (initial.join) R.string.sync_join else R.string.sync_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (initial.join) R.string.sync_join_help else R.string.sync_new_help),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (initial.join) {
                    OutlinedButton(onClick = { onScan(initial.copy(server = server, key = keyText)) }, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                        Icon(Icons.Rounded.QrCodeScanner, null)
                        Text(stringResource(R.string.sync_scan), Modifier.padding(start = 8.dp))
                    }
                }
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it; error = null },
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.sync_server)) },
                    placeholder = { Text("https://gtarayici-sync.….workers.dev") },
                    isError = server.isNotBlank() && !serverOk,
                    supportingText = { Text(stringResource(R.string.sync_server_help)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (initial.join) {
                    OutlinedTextField(
                        value = keyText,
                        onValueChange = { keyText = it.uppercase(); error = null },
                        singleLine = true,
                        enabled = !busy,
                        label = { Text(stringResource(R.string.sync_key)) },
                        placeholder = { Text("XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX") },
                        isError = keyBad,
                        supportingText = { if (keyBad) Text(stringResource(R.string.sync_key_invalid)) },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.sync_connecting), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ready,
                onClick = {
                    busy = true
                    error = null
                    if (initial.join) onJoin(server, key!!, done) else onCreate(server, done)
                },
            ) { Text(stringResource(if (initial.join) R.string.sync_join_action else R.string.sync_new_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ShowKeyDialog(link: SyncLink, fresh: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val qr = remember(link) { qrBitmap(link.encode(), 512) }
    AlertDialog(
        onDismissRequest = { if (!fresh) onDismiss() },
        title = { Text(stringResource(if (fresh) R.string.sync_key_title_new else R.string.sync_add_device)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.sync_key_help), style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp)) {
                    Image(qr.asImageBitmap(), stringResource(R.string.sync_qr_description), Modifier.size(220.dp), filterQuality = FilterQuality.None)
                }
                Text(link.key.text, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace))
                Text(link.server, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.sync_key_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(if (fresh) R.string.sync_key_saved else R.string.action_close)) } },
        dismissButton = {
            TextButton(onClick = {
                val clip = ClipData.newPlainText(resources.getString(R.string.sync_key), link.key.text)
                // Android 13+: panoda gizli olarak işaretlenir, önizlemede görünmez.
                clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                context.components.messenger.copied(UiText.res(R.string.sync_key_copied))
            }) { Text(stringResource(R.string.sync_copy_key)) }
        },
    )
}

@Composable
private fun DisconnectDialog(onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var deleteRemote by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.sync_disconnect)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sync_disconnect_help), style = MaterialTheme.typography.bodyMedium)
                Row(
                    Modifier.fillMaxWidth().toggleable(deleteRemote, enabled = !busy, role = Role.Checkbox) { deleteRemote = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = deleteRemote, onCheckedChange = null, modifier = Modifier.padding(14.dp), enabled = !busy)
                    Text(stringResource(R.string.sync_delete_remote))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { busy = true; onConfirm(deleteRemote) }, enabled = !busy) {
                Text(stringResource(R.string.sync_disconnect_action), color = if (deleteRemote) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun qrBitmap(text: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
