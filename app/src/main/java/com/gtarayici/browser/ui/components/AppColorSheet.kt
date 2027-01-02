package com.gtarayici.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.ColorPicker
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.theme.AppColor

/** Arayüz rengi: telefonun renkleri, hazır renkler ya da renk çemberinden seçim. Seçim anında bütün uygulamaya uygulanır. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppColorSheet(onDismiss: () -> Unit) {
    val settings = LocalContext.current.components.settings
    val seed = AppColor.seed
    var hue by remember { mutableFloatStateOf(AppColor.hueOf(if (seed == AppColor.PHONE) AppColor.PRESETS.first() else seed)) }
    val choose = { color: Int ->
        settings.setAppColor(color)
        if (color != AppColor.PHONE) hue = AppColor.hueOf(color)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(stringResource(R.string.color_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
            SwitchRow(stringResource(R.string.color_phone), stringResource(R.string.color_phone_note), seed == AppColor.PHONE, Icons.Rounded.PhoneAndroid) { on ->
                choose(if (on) AppColor.PHONE else AppColor.PRESETS.first())
            }
            ColorPicker(
                AppColor.PRESETS.map(::Color),
                AppColor.PRESETS.indexOf(seed),
                { choose(AppColor.PRESETS[it]) },
                Modifier.fillMaxWidth().padding(horizontal = Spacing.lg).selectableGroup(),
            )
            Column(Modifier.padding(horizontal = Spacing.xl)) {
                Text(stringResource(R.string.color_custom), style = MaterialTheme.typography.titleSmall)
                val label = stringResource(R.string.color_custom)
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(RAINBOW))
                    Slider(
                        value = hue,
                        onValueChange = { hue = it; AppColor.seed = AppColor.fromHue(it) },
                        onValueChangeFinished = { settings.setAppColor(AppColor.fromHue(hue)) },
                        valueRange = 0f..360f,
                        colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent, thumbColor = MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                }
            }
            Row(Modifier.padding(horizontal = Spacing.xl), horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onDismiss) { Text(stringResource(R.string.menu_edit_done)) }
                if (seed != AppColor.PHONE) FilledTonalButton(onClick = { choose(AppColor.PHONE) }) { Text(stringResource(R.string.color_reset)) }
            }
        }
    }
}

private val RAINBOW by lazy { Brush.horizontalGradient((0..360 step 30).map { Color(AppColor.fromHue(it.toFloat())) }) }
