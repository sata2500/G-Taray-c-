package com.gtarayici.browser.translate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.components.observe
import java.util.Locale
import mozilla.components.browser.state.action.TranslationsAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.TranslationOperation
import mozilla.components.concept.engine.translate.TranslationOptions

/**
 * Sayfa çevirisi. Firefox'un çeviri sistemi kullanılır: dil modelleri bir kez indirilir,
 * çeviri tamamen cihazda yapılır ve sayfa metni hiçbir sunucuya gönderilmez.
 */
object Translation {
    fun translate(store: BrowserStore, tabId: String, from: String, to: String) {
        store.dispatch(TranslationsAction.TranslateAction(tabId, from, to, TranslationOptions(downloadModel = true)))
    }

    fun restore(store: BrowserStore, tabId: String) {
        store.dispatch(TranslationsAction.TranslateRestoreAction(tabId))
    }

    /** Çeviri hedefi: sayfanın bildirdiği kullanıcı dili, yoksa uygulama dili. */
    fun defaultTarget(preferred: String?): String = preferred ?: Locale.getDefault().language

    /** Arayüzün dili. Uygulamanın metinleri yalnızca Türkçedir; dil adları da Türkçe gösterilir. */
    private val appLocale: Locale = Locale.forLanguageTag("tr")

    /** Sayfanın dili uygulamanın diliyse (Türkçe) çeviri önermeye gerek yoktur. */
    fun isAppLanguage(tag: String?): Boolean =
        tag != null && Locale.forLanguageTag(tag).language == appLocale.language

    /**
     * Dilin Türkçe adı ("Turkish" değil "Türkçe"). Çeviri motorunun verdiği ad motorun kendi dilinde (İngilizce)
     * olabildiği için önce Java'nın Türkçe dil adı denenir.
     */
    fun displayName(code: String, languages: List<Language>?): String {
        val locale = Locale.forLanguageTag(code)
        val name = locale.getDisplayLanguage(appLocale)
        return if (name.isNotBlank() && name != locale.language) {
            name.replaceFirstChar { it.titlecase(appLocale) }
        } else {
            languages?.firstOrNull { it.code == code }?.localizedDisplayName ?: code
        }
    }
}

/**
 * Araç çubuğunun üstündeki çeviri çubuğu: sayfa başka dildeyse öneri, çeviri sürerken ilerleme, bitince
 * "çevrildi · Orijinali göster", olmazsa yeniden deneme.
 */
@Composable
fun TranslateBar(tabId: String, onOptions: () -> Unit, onRestore: () -> Unit, onDismiss: () -> Unit) {
    val store = LocalContext.current.components.store
    val tab by store.observe { it.findTab(tabId)?.translationsState }
    val languages by store.observe { it.translationEngine.supportedLanguages?.toLanguages }
    val state = tab ?: return
    val detected = state.translationEngineState?.detectedLanguages
    val requested = state.translationEngineState?.requestedTranslationPair
    val from = requested?.fromLanguage ?: detected?.documentLangTag
    val to = requested?.toLanguage ?: Translation.defaultTarget(detected?.userPreferredLangTag)
    val busy = state.isTranslateProcessing || state.isRestoreProcessing
    val failed = !busy && !state.isTranslated && state.translationError?.displayError == true
    val fromName = from?.let { Translation.displayName(it, languages) }.orEmpty()

    com.gtarayici.browser.ui.designsystem.FloatingBar {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 20.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.Translate, null, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                when {
                    state.isRestoreProcessing -> stringResource(R.string.translate_restoring)
                    busy -> stringResource(R.string.translate_working)
                    state.isTranslated -> stringResource(R.string.translate_done, Translation.displayName(to, languages))
                    failed -> stringResource(R.string.translate_failed)
                    else -> stringResource(R.string.translate_offer, fromName)
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            when {
                busy -> Unit
                state.isTranslated -> TextButton(onClick = {
                    Translation.restore(store, tabId)
                    onRestore()
                }) { Text(stringResource(R.string.translate_show_original)) }
                else -> {
                    if (from != null) {
                        TextButton(onClick = { Translation.translate(store, tabId, from, to) }) {
                            Text(stringResource(if (failed) R.string.dm_retry else R.string.translate_action))
                        }
                    }
                    TextButton(onClick = onOptions) { Text(stringResource(R.string.translate_options)) }
                }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
        }
    }
}

/** Kaynak ve hedef dil seçimiyle çeviri penceresi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslateSheet(tabId: String, onDismiss: () -> Unit) {
    val store = LocalContext.current.components.store
    val engine by store.observe { it.translationEngine }
    val tab by store.observe { it.findTab(tabId)?.translationsState }

    LaunchedEffect(Unit) {
        if (engine.supportedLanguages == null) {
            store.dispatch(TranslationsAction.OperationRequestedAction(tabId, TranslationOperation.FETCH_SUPPORTED_LANGUAGES))
        }
    }

    val fromLanguages = engine.supportedLanguages?.fromLanguages.orEmpty()
    val toLanguages = engine.supportedLanguages?.toLanguages.orEmpty()
    val detected = tab?.translationEngineState?.detectedLanguages
    val requested = tab?.translationEngineState?.requestedTranslationPair
    var from by remember(detected, requested) {
        mutableStateOf(requested?.fromLanguage ?: detected?.documentLangTag)
    }
    var to by remember(detected, requested) {
        mutableStateOf(requested?.toLanguage ?: Translation.defaultTarget(detected?.userPreferredLangTag))
    }
    val translated = tab?.isTranslated == true
    val busy = tab?.isTranslateProcessing == true || tab?.isRestoreProcessing == true

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState()) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(stringResource(R.string.translate_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.translate_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            when {
                engine.isEngineSupported == false -> Text(stringResource(R.string.translate_unsupported))
                fromLanguages.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LanguagePicker(
                            label = stringResource(R.string.translate_from),
                            selected = from,
                            languages = fromLanguages,
                            onSelect = { from = it },
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, modifier = Modifier.padding(horizontal = 8.dp))
                        LanguagePicker(
                            label = stringResource(R.string.translate_to),
                            selected = to,
                            languages = toLanguages,
                            onSelect = { to = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    tab?.translationError?.takeIf { it.displayError }?.let {
                        com.gtarayici.browser.ui.designsystem.ErrorNotice(
                            message = com.gtarayici.browser.ui.feedback.HumanErrors.message(
                                com.gtarayici.browser.ui.feedback.ErrorArea.Translate,
                                it.errorName,
                            ),
                            detail = it.errorName,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        if (translated) {
                            OutlinedButton(enabled = !busy, onClick = { Translation.restore(store, tabId) }) {
                                Text(stringResource(R.string.translate_show_original))
                            }
                        }
                        val source = from
                        Button(
                            enabled = !busy && source != null && source != to,
                            onClick = { if (source != null) Translation.translate(store, tabId, source, to) },
                        ) { Text(stringResource(R.string.translate_action)) }
                    }
                    Text(
                        stringResource(R.string.translate_first_time),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguagePicker(
    label: String,
    selected: String?,
    languages: List<Language>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    selected?.let { Translation.displayName(it, languages) } ?: stringResource(R.string.translate_choose),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                languages.sortedBy { it.localizedDisplayName }.forEach { language ->
                    DropdownMenuItem(
                        text = { Text(language.localizedDisplayName ?: language.code) },
                        onClick = {
                            open = false
                            onSelect(language.code)
                        },
                    )
                }
            }
        }
    }
}
