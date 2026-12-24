package com.gtarayici.browser.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.gtarayici.browser.R
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.RowIcon
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState

/** Onay bekleyen indirme. [openExisting]: aynı adres daha önce indirildiyse İndirilenler'i açar. */
class DownloadPrompt(
    val fileName: String,
    val url: String,
    val size: Long,
    /** Şifreleme açıksa gizli sekmedeki indirme gizli kasaya gider. */
    val toVault: Boolean,
    val openExisting: (() -> Unit)?,
    val onAccept: () -> Unit,
    val onCancel: () -> Unit,
    val mime: String? = null,
)

/** "Dosya indirilsin mi?" penceresi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadConfirmSheet(prompt: DownloadPrompt) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = prompt.onCancel, sheetState = rememberFullSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                stringResource(R.string.download_confirm_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.xl),
            )
            ListRow(
                leading = { RowIcon(Icons.Rounded.FileDownload) },
                headline = { Text(prompt.fileName, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                supporting = {
                    Text(
                        listOfNotNull(
                            prompt.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
                                ?: stringResource(R.string.download_confirm_unknown_size),
                            UrlInput.host(prompt.url).ifBlank { null },
                            stringResource(R.string.vault_title).takeIf { prompt.toVault },
                        ).joinToString(" · "),
                    )
                },
            )
            FileRiskNotice(prompt.fileName, prompt.mime, prompt.url)
            prompt.openExisting?.let { open ->
                Surface(
                    shape = AppShape.lg,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen),
                ) {
                    Row(
                        Modifier.padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.xs, bottom = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Info, null)
                        Text(
                            stringResource(R.string.download_confirm_duplicate),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        )
                        TextButton(onClick = open) { Text(stringResource(R.string.download_confirm_show)) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.xl),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = prompt.onCancel) { Text(stringResource(R.string.action_cancel)) }
                Button(onClick = prompt.onAccept) {
                    Text(stringResource(if (prompt.openExisting != null) R.string.download_confirm_again else R.string.pd_download))
                }
            }
        }
    }
}
