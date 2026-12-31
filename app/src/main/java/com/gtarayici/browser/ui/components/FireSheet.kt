package com.gtarayici.browser.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.data.WipePlan
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/**
 * Tek dokunuşla temizlik: ne silineceği ve ne kalacağı aynı yerde yazar. Korunan siteler ve "kapanınca sil" ayarı da
 * burada durur; ayarlardaki "Tarama verilerini temizle" de bunu açar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FireSheet(currentUrl: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val components = LocalContext.current.components
    val wiper = components.wiper
    val protected by wiper.protected.collectAsState()
    val onExit by components.settings.wipeOnExit.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(64.dp).background(colors.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.LocalFireDepartment, null, tint = colors.onErrorContainer, modifier = Modifier.size(34.dp))
            }
            Text(
                stringResource(R.string.fire_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.md).semantics { heading() },
            )
            Text(
                stringResource(R.string.fire_text),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.xs, bottom = Spacing.md),
            )
            SectionCard(
                listOf(
                    {
                        NavRow(
                            stringResource(R.string.fire_protected),
                            if (protected.isEmpty()) stringResource(R.string.fire_protected_none) else pluralStringResource(R.plurals.fire_protected_count, protected.size, protected.size),
                            Icons.Rounded.Shield,
                            showChevron = !editing,
                        ) { editing = !editing }
                    },
                    {
                        SwitchRow(stringResource(R.string.fire_on_exit), stringResource(R.string.fire_on_exit_summary), onExit, Icons.Rounded.Timer) {
                            components.settings.setWipeOnExit(it)
                        }
                    },
                ),
            )
            AnimatedVisibility(editing) { ProtectedSites(protected, currentUrl) { wiper.setProtected(it) } }
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                modifier = Modifier.fillMaxWidth().padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.lg).height(52.dp),
            ) { Text(stringResource(R.string.fire_confirm)) }
            TextButton(onClick = onDismiss, modifier = Modifier.padding(top = Spacing.xs)) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

/** Korunan sitelerin listesi: açık sayfanın sitesi tek dokunuşla, ötekiler yazılarak eklenir. */
@Composable
private fun ProtectedSites(sites: Set<String>, currentUrl: String?, onChange: (Set<String>) -> Unit) {
    var input by remember { mutableStateOf("") }
    val typed = WipePlan.protect(input)
    val here = currentUrl?.takeIf { it.startsWith("http") }?.let(WipePlan::protect)?.takeIf { it !in sites }
    val add = { typed?.let { onChange(sites + it); input = "" }; Unit }
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            sites.sorted().forEach { site ->
                InputChip(
                    selected = true,
                    onClick = { onChange(sites - site) },
                    label = { Text(site) },
                    trailingIcon = { Icon(Icons.Rounded.Close, stringResource(R.string.fire_protected_remove), Modifier.size(18.dp)) },
                )
            }
            if (here != null) {
                InputChip(
                    selected = false,
                    onClick = { onChange(sites + here) },
                    label = { Text(here) },
                    leadingIcon = { Icon(Icons.Rounded.Add, stringResource(R.string.fire_protected_add), Modifier.size(18.dp)) },
                )
            }
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.fire_protected_hint)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            trailingIcon = {
                IconButton(onClick = add, enabled = typed != null) { Icon(Icons.Rounded.Add, stringResource(R.string.fire_protected_add)) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
