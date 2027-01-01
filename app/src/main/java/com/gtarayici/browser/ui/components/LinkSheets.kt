package com.gtarayici.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.links.ExternalApps
import com.gtarayici.browser.reflex.ApkFacts
import com.gtarayici.browser.reflex.ApkVerdict
import com.gtarayici.browser.reflex.FileRisk
import com.gtarayici.browser.reflex.LinkRisk
import com.gtarayici.browser.reflex.ReflexGuard
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** Bağlantı açılmadan önce sorulan sorular: şüpheli adres uyarısı ve "uygulamada açılsın mı?". */
@Composable
fun LinkSheets(tabId: String) {
    val components = LocalContext.current.components
    val warnings by components.reflexGuard.warnings.collectAsState()
    val prompt by components.externalApps.prompt.collectAsState()
    val warning = warnings[tabId]
    if (warning != null) {
        LinkWarningSheet(warning, onBack = { components.reflexGuard.goBack(warning) }, onProceed = { components.reflexGuard.proceed(warning) })
        return
    }
    prompt?.takeIf { it.tabId == tabId }?.let { AppLinkSheet(it, components.externalApps) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuestionSheet(
    icon: ImageVector,
    title: String,
    onDismiss: () -> Unit,
    iconContainer: Color = MaterialTheme.colorScheme.primaryContainer,
    iconContent: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = Spacing.xl, end = Spacing.xl, bottom = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Surface(shape = CircleShape, color = iconContainer, contentColor = iconContent) {
                Icon(icon, null, Modifier.padding(Spacing.lg).size(32.dp))
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            content()
        }
    }
}

@Composable
private fun Body(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

/** Adres kutusu: açılacak sitenin adı açıkça görünsün. */
@Composable
private fun AddressPill(text: String) = Surface(shape = AppShape.lg, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 2,
        overflow = TextOverflow.StartEllipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
    )
}

@Composable
private fun AppLinkSheet(prompt: ExternalApps.Prompt, apps: ExternalApps) {
    var always by remember(prompt) { mutableStateOf(false) }
    val title = when {
        prompt.install -> stringResource(R.string.applink_title_install)
        prompt.appName.isNotBlank() -> stringResource(R.string.applink_title, prompt.appName)
        else -> stringResource(R.string.applink_title_any)
    }
    QuestionSheet(Icons.AutoMirrored.Rounded.Launch, title, onDismiss = { apps.dismiss(prompt) }) {
        Body(
            stringResource(
                when {
                    prompt.private -> R.string.applink_text_private
                    prompt.install -> R.string.applink_text_install
                    else -> R.string.applink_text
                },
            ),
        )
        // Gizli sekmede uygulama hangi sayfaya bakıldığını öğrenir: orada her seferinde sorulur.
        if (!prompt.private && prompt.packageName != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = always, role = Role.Checkbox, onValueChange = { always = it }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Checkbox(checked = always, onCheckedChange = null)
                Text(stringResource(R.string.applink_always), Modifier.padding(start = Spacing.sm))
            }
        }
        Button(onClick = { apps.accept(prompt, always) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(if (prompt.install) R.string.applink_open_store else R.string.applink_open))
        }
        TextButton(onClick = { apps.decline(prompt) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(if (prompt.webUrl != null) R.string.applink_stay else R.string.action_cancel))
        }
    }
}

@Composable
private fun LinkWarningSheet(warning: ReflexGuard.Warning, onBack: () -> Unit, onProceed: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    QuestionSheet(
        Icons.Rounded.GppMaybe,
        stringResource(R.string.reflex_warning_title),
        onDismiss = onBack,
        iconContainer = colors.errorContainer,
        iconContent = colors.onErrorContainer,
    ) {
        AddressPill(warning.host)
        val brand = warning.risk.brand.orEmpty()
        Body(
            when (warning.risk.reason) {
                LinkRisk.Reason.HIDDEN_ADDRESS -> stringResource(R.string.reflex_risk_hidden, warning.host)
                LinkRisk.Reason.MIXED_LETTERS -> stringResource(R.string.reflex_risk_mixed)
                LinkRisk.Reason.LOOKALIKE -> stringResource(R.string.reflex_risk_lookalike, brand)
                LinkRisk.Reason.BORROWED_NAME -> stringResource(R.string.reflex_risk_borrowed, brand)
                LinkRisk.Reason.LISTED -> stringResource(R.string.reflex_risk_listed)
            },
        )
        Text(stringResource(R.string.reflex_warning_question), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.errpage_back)) }
        TextButton(onClick = onProceed, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.reflex_open_anyway), color = colors.error)
        }
    }
}

