package com.gtarayici.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.gtarayici.browser.R
import com.gtarayici.browser.ui.controller.WatchController
import com.gtarayici.browser.ui.controller.WatchDraft
import com.gtarayici.browser.ui.designsystem.ChoiceRow
import com.gtarayici.browser.ui.designsystem.LoadingState
import com.gtarayici.browser.ui.designsystem.SegmentedChoice
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.watch.WatchMode

/** "Sayfayı izle": neyin, ne sıklıkla izleneceği. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchSheet(draft: WatchDraft, controller: WatchController, onList: () -> Unit) {
    ModalBottomSheet(onDismissRequest = controller::close, sheetState = rememberFullSheetState()) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg)) {
            Column(Modifier.padding(horizontal = Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.watch_tile), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Text(draft.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.watch_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                draft.loading -> LoadingState(stringResource(R.string.watch_loading))
                draft.failed -> Text(
                    stringResource(R.string.watch_failed),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(Spacing.lg),
                )
                else -> Options(draft, controller)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { controller.close(); onList() }) { Text(stringResource(R.string.watch_see_list)) }
                if (!draft.loading && !draft.failed) {
                    Button(onClick = controller::save, enabled = draft.mode != WatchMode.PART || draft.part != null) { Text(stringResource(R.string.watch_start)) }
                }
            }
        }
    }
}

@Composable
private fun Options(draft: WatchDraft, controller: WatchController) {
    Column {
        if (draft.price != null) {
            ChoiceRow(
                stringResource(R.string.watch_mode_price), draft.mode == WatchMode.PRICE,
                summary = stringResource(R.string.watch_mode_price_now, draft.price.text),
            ) { controller.edit { it.copy(mode = WatchMode.PRICE) } }
        }
        ChoiceRow(
            stringResource(R.string.watch_mode_part), draft.mode == WatchMode.PART,
            summary = draft.part?.text?.replace('\n', ' ')?.take(120)
                ?: stringResource(if (draft.partMissing) R.string.watch_mode_part_missing else R.string.watch_mode_part_hint),
        ) { controller.pickPart() }
        ChoiceRow(stringResource(R.string.watch_mode_page), draft.mode == WatchMode.PAGE, summary = stringResource(R.string.watch_mode_page_hint)) {
            controller.edit { it.copy(mode = WatchMode.PAGE) }
        }
        if (draft.mode == WatchMode.PRICE) {
            SwitchRow(stringResource(R.string.watch_only_drop), checked = draft.onlyDrop) { on -> controller.edit { it.copy(onlyDrop = on) } }
        }
        Text(
            stringResource(R.string.watch_every),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = Spacing.lg, top = Spacing.md, bottom = Spacing.sm),
        )
        SegmentedChoice(
            listOf(1 to stringResource(R.string.watch_every_1), 6 to stringResource(R.string.watch_every_6), 24 to stringResource(R.string.watch_every_24)),
            draft.hours,
            Modifier.padding(horizontal = Spacing.lg),
        ) { hours -> controller.edit { it.copy(hours = hours) } }
    }
}
