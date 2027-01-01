package com.gtarayici.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomInMap
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.ui.controller.PickerController
import com.gtarayici.browser.ui.controller.PickerState
import com.gtarayici.browser.ui.designsystem.FloatingBar

/** "Bölüm gizle" açıkken adres çubuğunun yerinde duran çubuk. */
@Composable
fun PickerBar(state: PickerState, picker: PickerController) = FloatingBar {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.picked) pluralStringResource(R.plurals.picker_count, state.count, state.count) else stringResource(if (picker.forWatch) R.string.watch_pick_title else R.string.picker_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                val warn = state.picked && state.big
                Text(
                    stringResource(
                        when {
                            !state.picked -> if (picker.forWatch) R.string.watch_pick_hint else R.string.picker_hint
                            warn && !picker.forWatch -> R.string.picker_big
                            state.unlock && !picker.forWatch -> R.string.picker_unlock
                            else -> R.string.picker_adjust
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (warn && !picker.forWatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = picker::stop) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
        }
        if (state.picked) {
            if (state.similar > 1) {
                FilterChip(
                    selected = state.similarOn,
                    onClick = { picker.similar(!state.similarOn) },
                    label = { Text(pluralStringResource(R.plurals.picker_similar, state.similar, state.similar)) },
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalIconButton(onClick = picker::shrink, enabled = state.canShrink) {
                    Icon(Icons.Rounded.ZoomInMap, stringResource(R.string.picker_shrink), Modifier.size(20.dp))
                }
                FilledTonalIconButton(onClick = picker::grow, enabled = state.canGrow) {
                    Icon(Icons.Rounded.ZoomOutMap, stringResource(R.string.picker_grow), Modifier.size(20.dp))
                }
                if (!picker.forWatch) FilledTonalIconButton(onClick = { picker.preview(!state.preview) }) {
                    Icon(
                        if (state.preview) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        stringResource(if (state.preview) R.string.picker_preview_end else R.string.picker_preview),
                        Modifier.size(20.dp),
                    )
                }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                Button(onClick = picker::save) { Text(stringResource(if (picker.forWatch) R.string.watch_pick_done else R.string.picker_save)) }
            }
        }
    }
}