/** Uygulama dosyası kurulmadan önce: kimin uygulaması, neleri isteyecek. */
@Composable
fun ApkCheckSheet(facts: ApkFacts?, verdict: ApkVerdict, onInstall: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val danger = verdict.level == ApkVerdict.Level.DANGER
    QuestionSheet(
        if (danger) Icons.Rounded.GppMaybe else Icons.Rounded.Android,
        stringResource(
            when (verdict.level) {
                ApkVerdict.Level.DANGER -> R.string.apk_danger
                ApkVerdict.Level.CAREFUL -> R.string.apk_careful
                ApkVerdict.Level.CALM -> R.string.apk_calm
            },
        ),
        onDismiss = onDismiss,
        iconContainer = if (danger) colors.errorContainer else colors.primaryContainer,
        iconContent = if (danger) colors.onErrorContainer else colors.onPrimaryContainer,
    ) {
        facts?.let { AddressPill("${it.name}\n${it.packageName}") }
        verdict.findings.forEach { finding ->
            Body(
                "• " + stringResource(
                    when (finding) {
                        ApkVerdict.Finding.OTHER_OWNER -> R.string.apk_other_owner
                        ApkVerdict.Finding.FAKE_NAME -> R.string.apk_fake_name
                        ApkVerdict.Finding.CONTROL -> R.string.apk_control
                        ApkVerdict.Finding.DEVICE_ADMIN -> R.string.apk_admin
                        ApkVerdict.Finding.READ_NOTIFICATIONS -> R.string.apk_notifications
                        ApkVerdict.Finding.SMS -> R.string.apk_sms
                        ApkVerdict.Finding.CALLS -> R.string.apk_calls
                        ApkVerdict.Finding.OVERLAY -> R.string.apk_overlay
                        ApkVerdict.Finding.INSTALLER -> R.string.apk_installer
                        ApkVerdict.Finding.UNREADABLE -> R.string.apk_unreadable
                    },
                ),
            )
        }
        if (verdict.findings.isEmpty()) Body(stringResource(R.string.apk_nothing))
        if (danger) {
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apk_cancel)) }
            TextButton(onClick = onInstall, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apk_anyway), color = colors.error) }
        } else {
            Button(onClick = onInstall, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.apk_install)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

/** İndirme penceresinde: dosya bir uygulama ya da programsa ne olduğu ve neye dikkat edileceği. */
@Composable
fun FileRiskNotice(fileName: String, mime: String?, url: String) {
    val components = LocalContext.current.components
    val enabled by components.settings.linkGuard.collectAsState()
    val risk = remember(fileName, mime, url) { FileRisk.of(fileName, mime, url, components.dangerList.contains(UrlInput.host(url))) } ?: return
    if (!enabled) return
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = AppShape.lg,
        color = if (risk.severe) colors.errorContainer else colors.tertiaryContainer,
        contentColor = if (risk.severe) colors.onErrorContainer else colors.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen),
    ) {
        Row(Modifier.padding(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (risk.severe) Icons.Rounded.Warning else Icons.Rounded.Android, null)
            Column(Modifier.padding(start = Spacing.md)) {
                Text(
                    stringResource(if (risk.severe) R.string.reflex_file_severe else R.string.reflex_file_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(
                        when (risk.kind) {
                            FileRisk.Kind.APP -> R.string.reflex_file_app
                            FileRisk.Kind.DISGUISED -> R.string.reflex_file_disguised
                            FileRisk.Kind.UNSAFE_SOURCE -> R.string.reflex_file_unsafe
                            FileRisk.Kind.LISTED_SOURCE -> R.string.reflex_file_listed
                            FileRisk.Kind.PROGRAM -> R.string.reflex_file_program
                        },
                        UrlInput.host(url),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
