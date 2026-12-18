package com.gtarayici.browser.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.feedback.UiText
import mozilla.components.browser.state.selector.findTab

/**
 * "Oynatıcıdan kaydet" kartı: sitenin kendi oynatıcısının aldığı görüntüyü kaydeder. Sayfada parça parça akan bir video
 * yoksa (henüz oynatılmadıysa) görünmez; kayıt sürüyorsa "Kaydı durdur" olur.
 */
@Composable
fun RecordFromPlayerCard(tabId: String, onStarted: () -> Unit) {
    val components = LocalContext.current.components
    val tab = components.store.state.findTab(tabId)
    val recorder = components.playerRecorder
    val recording = recorder.isRecording(tab)
    if (!recording && !recorder.canRecord(tab)) return
    Surface(
        onClick = {
            val current = components.store.state.findTab(tabId) ?: return@Surface
            if (recording) {
                recorder.stop(current)
            } else if (recorder.start(current)) {
                components.messenger.success(UiText.res(R.string.rec_started))
            } else {
                components.messenger.warning(UiText.res(R.string.rec_unavailable))
            }
            onStarted()
        },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    stringResource(if (recording) R.string.rec_stop else R.string.rec_action),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (!recording) {
                    Text(
                        stringResource(R.string.rec_action_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
    }
}
