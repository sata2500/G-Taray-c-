package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.CardNumbers
import com.gtarayici.browser.autofill.SavedAddress
import com.gtarayici.browser.autofill.SavedCard
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.launch

/** Kart doldurmanın ve bu ekranın kilidi; uygulama arka plana gidince yeniden kilitlenir. */
const val FORMS_LOCK_KEY = "forms"

/** Kayıtlı adresler ve kartlar. Parolalar gibi kilit açılmadan gösterilmez; ekran görüntüsü alınamaz. */
@Composable
fun FormsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lock = context.components.appLock
    val unlocked = lock.isUnlocked(FORMS_LOCK_KEY)
    val title = stringResource(R.string.forms_title)
    val authenticate = {
        (context as? FragmentActivity)?.let { lock.authenticate(it, FORMS_LOCK_KEY, title, passwordField = true) { } }
    }
    LaunchedEffect(unlocked) { if (!unlocked) authenticate() }
    OverlayScaffold(title = title, onBack = onBack) { modifier ->
        if (unlocked) {
            FormsList(modifier)
        } else {
            LockScreen(stringResource(R.string.forms_locked_title), FORMS_LOCK_KEY, modifier, body = stringResource(R.string.forms_locked)) { authenticate() }
        }
    }
}

@Composable
private fun FormsList(modifier: Modifier) {
    val components = LocalContext.current.components
    val store = components.forms
    val settings = components.settings
    val profile by components.profiles.active.collectAsState()
    val addresses by remember(profile.id) { store.addresses(profile.id) }.collectAsState(initial = null)
    val cards by remember(profile.id) { store.cards(profile.id) }.collectAsState(initial = null)
    val addressesOn by settings.autofillAddresses.collectAsState()
    val cardsOn by settings.autofillCards.collectAsState()
    var address by remember { mutableStateOf<SavedAddress?>(null) }
    var card by remember { mutableStateOf<SavedCard?>(null) }
    // Ekran kapansa da iş yarıda kalmaz.
    val scope = components.applicationScope
    val delete = { guid: String ->
        scope.launch {
            val removed = store.delete(guid) ?: return@launch
            components.messenger.undoable(UiText.res(R.string.forms_deleted), "form-sil-$guid") { scope.launch { store.restore(removed) } }
        }
        Unit
    }

    LazyColumn(modifier.fillMaxWidth()) {
        item {
            SectionCard(
                listOf(
                    {
                        SwitchRow(stringResource(R.string.forms_addresses_on), stringResource(R.string.forms_addresses_on_summary), addressesOn, Icons.Rounded.Home) {
                            settings.setAutofillAddresses(it)
                        }
                    },
                    {
                        SwitchRow(stringResource(R.string.forms_cards_on), stringResource(R.string.forms_cards_on_summary), cardsOn, Icons.Rounded.CreditCard) {
                            settings.setAutofillCards(it)
                        }
                    },
                    { PhoneFillRow() },
                ),
                modifier = Modifier.padding(top = Spacing.sm),
            )
        }
        group(R.string.forms_cards, R.string.forms_add_card, cards, { it.guid }, { card = SavedCard() }) { entry ->
            val note = if (entry.expired()) stringResource(R.string.forms_expired) else entry.expiry
            EntryRow(
                Icons.Rounded.CreditCard,
                "${entry.network.ifEmpty { stringResource(R.string.forms_card_label) }} ${entry.masked}",
                listOf(entry.holder, note).filter(String::isNotBlank).joinToString(" · "),
                onDelete = { delete(entry.guid) },
            ) { card = entry }
        }
        group(R.string.forms_addresses, R.string.forms_add_address, addresses, { it.guid }, { address = SavedAddress() }) { entry ->
            EntryRow(Icons.Rounded.Home, entry.name.ifBlank { entry.summary }, entry.summary, onDelete = { delete(entry.guid) }) { address = entry }
        }
        item { Spacer(Modifier.height(48.dp)) }
    }

    address?.let { initial ->
        AddressDialog(initial, onDismiss = { address = null }) { edited ->
            address = null
            scope.launch { store.save(com.gtarayici.browser.autofill.Provinces.complete(edited)) }
        }
    }
    card?.let { initial ->
        CardDialog(initial, onDismiss = { card = null }) { edited ->
            card = null
            scope.launch { store.save(edited.copy(guid = edited.guid.ifEmpty { store.knownCard(edited.number)?.guid.orEmpty() })) }
        }
    }
}

