package com.gtarayici.browser.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.gtarayici.browser.R
import com.gtarayici.browser.autofill.phone.PhoneAutofillService
import com.gtarayici.browser.components
import com.gtarayici.browser.passwords.BreachCheck
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.PasswordCheck
import com.gtarayici.browser.passwords.PasswordMaker
import com.gtarayici.browser.passwords.PasswordReport
import com.gtarayici.browser.passwords.SavedLogin
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Kaydın ekrandaki adı: site ya da uygulamanın adı. */
internal fun loginName(context: Context, login: SavedLogin) =
    if (LoginMatching.isApp(login.origin)) PhoneAutofillService.appLabel(context, login.origin) else login.host

/** Telefonun doldurma hizmeti olma: durumu gösterir, telefonun seçim ekranını açar. */
@Composable
internal fun PhoneFillRow() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        on = context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true
        onPauseOrDispose { }
    }
    NavRow(
        stringResource(R.string.phonefill_row),
        stringResource(if (on) R.string.phonefill_row_on else R.string.phonefill_row_off),
        Icons.Rounded.PhoneAndroid,
    ) {
        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, "package:${context.packageName}".toUri())) }
            .onFailure { context.components.messenger.info(UiText.res(R.string.phonefill_unavailable)) }
    }
}

/** Hızlı ayarlar karosu (bkz. autofill/phone/PasswordCopyActivity); Android 13+ eklemeyi kendisi sorar. */
@Composable
internal fun PasswordTileRow() {
    val context = LocalContext.current
    val title = stringResource(R.string.passwords_title)
    NavRow(stringResource(R.string.passwords_tile), stringResource(R.string.passwords_tile_summary), Icons.Rounded.ContentPasteGo) {
        val manual = { context.components.messenger.info(UiText.res(R.string.passwords_tile_manual)) }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val service = android.content.ComponentName(context, com.gtarayici.browser.autofill.phone.PasswordTileService::class.java)
            runCatching {
                context.getSystemService(android.app.StatusBarManager::class.java)
                    .requestAddTileService(service, title, android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_autofill_key), context.mainExecutor) { }
            }.onFailure { manual() }
        } else {
            manual()
        }
    }
}

/** Üretilen parolanın uzunluğu seçilir ve beğenilmezse yenilenir. */
@Composable
internal fun PasswordMakerRow(onMade: (String) -> Unit) {
    var length by remember { mutableIntStateOf(PasswordMaker.DEFAULT_LENGTH) }
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = true; onMade(PasswordMaker.create(length)) }) {
            Icon(Icons.Rounded.AutoAwesome, null)
            Text(stringResource(R.string.phonefill_make), Modifier.padding(start = androidx.compose.ui.unit.Dp(6f)))
        }
        if (open) {
            Text(stringResource(R.string.passwords_length, length), style = MaterialTheme.typography.labelMedium)
            Slider(
                value = length.toFloat(),
                onValueChange = { length = it.toInt(); onMade(PasswordMaker.create(length)) },
                valueRange = PasswordMaker.LENGTHS.first.toFloat()..PasswordMaker.LENGTHS.last.toFloat(),
            )
        }
    }
}

/** Zayıf, yinelenen ve istenirse sızmış parolalar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PasswordCheckSheet(logins: List<SavedLogin>, onPick: (SavedLogin) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val components = context.components
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<PasswordReport?>(null) }
    var leaked by remember { mutableStateOf<Map<String, Long>?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(logins) { report = withContext(Dispatchers.Default) { PasswordCheck.report(logins) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        val result = report ?: return@ModalBottomSheet
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
            item {
                Column(Modifier.padding(horizontal = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(stringResource(R.string.passwords_check), style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (result.count == 0) stringResource(R.string.passwords_check_clean) else pluralStringResource(R.plurals.passwords_check_found, result.count, result.count),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val running = progress
                    Button(
                        enabled = running == null,
                        onClick = {
                            progress = 0 to logins.size
                            scope.launch {
                                try {
                                    leaked = BreachCheck { components.client }.find(logins) { done, all -> progress = done to all }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: java.io.IOException) {
                                    components.messenger.error(UiText.res(R.string.passwords_leak_failed))
                                } finally {
                                    progress = null
                                }
                            }
                        },
                    ) { Text(if (running == null) stringResource(R.string.passwords_leak_check) else stringResource(R.string.passwords_leak_running, running.first, running.second)) }
                    Text(stringResource(R.string.passwords_leak_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            leaked?.let { found ->
                val rows = logins.filter { it.guid in found }
                if (rows.isEmpty()) {
                    item { Text(stringResource(R.string.passwords_leak_none), Modifier.padding(Spacing.xl), color = MaterialTheme.colorScheme.primary) }
                } else {
                    group(R.string.passwords_leaked, rows, "sizan", context, onPick) { stringResource(R.string.passwords_leaked_times, java.text.NumberFormat.getInstance().format(found[it.guid])) }
                }
            }
            if (result.weak.isNotEmpty()) group(R.string.passwords_weak, result.weak, "zayif", context, onPick) { it.username }
            result.reused.forEachIndexed { index, same ->
                group(R.string.passwords_reused, same, "ayni$index", context, onPick, header = index == 0) { it.username }
            }
        }
    }
}

private fun LazyListScope.group(
    title: Int,
    logins: List<SavedLogin>,
    key: String,
    context: Context,
    onPick: (SavedLogin) -> Unit,
    header: Boolean = true,
    note: @Composable (SavedLogin) -> String,
) {
    item { if (header) SectionHeader(stringResource(title)) else androidx.compose.material3.HorizontalDivider() }
    items(logins, key = { "$key-${it.guid}" }) { login ->
        ListRow(
            headline = { Text(loginName(context, login), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supporting = { Text(note(login), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leading = { Icon(Icons.Rounded.Key, null) },
            modifier = Modifier.clickable { onPick(login) },
        )
    }
}

/** Parola dosyası okuma ve yazma; ekran kapansa da sürer. */
internal object PasswordFiles {
    private const val MAX_BYTES = 8 * 1024 * 1024

    suspend fun import(context: Context, uri: Uri): Int? = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > MAX_BYTES) return@withContext null
            String(bytes, Charsets.UTF_8)
        } ?: return@withContext null
        val entries = com.gtarayici.browser.passwords.PasswordCsv.parse(text) ?: return@withContext null
        context.components.passwords.addAll(entries)
    }

    suspend fun export(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        val logins = context.components.passwords.all()
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("dosya açılamadı")
        out.use { it.write(com.gtarayici.browser.passwords.PasswordCsv.write(logins).toByteArray()) }
        logins.size
    }
}
