package com.gtarayici.browser.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.ocr.ImageTextState
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** Resimdeki yazı: seçilebilir metin, altında kopyala, çevir, ara, paylaş. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageTextSheet(state: ImageTextState, onCopy: (String) -> Unit, onTranslate: (String) -> Unit, onSearch: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.xl).padding(bottom = Spacing.xl)) {
            Text(stringResource(R.string.image_text_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            when (state) {
                ImageTextState.Working -> Row(Modifier.padding(vertical = Spacing.xl), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(stringResource(R.string.image_text_working), Modifier.padding(start = Spacing.lg), style = MaterialTheme.typography.bodyLarge)
                }
                ImageTextState.Empty -> Text(stringResource(R.string.image_text_empty), Modifier.padding(vertical = Spacing.lg), style = MaterialTheme.typography.bodyLarge)
                ImageTextState.Failed -> Text(stringResource(R.string.image_text_failed), Modifier.padding(vertical = Spacing.lg), style = MaterialTheme.typography.bodyLarge)
                is ImageTextState.Done -> {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.md).clip(AppShape.lg).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .heightIn(max = 340.dp).verticalScroll(rememberScrollState()).padding(Spacing.lg),
                    ) {
                        SelectionContainer { Text(state.text, style = MaterialTheme.typography.bodyLarge) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Button(onClick = { onCopy(state.text) }) { ButtonLabel(Icons.Rounded.ContentCopy, stringResource(R.string.action_copy)) }
                        FilledTonalButton(onClick = { onTranslate(state.text) }) { ButtonLabel(Icons.Rounded.Translate, stringResource(R.string.translate_action)) }
                        FilledTonalButton(onClick = { onSearch(state.text) }) { ButtonLabel(Icons.Rounded.Search, stringResource(R.string.image_text_search)) }
                        FilledTonalButton(onClick = {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, state.text), null))
                        }) { ButtonLabel(Icons.Rounded.Share, stringResource(R.string.action_share)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ButtonLabel(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(18.dp))
    Text(text, Modifier.padding(start = Spacing.sm))
}