private fun <T> LazyListScope.group(title: Int, add: Int, entries: List<T>?, key: (T) -> String, onAdd: () -> Unit, row: @Composable (T) -> Unit) {
    item {
        Row(Modifier.fillMaxWidth().padding(end = Spacing.md), verticalAlignment = Alignment.Bottom) {
            SectionHeader(stringResource(title), Modifier.weight(1f))
            TextButton(onClick = onAdd) {
                Icon(Icons.Rounded.Add, null)
                Text(stringResource(add), Modifier.padding(start = 6.dp))
            }
        }
    }
    if (entries != null && entries.isEmpty()) {
        item {
            Text(
                stringResource(R.string.forms_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl),
            )
        }
    }
    items(entries.orEmpty(), key = key) { row(it) }
}

@Composable
private fun EntryRow(icon: ImageVector, headline: String, supporting: String, onDelete: () -> Unit, onClick: () -> Unit) = ListRow(
    leading = { Icon(icon, null) },
    headline = { Text(headline, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    supporting = { Text(supporting, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    trailing = { IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) } },
    modifier = Modifier.clickable(onClick = onClick),
)

@Composable
private fun AddressDialog(initial: SavedAddress, onDismiss: () -> Unit, onSave: (SavedAddress) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    FormDialog(
        if (initial.guid.isEmpty()) R.string.forms_add_address else R.string.forms_edit_address,
        canSave = !value.isEmpty,
        onDismiss = onDismiss,
        onSave = { onSave(value) },
    ) {
        val words = KeyboardOptions(KeyboardCapitalization.Words)
        Field(R.string.forms_name, value.name, words) { value = value.copy(name = it) }
        Field(R.string.forms_phone, value.phone, KeyboardOptions(keyboardType = KeyboardType.Phone)) { value = value.copy(phone = it) }
        Field(R.string.forms_email, value.email, KeyboardOptions(keyboardType = KeyboardType.Email)) { value = value.copy(email = it) }
        Field(R.string.forms_street, value.street, words, lines = 3) { value = value.copy(street = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Field(R.string.forms_city, value.city, words, Modifier.weight(1f)) { value = value.copy(city = it) }
            Field(R.string.forms_region, value.region, words, Modifier.weight(1f)) { value = value.copy(region = it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Field(R.string.forms_postal, value.postalCode, KeyboardOptions.Default, Modifier.weight(1f)) { value = value.copy(postalCode = it) }
            Field(R.string.forms_country, value.country, KeyboardOptions(KeyboardCapitalization.Characters), Modifier.weight(1f)) {
                value = value.copy(country = it.filter(Char::isLetter).take(2).uppercase(java.util.Locale.ROOT))
            }
        }
        Field(R.string.forms_organization, value.organization, words) { value = value.copy(organization = it) }
    }
}

@Composable
private fun CardDialog(initial: SavedCard, onDismiss: () -> Unit, onSave: (SavedCard) -> Unit) {
    var holder by remember { mutableStateOf(initial.holder) }
    var number by remember { mutableStateOf(CardNumbers.grouped(initial.number)) }
    var expiry by remember { mutableStateOf(initial.expiry) }
    val date = CardNumbers.expiry(expiry)
    val valid = CardNumbers.valid(number)
    FormDialog(
        if (initial.guid.isEmpty()) R.string.forms_add_card else R.string.forms_edit_card,
        canSave = valid && date != null,
        onDismiss = onDismiss,
        onSave = { date?.let { (month, year) -> onSave(SavedCard(initial.guid, holder.trim(), CardNumbers.digits(number), month, year)) } },
    ) {
        val digits = KeyboardOptions(keyboardType = KeyboardType.Number)
        Field(
            R.string.forms_number, number, digits,
            error = R.string.forms_number_invalid.takeIf { CardNumbers.digits(number).length >= 15 && !valid },
        ) { number = it.filter { c -> c.isDigit() || c == ' ' }.take(23) }
        Field(
            R.string.forms_expiry, expiry, KeyboardOptions(keyboardType = KeyboardType.Phone),
            error = R.string.forms_expiry_invalid.takeIf { expiry.length >= 4 && date == null },
        ) { expiry = it.take(7) }
        Field(R.string.forms_holder, holder, KeyboardOptions(KeyboardCapitalization.Characters)) { holder = it }
    }
}

@Composable
private fun FormDialog(title: Int, canSave: Boolean, onDismiss: () -> Unit, onSave: () -> Unit, fields: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(title)) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) { fields() } },
    confirmButton = { TextButton(onClick = onSave, enabled = canSave) { Text(stringResource(R.string.action_save)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
)

@Composable
private fun Field(
    label: Int,
    value: String,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    error: Int? = null,
    onChange: (String) -> Unit,
) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(stringResource(label)) },
    singleLine = lines == 1,
    maxLines = lines,
    isError = error != null,
    supportingText = error?.let { { Text(stringResource(it)) } },
    keyboardOptions = keyboard,
    modifier = modifier.fillMaxWidth(),
)
