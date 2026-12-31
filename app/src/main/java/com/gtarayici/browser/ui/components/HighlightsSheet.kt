package com.gtarayici.browser.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.reading.Article
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** Yazının öne çıkan cümleleri; altında kopyala, paylaş ve yazının tamamını dinle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightsSheet(article: Article, sentences: List<String>, onCopy: (String) -> Unit, onListen: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.xl).padding(bottom = Spacing.xl)) {
            Text(stringResource(R.string.highlights_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(
                pluralStringResource(R.plurals.highlights_note, article.minutes, article.minutes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            SelectionContainer(Modifier.weight(1f, fill = false).padding(vertical = Spacing.md)) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    sentences.forEach { sentence ->
                        Row {
                            Box(Modifier.padding(top = 9.dp, end = Spacing.md).size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Text(sentence, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            val text = sentences.joinToString("\n") { "• $it" }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Button(onClick = onListen) { ButtonLabel(Icons.Rounded.RecordVoiceOver, stringResource(R.string.highlights_listen)) }
                FilledTonalButton(onClick = { onCopy(text) }) { ButtonLabel(Icons.Rounded.ContentCopy, stringResource(R.string.action_copy)) }
                FilledTonalButton(onClick = {
                    val body = "${article.title}\n\n$text\n\n${article.url}"
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), null))
                }) { ButtonLabel(Icons.Rounded.Share, stringResource(R.string.action_share)) }
            }
        }
    }
}
