package com.gtarayici.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.tor.TorConfig
import com.gtarayici.browser.tor.TorPath
import com.gtarayici.browser.tor.TorStatus
import com.gtarayici.browser.ui.designsystem.Spacing

@Composable
private fun torStatusText(status: TorStatus): String = when (status) {
    TorStatus.Off -> stringResource(R.string.tor_connecting)
    is TorStatus.Connecting -> when {
        status.vpn -> stringResource(R.string.tor_waiting_vpn)
        status.bridge -> stringResource(R.string.tor_connecting_bridge, status.progress)
        else -> stringResource(R.string.tor_connecting_percent, status.progress)
    }
    is TorStatus.Connected -> stringResource(if (status.bridge) R.string.tor_connected_bridge else R.string.tor_connected)
    is TorStatus.Failed -> stringResource(if (status.noBridges) R.string.tor_no_bridges else R.string.tor_failed_short)
}

/** Gizli ana sayfadaki Tor satırı: açma kapama ve bağlantı durumu. */
@Composable
fun TorHomeRow(modifier: Modifier = Modifier) {
    val components = LocalContext.current.components
    val on by components.settings.torPrivate.collectAsState()
    val status by components.tor.status.collectAsState()
    Row(
        modifier.fillMaxWidth()
            .toggleable(value = on, role = Role.Switch) { components.tor.request(it) }
            .padding(Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Icon(Icons.Rounded.TravelExplore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.tor_title), style = MaterialTheme.typography.titleSmall)
            Text(
                if (on) torStatusText(status) else stringResource(R.string.tor_home_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

/**
 * Tor bağlanana kadar gizli sayfanın üstünü kaplar; sayfa bu sırada hiçbir istek göndermez. [cancellable]: ana sayfadan
 * yazılan adres bekliyor, geri tuşu ondan vazgeçirir.
 */
@Composable
fun TorWaiting(onCancel: () -> Unit, cancellable: Boolean, modifier: Modifier = Modifier) {
    androidx.activity.compose.BackHandler(enabled = cancellable, onBack = onCancel)
    val tor = LocalContext.current.components.tor
    val status by tor.status.collectAsState()
    val failed = status is TorStatus.Failed
    Box(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Rounded.TravelExplore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
            Text(
                torStatusText(status),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (!failed) {
                val progress = (status as? TorStatus.Connecting)?.progress ?: 0
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Text(
                stringResource(if (failed) R.string.tor_failed_text else R.string.tor_waiting_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (failed) Button(onClick = { tor.retry() }) { Text(stringResource(R.string.errpage_retry)) }
            TextButton(onClick = { onCancel(); tor.request(false) }) { Text(stringResource(R.string.tor_turn_off)) }
        }
    }
}

/** Açık gizli sekmeler varken Tor açılır ya da kapatılırsa onay sorar; aynı sayfa iki farklı adresten görünmesin. */
@Composable
fun TorSwitchDialog() {
    val tor = LocalContext.current.components.tor
    val asking by tor.asking.collectAsState()
    val on = asking ?: return
    AlertDialog(
        onDismissRequest = { tor.answer(false) },
        title = { Text(stringResource(if (on) R.string.tor_ask_on else R.string.tor_ask_off)) },
        text = { Text(stringResource(if (on) R.string.tor_ask_on_text else R.string.tor_ask_off_text)) },
        confirmButton = { TextButton(onClick = { tor.answer(true) }) { Text(stringResource(R.string.tor_ask_confirm)) } },
        dismissButton = { TextButton(onClick = { tor.answer(false) }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun torPathLabel(path: TorPath) = stringResource(
    when (path) {
        TorPath.AUTO -> R.string.tor_path_auto
        TorPath.SNOWFLAKE -> R.string.tor_path_snowflake
        TorPath.CUSTOM -> R.string.tor_path_custom
    },
)

/** Kullanıcının köprü satırları (bridges.torproject.org adresinden alınanlar). */
@Composable
fun TorBridgesDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    val count = remember(value) { TorConfig.bridges(value).size }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tor_path_custom)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text(stringResource(R.string.tor_bridges_text))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    minLines = 3,
                    maxLines = 6,
                    placeholder = { Text("obfs4 …") },
                    isError = value.isNotBlank() && count == 0,
                    supportingText = {
                        if (value.isNotBlank()) {
                            Text(
                                if (count == 0) stringResource(R.string.tor_bridges_none)
                                else androidx.compose.ui.res.pluralStringResource(R.plurals.tor_bridges_count, count, count),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = count > 0, onClick = { onSave(value) }) { Text(stringResource(R.string.profile_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
