package com.gtarayici.browser.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.FilterProblem
import com.gtarayici.browser.reflex.FilterRule
import com.gtarayici.browser.reflex.FilterRules
import com.gtarayici.browser.reflex.MyFilter
import com.gtarayici.browser.reflex.ParsedFilter
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reflex → Filtrelerim: gizlenen bölümler ve engellenen adresler, siteye göre. */
@Composable
fun FiltersScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val components = context.components
    val filters = components.myFilters
    val messenger = components.messenger
    val saved by filters.saved.collectAsState()
    val session by filters.session.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }

    fun announce(added: Int, bad: Int) = when {
        added == 0 && bad > 0 -> messenger.warning(UiText.res(R.string.filters_none_added))
        added == 0 -> messenger.info(UiText.res(R.string.filters_already))
        bad > 0 -> messenger.warning(UiText.res(R.string.filters_added_some, added, bad))
        else -> messenger.success(UiText.plural(R.plurals.filters_added, added, added))
    }

    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val lines = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.useLines { it.take(MAX_IMPORT).toList() } }.getOrNull()
            }
            if (lines == null) messenger.error(UiText.res(R.string.filters_file_failed)) else filters.add(lines).let { announce(it.added.size, it.bad.size) }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val done = withContext(Dispatchers.IO) {
                // Kapalı olanlar açıklama satırı olarak yazılır; başka bir engelleyiciye de aktarılabilir.
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { out ->
                        saved.forEach { out.appendLine(if (it.on) it.text else "! " + it.text) }
                    }
                }.isSuccess
            }
            if (done) messenger.success(UiText.res(R.string.filters_exported)) else messenger.error(UiText.res(R.string.filters_file_failed))
        }
    }

    OverlayScaffold(
        title = stringResource(R.string.filters_title),
        onBack = onBack,
        actions = {
            IconButton(onClick = { import.launch(arrayOf("text/*", "application/octet-stream")) }) {
                Icon(Icons.Rounded.FileOpen, stringResource(R.string.filters_import))
            }
            if (saved.isNotEmpty()) {
                IconButton(onClick = { export.launch("g-tarayici-filtreler.txt") }) { Icon(Icons.Rounded.SaveAlt, stringResource(R.string.filters_export)) }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                // Düğmenin yazısı ekran okuyucuya verilmez; adını simge taşır.
                icon = { Icon(Icons.Rounded.Add, stringResource(R.string.filters_add)) },
                text = { Text(stringResource(R.string.filters_add)) },
            )
        },
    ) { modifier ->
        if (saved.isEmpty() && session.isEmpty()) {
            EmptyState(stringResource(R.string.filters_empty), modifier, icon = Icons.Rounded.FilterAlt)
            return@OverlayScaffold
        }
        val everywhere = stringResource(R.string.filters_everywhere)
        val requests = stringResource(R.string.filters_requests)
        val groups = remember(saved) { saved.groupBy { groupOf(it.text, everywhere, requests) }.toSortedMap() }
        LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp)) {
            if (session.isNotEmpty()) {
                item(key = "oturum") {
                    SectionHeader(stringResource(R.string.filters_session))
                    SectionCard(
                        session.map { line ->
                            {
                                FilterRow(MyFilter(line), showSite = true, onDelete = { filters.removeFromSession(listOf(line)) }) {
                                    TextButton(onClick = { filters.keep(listOf(line)) }) { Text(stringResource(R.string.picker_keep)) }
                                }
                            }
                        },
                    )
                }
            }
            groups.forEach { (site, list) ->
                item(key = "g-$site") {
                    SectionHeader(site)
                    SectionCard(
                        list.map { filter ->
                            {
                                FilterRow(
                                    filter,
                                    showSite = false,
                                    onDelete = {
                                        val before = filters.remove(listOf(filter.text))
                                        messenger.undoable(UiText.res(R.string.filters_deleted), "filtre-sil") { filters.restore(before) }
                                    },
                                ) { Switch(checked = filter.on, onCheckedChange = { filters.setOn(filter.text, it) }) }
                            }
                        },
                    )
                }
            }
        }
    }

    if (adding) {
        AddDialog(
            onAdd = { lines ->
                adding = false
                filters.add(lines).let { announce(it.added.size, it.bad.size) }
            },
            onDismiss = { adding = false },
        )
    }
}

private const val MAX_IMPORT = 3_000

private fun groupOf(line: String, everywhere: String, requests: String): String =
    when (val rule = (FilterRules.parse(line) as? ParsedFilter.Valid)?.rule) {
        is FilterRule.Hide -> rule.sites.joinToString(", ").ifEmpty { everywhere }
        else -> requests
    }

@Composable
private fun FilterRow(filter: MyFilter, showSite: Boolean, onDelete: () -> Unit, trailing: @Composable () -> Unit) {
    val rule = remember(filter.text) { (FilterRules.parse(filter.text) as? ParsedFilter.Valid)?.rule }
    val hide = rule as? FilterRule.Hide
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    when {
                        hide?.unlock == true -> R.string.filters_kind_unlock
                        hide?.exception == true -> R.string.filters_kind_exception
                        hide != null -> R.string.filters_kind_hide
                        (rule as? FilterRule.Request)?.allow == true -> R.string.filters_kind_allow
                        else -> R.string.filters_kind_block
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                if (hide != null && !showSite) hide.selector else filter.text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
        IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
    }
}

/** Elle ekleme: bir ya da çok satır; kullanılamayan ilk satırın nedeni yazarken gösterilir. */
@Composable
private fun AddDialog(onAdd: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val lines = text.lines()
    val parsed = lines.map { it to FilterRules.parse(it) }
    val bad = parsed.firstNotNullOfOrNull { (line, result) -> (result as? ParsedFilter.Invalid)?.let { line.trim() to it.problem } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.filters_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.navigationBarsPadding()) {
                Text(stringResource(R.string.filters_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 3,
                    maxLines = 8,
                    isError = bad != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                    placeholder = { Text("||reklam.example^") },
                    supportingText = bad?.let { (line, problem) -> { Text("${line.take(40)}: ${problemText(problem)}") } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(lines) }, enabled = parsed.any { it.second is ParsedFilter.Valid }) { Text(stringResource(R.string.filters_add_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun problemText(problem: FilterProblem): String = stringResource(
    when (problem) {
        FilterProblem.SYNTAX -> R.string.filters_bad_syntax
        FilterProblem.SITE -> R.string.filters_bad_site
        FilterProblem.SELECTOR -> R.string.filters_bad_selector
        FilterProblem.TOO_BROAD -> R.string.filters_bad_broad
        FilterProblem.SCRIPT, FilterProblem.ADVANCED, FilterProblem.OPTIONS -> R.string.filters_bad_advanced
    },
)
