package com.gtarayici.browser.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.passkeys.Passkey
import com.gtarayici.browser.passkeys.PasskeyService
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.launch

/** Geçiş anahtarları: telefon ayarında açma, kayıtlı anahtarlar ve silme. Diğer uygulamalara verme Android 14 ister. */
@Composable
internal fun PasskeyRow() {
    val context = LocalContext.current
    val profile by context.components.profiles.active.collectAsState()
    val keys by remember(profile.id) { context.components.forms.passkeys(profile.id) }.collectAsState(emptyList())
    val pages by context.components.settings.pagePasskeys.collectAsState()
    var open by remember { mutableStateOf(false) }
    var on by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        on = passkeysEnabled(context)
        onPauseOrDispose { }
    }
    val state = when {
        !pages -> stringResource(R.string.passkey_off)
        keys.isEmpty() -> stringResource(R.string.passkey_none)
        else -> pluralStringResource(R.plurals.passkey_count, keys.size, keys.size)
    }
    NavRow(stringResource(R.string.passkey_title), state, Icons.Rounded.Fingerprint) { open = true }
    if (open) PasskeySheet(keys, on, pages) { open = false }
}

private fun passkeysEnabled(context: android.content.Context): Boolean = Build.VERSION.SDK_INT >= 34 && runCatching {
    context.getSystemService(android.credentials.CredentialManager::class.java)
        ?.isEnabledCredentialProviderService(android.content.ComponentName(context, PasskeyService::class.java)) == true
}.getOrDefault(false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasskeySheet(keys: List<Passkey>, on: Boolean, pages: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<Passkey?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.passkey_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
            Text(
                stringResource(R.string.passkey_about),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
            )
            com.gtarayici.browser.ui.designsystem.SwitchRow(stringResource(R.string.passkey_page_switch), stringResource(R.string.passkey_page_switch_summary), pages, Icons.Rounded.Fingerprint) {
                context.components.settings.setPagePasskeys(it)
            }
            if (!on && Build.VERSION.SDK_INT >= 34) {
                Text(
                    stringResource(R.string.passkey_about_off),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
                )
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        runCatching { CredentialManager.create(context).createSettingsPendingIntent().send() }
                            .onFailure { context.components.messenger.info(UiText.res(R.string.phonefill_unavailable)) }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.sm),
                ) { Text(stringResource(R.string.passkey_enable)) }
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(keys, key = { it.guid }) { key ->
                    ListRow(
                        headline = { Text(key.rpId, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leading = { Icon(Icons.Rounded.Key, null) },
                        trailing = { IconButton(onClick = { deleting = key }) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) } },
                    )
                }
            }
        }
    }
    deleting?.let { key ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.passkey_delete_title)) },
            text = { Text(stringResource(R.string.passkey_delete_text, key.rpId)) },
            confirmButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
            dismissButton = {
                TextButton(onClick = { deleting = null; scope.launch { context.components.forms.delete(key.guid) } }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}
