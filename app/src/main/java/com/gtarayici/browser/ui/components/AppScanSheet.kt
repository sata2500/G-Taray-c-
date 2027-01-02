package com.gtarayici.browser.ui.components

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.scan.AppResult
import com.gtarayici.browser.reflex.scan.AppScanResult
import com.gtarayici.browser.reflex.scan.ScanReport.Level
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import java.text.NumberFormat

/** Yüklü uygulamaların taranması: ilerleme, sonuç ve dikkat edilecek uygulamalar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScanSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val guard = context.components.fileGuard
    var progress by remember { mutableStateOf(0 to 0) }
    var result by remember { mutableStateOf<AppScanResult?>(null) }
    var picked by remember { mutableStateOf<AppResult?>(null) }
    // Pencere kapanınca tarama da durur.
    LaunchedEffect(Unit) { result = guard.scanApps { done, all -> progress = done to all } }
    picked?.let { app ->
        ScanSheet(
            ScanFindings.of(app),
            quarantined = false,
            installed = true,
            onPrimary = { uninstall(context, app.packageName) },
            onAnyway = { details(context, app.packageName) },
            onLookup = { hash -> context.startActivity(com.gtarayici.browser.reflex.scan.FileReportActivity.lookup(context, hash)) },
            onDismiss = { picked = null },
        )
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
            val found = result
            if (found == null) {
                val (done, all) = progress
                Text(
                    if (all == 0) stringResource(R.string.apps_preparing) else stringResource(R.string.apps_running, done, all),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.xl),
                )
                LinearProgressIndicator(progress = { if (all == 0) 0f else done / all.toFloat() }, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.md))
                return@Column
            }
            val bad = found.risky.count { it.report.level == Level.MALWARE || it.report.level == Level.SUSPICIOUS }
            ListRow(
                headline = { Text(if (bad == 0) stringResource(R.string.apps_clean) else pluralStringResource(R.plurals.apps_bad, bad, bad)) },
                supporting = { Text(stringResource(R.string.apps_summary, found.total, found.deep, NumberFormat.getIntegerInstance().format(found.signatures))) },
                leading = { Icon(if (bad == 0) Icons.Rounded.GppGood else Icons.Rounded.BugReport, null, tint = if (bad == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) },
            )
            if (found.risky.size > bad) {
                Text(stringResource(R.string.apps_careful), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.xl))
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(found.risky, key = { it.packageName }) { app ->
                    val serious = app.report.level != Level.CAREFUL
                    ListRow(
                        headline = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = { Text(app.report.threat ?: stringResource(if (serious) R.string.scan_suspicious_short else R.string.apps_outside), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leading = { Icon(if (serious) Icons.Rounded.BugReport else Icons.Rounded.GppMaybe, null, tint = if (serious) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.clickable { picked = app },
                    )
                }
            }
        }
    }
}

private fun uninstall(context: Context, name: String) = open(context, Intent(Intent.ACTION_DELETE, "package:$name".toUri()))

private fun details(context: Context, name: String) = open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$name".toUri()))

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
