package com.gtarayici.browser.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.gtarayici.browser.reflex.ApkVerdict.Finding
import com.gtarayici.browser.reflex.scan.Behaviour
import com.gtarayici.browser.reflex.scan.Caged
import com.gtarayici.browser.reflex.scan.ScanReport
import com.gtarayici.browser.reflex.scan.ScanReport.Level
import com.gtarayici.browser.reflex.scan.ThreatKind
import com.gtarayici.browser.reflex.scan.ThreatNames
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import java.text.NumberFormat

/** Penceredeki bilgiler; yeni taramadan da karantina kaydından da gelebilir. */
class ScanFindings(
    val level: Level,
    val title: String,
    val packageName: String,
    val threat: String?,
    val inside: String?,
    val behaviours: List<Behaviour>,
    val findings: List<Finding>,
    val addresses: List<String>,
    val sha256: String?,
    val source: String = "",
    /** Karşılaştırılan imza sayısı; bilinmiyorsa null. */
    val signatures: Int? = null,
    val partial: Boolean = false,
    val app: Boolean = true,
) {
    companion object {
        /** Hiç okunamayan dosya da "bir şey bulunmadı" diye gösterilmez. */
        fun of(report: ScanReport?) = if (report == null) {
            ScanFindings(Level.CAREFUL, "", "", null, null, emptyList(), listOf(Finding.UNREADABLE), emptyList(), null)
        } else {
            ScanFindings(
                report.level, report.app?.name ?: report.name, report.app?.packageName.orEmpty(), report.threat, report.inside, report.deep.behaviours,
                report.verdict?.findings.orEmpty(), report.addresses, report.sha256, signatures = report.signatures, partial = report.partial,
            )
        }

        fun of(app: com.gtarayici.browser.reflex.scan.AppResult): ScanFindings {
            val report = app.report
            return ScanFindings(
                report.level, app.label, app.packageName, report.threat, report.inside, report.deep.behaviours, report.verdict?.findings.orEmpty(), report.addresses,
                report.sha256.ifEmpty { null }, signatures = report.signatures, partial = report.partial,
            )
        }

        fun of(caged: Caged) = ScanFindings(
            if (caged.threat.isNotEmpty()) Level.MALWARE else Level.SUSPICIOUS, caged.appName.ifEmpty { caged.name }, caged.packageName,
            caged.threat.ifEmpty { null }, caged.inside.ifEmpty { null }, caged.behaviours, caged.findings, caged.addresses, caged.sha256, caged.source,
            app = caged.packageName.isNotEmpty() || caged.name.endsWith(".apk", true),
        )
    }
}

@Composable
fun ScanningSheet(onDismiss: () -> Unit) = QuestionSheet(Icons.Rounded.Security, stringResource(R.string.scan_running), onDismiss = onDismiss) {
    Body(stringResource(R.string.scan_running_text))
    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = Spacing.md))
}

@Composable
fun ScanSheet(
    scan: ScanFindings,
    quarantined: Boolean,
    installed: Boolean = false,
    onPrimary: () -> Unit,
    onAnyway: () -> Unit,
    onLookup: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var sure by remember { mutableStateOf(false) }
    val bad = scan.level == Level.MALWARE || scan.level == Level.SUSPICIOUS
    QuestionSheet(
        when (scan.level) {
            Level.MALWARE -> Icons.Rounded.BugReport
            Level.SUSPICIOUS, Level.CAREFUL -> Icons.Rounded.GppMaybe
            Level.CLEAN -> Icons.Rounded.GppGood
        },
        stringResource(
            when {
                installed && scan.level == Level.MALWARE -> R.string.apps_malware
                installed && scan.level == Level.SUSPICIOUS -> R.string.apps_suspicious
                installed -> R.string.apps_outside
                scan.level == Level.MALWARE -> R.string.scan_malware
                scan.level == Level.SUSPICIOUS -> R.string.scan_suspicious
                scan.level == Level.CAREFUL -> R.string.apk_careful
                else -> R.string.apk_calm
            },
        ),
        onDismiss = onDismiss,
        iconContainer = if (bad) colors.errorContainer else colors.primaryContainer,
        iconContent = if (bad) colors.onErrorContainer else colors.onPrimaryContainer,
    ) {
        if (scan.title.isNotEmpty()) AddressPill(listOf(scan.title, scan.packageName).filter { it.isNotEmpty() }.joinToString("\n"))
        if (quarantined) Body(stringResource(R.string.scan_caged))
        scan.threat?.let { threat ->
            Point(R.string.scan_what_is, threatText(ThreatNames.kind(threat)), danger = true)
            if (ThreatNames.forComputer(threat)) Point(null, stringResource(R.string.scan_for_computer))
            scan.inside?.let { Point(null, stringResource(R.string.scan_inside, it)) }
            Point(null, stringResource(R.string.scan_known_as, threat))
        }
        if (scan.behaviours.isNotEmpty()) {
            Section(R.string.scan_behaviour)
            scan.behaviours.forEach { Point(null, behaviourText(it, scan.addresses), danger = it.weight >= 35) }
        }
        if (scan.findings.isNotEmpty()) {
            Section(if (installed) R.string.apps_permissions else R.string.scan_permissions)
            scan.findings.forEach { Point(null, stringResource(findingText(it)), danger = it == Finding.OTHER_OWNER || it == Finding.FAKE_NAME) }
        }
        if (scan.threat == null && scan.behaviours.isEmpty() && scan.findings.isEmpty()) Body(stringResource(R.string.scan_nothing))
        if (scan.threat == null && scan.level == Level.SUSPICIOUS) Body(stringResource(R.string.scan_guess))
        if (scan.partial) Body(stringResource(R.string.scan_partial))
        if (scan.source.isNotEmpty()) Body(stringResource(R.string.scan_source, com.gtarayici.browser.search.LocalHosts.hostOf(scan.source)))
        scan.signatures?.let { count ->
            if (scan.threat == null) Body(if (count > 0) stringResource(R.string.scan_compared, NumberFormat.getIntegerInstance().format(count)) else stringResource(R.string.scan_no_list))
        }
        scan.sha256?.let { hash ->
            TextButton(onClick = { onLookup(hash) }) { Text(stringResource(R.string.scan_lookup)) }
        }
        if (installed) {
            Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apps_remove)) }
            TextButton(onClick = onAnyway, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apps_details)) }
            return@QuestionSheet
        }
        val anyway = stringResource(if (scan.app) R.string.apk_anyway else R.string.scan_take_out)
        if (bad) {
            Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(if (quarantined) R.string.scan_delete else R.string.apk_cancel))
            }
            TextButton(onClick = { if (scan.level == Level.MALWARE) sure = true else onAnyway() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(anyway, color = colors.error)
            }
        } else {
            Button(onClick = onAnyway, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apk_install)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) }
        }
    }
    if (sure) {
        AlertDialog(
            onDismissRequest = { sure = false },
            icon = { Icon(Icons.Rounded.Warning, null, tint = colors.error) },
            title = { Text(stringResource(R.string.scan_sure_title)) },
            text = { Text(threatText(ThreatNames.kind(scan.threat.orEmpty())) + "\n\n" + stringResource(R.string.scan_sure_text)) },
            confirmButton = { TextButton(onClick = { sure = false }) { Text(stringResource(R.string.apk_cancel)) } },
            dismissButton = { TextButton(onClick = onAnyway) { Text(stringResource(if (scan.app) R.string.scan_sure_install else R.string.scan_take_out), color = colors.error) } },
        )
    }
}

