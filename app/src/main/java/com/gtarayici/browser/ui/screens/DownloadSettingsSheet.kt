package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.downloads.manager.CONNECTION_CHOICES
import com.gtarayici.browser.downloads.manager.DownloadCategories
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** İndirilenler → dişli: kategoriler, yalnızca Wi-Fi, kendiliğinden sürdürme ve bağlantı sayısı. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSettingsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.components.downloadPrefs
    val categorize by prefs.categorize.collectAsState()
    val wifiOnly by prefs.wifiOnly.collectAsState()
    val autoResume by prefs.autoResume.collectAsState()
    val connections by prefs.connections.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.dlx_settings),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            ToggleRow(Icons.Rounded.Category, R.string.dlx_categorize, R.string.dlx_categorize_summary, categorize, prefs::setCategorize)
            ToggleRow(Icons.Rounded.Wifi, R.string.dlx_wifi_only, R.string.dlx_wifi_only_summary, wifiOnly, prefs::setWifiOnly)
            ToggleRow(Icons.Rounded.Replay, R.string.dlx_auto_resume, R.string.dlx_auto_resume_summary, autoResume, prefs::setAutoResume)
            ListRow(
                leading = { Icon(Icons.Rounded.Hub, null) },
                headline = { Text(stringResource(R.string.dlx_connections)) },
                supporting = {
                    Column {
                        Text(stringResource(R.string.dlx_connections_summary))
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CONNECTION_CHOICES.forEach { n ->
                                FilterChip(selected = connections == n, onClick = { prefs.setConnections(n) }, label = { Text(n.toString()) })
                            }
                        }
                    }
                },
            )
            // Dosyaların nereye kaydedildiği: "İndirilenler/G-Tarayıcı/Videolar…".
            val where = if (categorize) {
                "${stringResource(R.string.dlx_folder_root)}/${DownloadCategories.ROOT}/…"
            } else {
                stringResource(R.string.dlx_folder_root)
            }
            ListRow(
                leading = { Icon(Icons.Rounded.Folder, null) },
                headline = { Text(stringResource(R.string.dlx_folder_info, where)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: Int,
    summary: Int,
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        leading = { Icon(icon, null) },
        headline = { Text(stringResource(title)) },
        supporting = { Text(stringResource(summary)) },
        trailing = { Switch(checked = on, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!on) },
    )
}
