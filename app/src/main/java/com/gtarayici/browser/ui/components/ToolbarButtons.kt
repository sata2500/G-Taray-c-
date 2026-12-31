package com.gtarayici.browser.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.settings.ToolbarButton
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

val ToolbarButton.icon: ImageVector
    get() = when (this) {
        ToolbarButton.NONE -> Icons.Rounded.Block
        ToolbarButton.RELOAD -> Icons.Rounded.Refresh
        ToolbarButton.HOME -> Icons.Rounded.Home
        ToolbarButton.NEW_TAB -> Icons.Rounded.Add
        ToolbarButton.SHARE -> Icons.Rounded.Share
        ToolbarButton.BOOKMARK -> Icons.Rounded.StarBorder
        ToolbarButton.SAVE_PAGE -> Icons.Rounded.OfflinePin
        ToolbarButton.READ_ALOUD -> Icons.Rounded.RecordVoiceOver
        ToolbarButton.FIRE -> Icons.Rounded.LocalFireDepartment
    }

val ToolbarButton.label: Int
    get() = when (this) {
        ToolbarButton.NONE -> R.string.toolbar_button_none
        ToolbarButton.RELOAD -> R.string.action_reload
        ToolbarButton.HOME -> R.string.toolbar_button_home
        ToolbarButton.NEW_TAB -> R.string.menu_new_tab
        ToolbarButton.SHARE -> R.string.action_share
        ToolbarButton.BOOKMARK -> R.string.toolbar_button_bookmark
        ToolbarButton.SAVE_PAGE -> R.string.menu_tile_save_page
        ToolbarButton.READ_ALOUD -> R.string.menu_tile_read_aloud
        ToolbarButton.FIRE -> R.string.menu_tile_fire
    }

/** Adres çubuğundaki düğmeyi seçme: üstte çubuğun kendisi, seçim değiştikçe anında değişir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolbarButtonSheet(selected: ToolbarButton, onSelect: (ToolbarButton) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().padding(bottom = Spacing.lg)) {
            Text(
                stringResource(R.string.toolbar_button),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.xl).semantics { heading() },
            )
            Box(Modifier.padding(vertical = Spacing.sm).clearAndSetSemantics {}) {
                BottomToolbar(
                    state = ToolbarState(
                        displayUrl = "ornek.com", loading = false, progress = 100, secure = true, tabCount = 3, private = false,
                        canGoBack = true, pageUrl = "", button = selected,
                    ),
                    onUrlClick = {}, onReloadOrStop = {}, onTabsClick = {}, onMenuClick = {},
                )
                // Önizleme: dokunuşlar çubuğa gitmez.
                Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null) {})
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.sm).selectableGroup()) {
                ToolbarButton.entries.forEach { button ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(AppShape.md)
                            .selectable(selected = button == selected, role = Role.RadioButton) { onSelect(button) }
                            .heightIn(min = 52.dp)
                            .padding(horizontal = Spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(button.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Text(stringResource(button.label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(horizontal = Spacing.lg))
                        RadioButton(selected = button == selected, onClick = null)
                    }
                }
            }
        }
    }
}
