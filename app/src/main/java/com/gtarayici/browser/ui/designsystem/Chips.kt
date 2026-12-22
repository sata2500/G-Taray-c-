package com.gtarayici.browser.ui.designsystem

import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

/**
 * Süzgeç/seçim çipi. Seçili olan ana renkle dolar; Material'ın varsayılanında açık temada seçili çip, çerçeveli
 * seçilmemişlerden daha silik kalıyordu. Seçilmemiş çip cam zeminde de okunur.
 */
@Composable
fun AppChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = AppShape.full,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = shape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = glassColors(GlassLevel.OverBackdrop).fill,
            labelColor = colors.onSurface,
            iconColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary,
            selectedLabelColor = colors.onPrimary,
            selectedLeadingIconColor = colors.onPrimary,
            selectedTrailingIconColor = colors.onPrimary,
        ),
        border = FilterChipDefaults.filterChipBorder(enabled = enabled, selected = selected, borderColor = colors.outlineVariant),
    )
}
