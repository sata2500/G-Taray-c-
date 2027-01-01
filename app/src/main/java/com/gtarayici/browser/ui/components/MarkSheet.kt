package com.gtarayici.browser.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.data.PageMark
import com.gtarayici.browser.marks.MarkColor
import com.gtarayici.browser.marks.MarkPages
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.launch

internal val MarkColor.label: Int
    get() = when (this) {
        MarkColor.YELLOW -> R.string.marks_color_yellow
        MarkColor.GREEN -> R.string.marks_color_green
        MarkColor.BLUE -> R.string.marks_color_blue
        MarkColor.PINK -> R.string.marks_color_pink
    }

/** Vurguya dokununca: alıntı, renk, not; kopyala, paylaş, sil. Kapatınca değişiklik kaydedilir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarkSheet() {
    val context = LocalContext.current
    val components = context.components
    val marks = components.pageMarks
    val mark = marks.opened.collectAsState().value ?: return
    var note by remember(mark.id) { mutableStateOf(mark.note) }
    var color by remember(mark.id) { mutableStateOf(MarkColor.of(mark.color)) }
    // Sayfa kapansa da kayıt yarıda kalmaz.
    val scope = components.applicationScope
    val close = {
        marks.open(null)
        val edited = mark.copy(note = note.trim(), color = color.id)
        if (edited != mark) scope.launch { marks.save(edited) }
        if (color.id != mark.color) components.settings.setMarkColor(color.id)
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberFullSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(horizontal = Spacing.xl).padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(stringResource(R.string.marks_edit), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            QuoteText(mark.quote, color, maxLines = 6)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                MarkColor.entries.forEach { option ->
                    val name = stringResource(option.label)
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) { color = option }
                            .semantics { contentDescription = name; selected = option == color },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(Color(option.argb))
                                .then(if (option == color) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) { if (option == color) Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(20.dp)) }
                    }
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(MAX_NOTE) },
                label = { Text(stringResource(R.string.marks_note)) },
                placeholder = { Text(stringResource(R.string.marks_note_hint)) },
                maxLines = 6,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(mark.title, mark.quote))
                    components.messenger.info(UiText.res(R.string.marks_copied))
                }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.action_copy)) }
                IconButton(onClick = { context.shareMarks(listOf(mark.copy(note = note.trim()))) }) { Icon(Icons.Rounded.Share, stringResource(R.string.action_share)) }
                IconButton(onClick = {
                    marks.open(null)
                    scope.launch { marks.delete(mark) }
                    components.messenger.undoable(UiText.res(R.string.marks_deleted), "vurgu-${mark.id}") { scope.launch { marks.save(mark) } }
                }) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                Button(onClick = close) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}

/** Alıntı, solunda vurgunun renginde bir çizgiyle. */
@Composable
internal fun QuoteText(quote: String, color: MarkColor, maxLines: Int) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.padding(end = Spacing.md).width(4.dp).fillMaxHeight().clip(CircleShape).background(Color(color.argb)))
        Text(quote, style = MaterialTheme.typography.bodyLarge, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

internal fun android.content.Context.shareMarks(marks: List<PageMark>) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, MarkPages.export(marks)), null))
}

private const val MAX_NOTE = 4_000
