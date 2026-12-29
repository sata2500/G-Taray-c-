package com.gtarayici.browser.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import kotlin.math.roundToInt

/** Tek seçimli satır: işaret, başlık ve seçimin ne getirdiğini söyleyen kısa açıklama. */
@Composable
fun ChoiceRow(title: String, selected: Boolean, modifier: Modifier = Modifier, summary: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.tile)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, fontWeight = if (selected) FontWeight.SemiBold else null)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

/** Uzun seçim listeleri için alttan açılan sayfa; dokunulan seçenek hemen uygulanır. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceSheet(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    /** Başlığın altındaki açıklama. */
    note: String? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.xl).semantics { heading() },
            )
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.xs),
                )
            }
            Column(Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm).selectableGroup()) {
                options.forEach { (value, label) -> ChoiceRow(label, value == selected, Modifier.clip(AppShape.md)) { onSelect(value) } }
            }
        }
    }
}

/**
 * İki üç kısa seçenek, hepsi görünür: pencere açmadan tek dokunuşla değişir. Büyük yazıda yan yana sığmayacağı için
 * alt alta dizilir.
 */
@Composable
fun <T> SegmentedChoice(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val group = modifier
        .fillMaxWidth()
        .clip(AppShape.md)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .padding(Spacing.xs)
        .selectableGroup()
    val gap = Arrangement.spacedBy(Spacing.xs)
    if (LocalDensity.current.fontScale > STACK_FONT_SCALE) {
        Column(group, verticalArrangement = gap) {
            options.forEach { (value, label) -> Segment(label, value == selected, Modifier.fillMaxWidth()) { onSelect(value) } }
        }
    } else {
        Row(group, horizontalArrangement = gap) {
            options.forEach { (value, label) -> Segment(label, value == selected, Modifier.weight(1f)) { onSelect(value) } }
        }
    }
}

private const val STACK_FONT_SCALE = 1.3f

@Composable
private fun Segment(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(AppShape.sm)
            .background(if (selected) colors.primary else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = Size.touchTarget)
            .padding(horizontal = Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        )
    }
}

/** Başlığın altında seçenekleri açıkça gösteren ayar satırı. */
@Composable
fun <T> SegmentedRow(title: String, summary: String?, icon: ImageVector, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        InfoRow(title, summary, icon)
        SegmentedChoice(options, selected, Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg), onSelect)
    }
}

/** Basamaklı kaydırıcı: değer sürüklerken görünür, [below] ile örneği gösterilir; parmak kalkınca uygulanır. */
@Composable
fun StepsRow(title: String, icon: ImageVector, labels: List<String>, index: Int, onIndex: (Int) -> Unit, below: @Composable (Int) -> Unit = {}) {
    var shown by remember(index) { mutableIntStateOf(index) }
    Column {
        InfoRow(title, labels[shown], icon)
        Column(Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg)) {
            Slider(
                value = shown.toFloat(),
                onValueChange = { shown = it.roundToInt() },
                onValueChangeFinished = { onIndex(shown) },
                valueRange = 0f..labels.lastIndex.toFloat(),
                steps = (labels.size - 2).coerceAtLeast(0),
                modifier = Modifier.semantics {
                    contentDescription = title
                    stateDescription = labels[shown]
                },
            )
            below(shown)
        }
    }
}

@Preview(name = "Seçimler", showBackground = true)
@Preview(name = "Seçimler – büyük yazı", showBackground = true, fontScale = 2f)
@Composable
private fun ChoicesPreview() {
    GTarayiciTheme(mode = ThemeMode.SYSTEM) {
        Column(Modifier.padding(Spacing.lg).heightIn(max = 600.dp)) {
            SegmentedChoice(listOf(0 to "Sistem", 1 to "Açık", 2 to "Koyu"), 1) {}
            ChoiceRow("Dengeli", true, summary = "Günlük kullanım için. Siteler bozulmaz.") {}
        }
    }
}
