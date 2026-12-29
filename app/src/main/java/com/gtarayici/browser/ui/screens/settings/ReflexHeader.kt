package com.gtarayici.browser.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.ReflexLevel
import com.gtarayici.browser.reflex.ReflexPreset
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.Spacing
import java.text.NumberFormat

/** Reflex sayfasının başı: koruma ne durumda, bugüne kadar ne yaptı, eksik varsa tek dokunuşla tamamlama. */
@Composable
internal fun ReflexHeader() {
    val components = LocalContext.current.components
    val settings = components.settings
    val strict by settings.strictTracking.collectAsState()
    val guard by settings.linkGuard.collectAsState()
    val https by settings.httpsOnly.collectAsState()
    val gpc by settings.globalPrivacyControl.collectAsState()
    val cookies by settings.cookieBannerReject.collectAsState()
    val adBlocker by components.extensions.adBlocker.collectAsState()
    val totals by components.reflexStats.totals.collectAsState()
    // Engelleyicinin durumu daha okunmadıysa eksik sayılmaz (sayfa açılırken yanlış uyarı görünmesin).
    val ads = adBlocker?.let { it.installed && it.enabled } ?: true
    val layers = listOf(strict, ads, guard, https, cookies, gpc)
    val level = ReflexLevel.of(layers)
    val full = level == ReflexLevel.FULL
    val colors = MaterialTheme.colorScheme
    val container = if (full) colors.primaryContainer else colors.tertiaryContainer
    val content = if (full) colors.onPrimaryContainer else colors.onTertiaryContainer

    Surface(
        shape = AppShape.xl,
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm),
    ) {
        Column(Modifier.padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = content, contentColor = container) {
                    Icon(if (full) Icons.Rounded.GppGood else Icons.Rounded.GppMaybe, null, Modifier.padding(Spacing.md).size(32.dp))
                }
                Column(Modifier.padding(start = Spacing.lg)) {
                    Text(
                        stringResource(
                            when (level) {
                                ReflexLevel.FULL -> R.string.reflex_level_full
                                ReflexLevel.PARTIAL -> R.string.reflex_level_partial
                                ReflexLevel.LOW -> R.string.reflex_level_low
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(stringResource(R.string.reflex_layers, layers.count { it }, layers.size), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(stringResource(R.string.reflex_intro), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xl)) {
                Count(totals.trackers, stringResource(R.string.reflex_count_trackers))
                Count(totals.warnings, stringResource(R.string.reflex_count_warnings))
            }
            Presets()
            if (!full) {
                Button(onClick = {
                    settings.setStrictTracking(true)
                    settings.setLinkGuard(true)
                    settings.setHttpsOnly(true)
                    settings.setCookieBannerReject(true)
                    settings.setGlobalPrivacyControl(true)
                    components.applyPrivacySettings()
                    if (!ads) components.extensions.enableAdBlocker()
                }) { Text(stringResource(R.string.reflex_enable_all)) }
            }
        }
    }
}

/** Hazır düzeyler; ayarlar tek tek değiştirildiyse hiçbiri seçili görünmez. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Presets() {
    val components = LocalContext.current.components
    val settings = components.settings
    val basics = listOf(
        settings.strictTracking.collectAsState().value, settings.linkGuard.collectAsState().value, settings.httpsOnly.collectAsState().value,
        settings.globalPrivacyControl.collectAsState().value, settings.cookieBannerReject.collectAsState().value,
    ).all { it }
    val current = ReflexPreset.of(
        basics, settings.fingerprintGuard.collectAsState().value, settings.localNetworkGuard.collectAsState().value, settings.shortReferrer.collectAsState().value,
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.reflex_preset_title), style = MaterialTheme.typography.titleSmall)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ReflexPreset.entries.forEach { preset ->
                androidx.compose.material3.FilterChip(
                    selected = preset == current,
                    onClick = {
                        settings.setStrictTracking(true)
                        settings.setLinkGuard(true)
                        settings.setHttpsOnly(true)
                        settings.setCookieBannerReject(true)
                        settings.setGlobalPrivacyControl(true)
                        settings.setFingerprintGuard(preset.fingerprint)
                        settings.setLocalNetworkGuard(preset.localNetwork)
                        settings.setShortReferrer(preset.shortReferrer)
                        components.applyPrivacySettings()
                    },
                    label = {
                        Text(
                            stringResource(
                                when (preset) {
                                    ReflexPreset.BALANCED -> R.string.reflex_preset_balanced
                                    ReflexPreset.STRONG -> R.string.reflex_preset_strong
                                    ReflexPreset.MAXIMUM -> R.string.reflex_preset_max
                                },
                            ),
                        )
                    },
                )
            }
        }
        Text(
            stringResource(
                when (current) {
                    ReflexPreset.BALANCED -> R.string.reflex_preset_balanced_text
                    ReflexPreset.STRONG -> R.string.reflex_preset_strong_text
                    ReflexPreset.MAXIMUM -> R.string.reflex_preset_max_text
                    null -> R.string.reflex_preset_custom_text
                },
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Count(value: Long, label: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(NumberFormat.getIntegerInstance().format(value), style = MaterialTheme.typography.headlineSmall)
    Text(label, style = MaterialTheme.typography.labelMedium)
}
