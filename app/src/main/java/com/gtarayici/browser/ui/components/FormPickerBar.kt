package com.gtarayici.browser.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.FormMapping
import com.gtarayici.browser.autofill.PendingForm
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.FloatingBar
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText
import mozilla.components.concept.storage.Address
import mozilla.components.concept.storage.CreditCardEntry
import mozilla.components.feature.prompts.concept.AutocompletePrompt
import mozilla.components.feature.prompts.concept.SelectablePromptView
import mozilla.components.feature.prompts.concept.ToggleablePrompt

/** Adres ya da kart alanına dokununca kayıtları gösteren çubuğun durumu (motorun seçme isteği). */
class FormPickerState<T>(private val guidOf: (T) -> String?) : AutocompletePrompt<T> {
    var options by mutableStateOf(emptyList<T>())
        private set
    var visible by mutableStateOf(false)
        private set

    /** Seçilen kaydın kimliği; kilit açılınca "kullanıldı" diye işaretlenir. */
    var chosen: String? = null
        private set

    override var selectablePromptListener: SelectablePromptView.Listener<T>? = null
    override var toggleablePromptListener: ToggleablePrompt.Listener? = null
    override val isPromptDisplayed: Boolean get() = visible

    override fun populate(options: List<T>) {
        this.options = options
    }

    override fun showPrompt() {
        visible = true
        toggleablePromptListener?.onShown()
    }

    override fun hidePrompt() {
        visible = false
        options = emptyList()
        toggleablePromptListener?.onHidden()
    }

    fun select(option: T) {
        chosen = guidOf(option)
        selectablePromptListener?.onOptionSelect(option)
    }
}

@Composable
fun AddressPickerBar(state: FormPickerState<Address>) = PickerList(state, R.string.forms_pick_address, Icons.Rounded.Home) {
    val address = FormMapping.address(it)
    address.name.ifBlank { address.email } to address.summary
}

@Composable
fun CardPickerBar(state: FormPickerState<CreditCardEntry>) = PickerList(state, R.string.forms_pick_card, Icons.Rounded.CreditCard) {
    val card = FormMapping.card(it)
    val label = stringResource(R.string.forms_card_label)
    "${card?.network?.ifEmpty { label } ?: label} ${card?.masked.orEmpty()}" to listOf(card?.holder.orEmpty(), card?.expiry.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
}

@Composable
private fun <T> PickerList(state: FormPickerState<T>, title: Int, icon: ImageVector, texts: @Composable (T) -> Pair<String, String>) {
    AnimatedVisibility(visible = state.visible && state.options.isNotEmpty()) {
        FloatingBar {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { state.selectablePromptListener?.onManageOptions() }) { Text(stringResource(R.string.forms_manage)) }
                IconButton(onClick = { state.hidePrompt() }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
            }
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                state.options.forEach { option ->
                    val (headline, supporting) = texts(option)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().clickable { state.select(option) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.padding(start = 16.dp).weight(1f)) {
                            Text(headline, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (supporting.isNotBlank()) {
                                Text(
                                    supporting,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Form gönderilince "Adres / kart kaydedilsin mi?" sorusu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveFormSheet() {
    val components = LocalContext.current.components
    val prompts = components.formSavePrompts
    val pending = prompts.pending.collectAsState().value ?: return
    ModalBottomSheet(onDismissRequest = { prompts.dismiss() }, sheetState = rememberFullSheetState()) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg)) {
            val title = when (pending) {
                is PendingForm.Address -> R.string.forms_save_address
                is PendingForm.Card -> if (pending.card.guid.isEmpty()) R.string.forms_save_card else R.string.forms_update_card
            }
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.xl).semantics { heading() },
            )
            when (pending) {
                is PendingForm.Card -> ListRow(
                    leading = { Icon(Icons.Rounded.CreditCard, null) },
                    headline = { Text("${pending.card.network.ifEmpty { stringResource(R.string.forms_card_label) }} ${pending.card.masked}") },
                    supporting = { Text(listOf(pending.card.holder, pending.card.expiry).filter(String::isNotBlank).joinToString(" · ")) },
                )
                is PendingForm.Address -> ListRow(
                    leading = { Icon(Icons.Rounded.Home, null) },
                    headline = { Text(pending.address.name) },
                    supporting = { Text(pending.address.summary) },
                )
            }
            Text(
                stringResource(if (pending is PendingForm.Card) R.string.forms_save_note_card else R.string.forms_save_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
            )
            Row(Modifier.align(Alignment.End).padding(horizontal = Spacing.xl), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { prompts.dismiss() }) { Text(stringResource(R.string.action_not_now)) }
                Button(onClick = {
                    prompts.save()
                    components.messenger.success(UiText.res(R.string.forms_saved))
                }) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}