@Composable
private fun Section(title: Int) = Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm))

@Composable
private fun Point(title: Int?, text: String, danger: Boolean = false) = Column(Modifier.fillMaxWidth()) {
    if (title != null) Section(title)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.Top) {
        Text("•", color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (danger) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun threatText(kind: ThreatKind) = stringResource(
    when (kind) {
        ThreatKind.SPYWARE -> R.string.threat_spyware
        ThreatKind.STALKER -> R.string.threat_stalker
        ThreatKind.BANKER -> R.string.threat_banker
        ThreatKind.RANSOM -> R.string.threat_ransom
        ThreatKind.DROPPER -> R.string.threat_dropper
        ThreatKind.ADWARE -> R.string.threat_adware
        ThreatKind.EXPLOIT -> R.string.threat_exploit
        ThreatKind.MINER -> R.string.threat_miner
        ThreatKind.TROJAN -> R.string.threat_trojan
        ThreatKind.TEST -> R.string.threat_test
        ThreatKind.OTHER -> R.string.threat_other
    },
)

@Composable
private fun behaviourText(behaviour: Behaviour, addresses: List<String>) = when (behaviour) {
    Behaviour.BANK_OVERLAY -> stringResource(R.string.behaviour_bank)
    Behaviour.SMS_FORWARD -> stringResource(R.string.behaviour_sms)
    Behaviour.DROPPER -> stringResource(R.string.behaviour_dropper)
    Behaviour.LOADS_CODE -> stringResource(R.string.behaviour_loads)
    Behaviour.PACKED -> stringResource(R.string.behaviour_packed)
    Behaviour.TAMPERED -> stringResource(R.string.behaviour_tampered)
    Behaviour.HIDES_ICON -> stringResource(R.string.behaviour_hides)
    Behaviour.RECORDS_SCREEN -> stringResource(R.string.behaviour_screen)
    Behaviour.RAW_ADDRESS -> stringResource(R.string.behaviour_address, addresses.joinToString(", "))
    Behaviour.TELEGRAM_BOT -> stringResource(R.string.behaviour_telegram)
    Behaviour.TEST_KEY -> stringResource(R.string.behaviour_test_key)
    Behaviour.MINER -> stringResource(R.string.threat_miner)
    Behaviour.ROOT -> stringResource(R.string.behaviour_root)
    Behaviour.LOCKS_PHONE -> stringResource(R.string.behaviour_lock)
}

private fun findingText(finding: Finding) = when (finding) {
    Finding.OTHER_OWNER -> R.string.apk_other_owner
    Finding.FAKE_NAME -> R.string.apk_fake_name
    Finding.CONTROL -> R.string.apk_control
    Finding.DEVICE_ADMIN -> R.string.apk_admin
    Finding.READ_NOTIFICATIONS -> R.string.apk_notifications
    Finding.SMS -> R.string.apk_sms
    Finding.CALLS -> R.string.apk_calls
    Finding.OVERLAY -> R.string.apk_overlay
    Finding.INSTALLER -> R.string.apk_installer
    Finding.UNREADABLE -> R.string.apk_unreadable
}

/** Karantinadaki dosyalar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuarantineSheet(entries: List<Caged>, onPick: (Caged) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.scan_quarantine), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
            Text(
                stringResource(if (entries.isEmpty()) R.string.scan_quarantine_empty else R.string.scan_caged),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                items(entries, key = { it.id }) { entry ->
                    ListRow(
                        headline = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = {
                            Text(
                                listOf(entry.threat.ifEmpty { stringResource(R.string.scan_suspicious_short) }, Formatter.formatShortFileSize(context, entry.size)).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leading = { Icon(Icons.Rounded.BugReport, null, tint = MaterialTheme.colorScheme.error) },
                        modifier = Modifier.clickable { onPick(entry) },
                    )
                }
            }
        }
    }
}
