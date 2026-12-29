package com.gtarayici.browser.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.FilterAlt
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.FingerprintGuard
import com.gtarayici.browser.reflex.ReflexLevel
import com.gtarayici.browser.reflex.ReflexPreset
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.ChoiceRow
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.Size
import com.gtarayici.browser.ui.designsystem.Spacing
import java.text.NumberFormat

/** Korumaların şu anki hali; giriş kartı ve Reflex sayfası aynı bilgiden çizilir. */
internal class ReflexState(
    /** Temel korumalar: kısa adı ve açık mı. */
    val layers: List<Pair<Int, Boolean>>,
    val preset: ReflexPreset?,
    /** Alt sayfalardaki korumaların açık/kapalı durumu. */
    val pages: Map<SettingsPage, List<Boolean>>,
    val trackers: Long,
    val warnings: Long,
    val applyPreset: (ReflexPreset) -> Unit,
    val enableAll: () -> Unit,
) {
    val level = ReflexLevel.of(layers.map { it.second })
}

@Composable
internal fun rememberReflexState(): ReflexState {
    val components = LocalContext.current.components
    val settings = components.settings
    val strict by settings.strictTracking.collectAsState()
    val guard by settings.linkGuard.collectAsState()
    val https by settings.httpsOnly.collectAsState()
    val gpc by settings.globalPrivacyControl.collectAsState()
    val cookies by settings.cookieBannerReject.collectAsState()
    val fingerprint by settings.fingerprintGuard.collectAsState()
    val localNetwork by settings.localNetworkGuard.collectAsState()
    val referrer by settings.shortReferrer.collectAsState()
    val cleanLinks by settings.cleanLinks.collectAsState()
    val adBlocker by components.extensions.adBlocker.collectAsState()
    val totals by components.reflexStats.totals.collectAsState()
    // Engelleyicinin durumu daha okunmadıysa eksik sayılmaz (sayfa açılırken yanlış uyarı görünmesin).
    val ads = adBlocker?.let { it.installed && it.enabled } ?: true

    fun basics() {
        settings.setStrictTracking(true)
        settings.setLinkGuard(true)
        settings.setHttpsOnly(true)
        settings.setCookieBannerReject(true)
        settings.setGlobalPrivacyControl(true)
    }
    return ReflexState(
        layers = listOf(
            R.string.layer_ads to ads,
            R.string.layer_trackers to strict,
            R.string.layer_cookies to cookies,
            R.string.layer_links to guard,
            R.string.layer_https to https,
            R.string.layer_gpc to gpc,
        ),
        preset = ReflexPreset.of(strict && guard && https && gpc && cookies, fingerprint, localNetwork, referrer),
        pages = mapOf(
            SettingsPage.TRACKERS to listOf(ads, strict, cookies),
            SettingsPage.THREATS to listOf(guard, https, localNetwork),
            SettingsPage.IDENTITY to listOf(fingerprint != FingerprintGuard.OFF, gpc, referrer, cleanLinks),
        ),
        trackers = totals.trackers,
        warnings = totals.warnings,
        applyPreset = { preset ->
            basics()
            settings.setFingerprintGuard(preset.fingerprint)
            settings.setLocalNetworkGuard(preset.localNetwork)
            settings.setShortReferrer(preset.shortReferrer)
            components.applyPrivacySettings()
        },
        enableAll = {
            basics()
            components.applyPrivacySettings()
            if (!ads) components.extensions.enableAdBlocker()
        },
    )
}

/**
 * Reflex sayfası: önce durum, sonra tek kararlık düzey seçimi. Tek tek ayarlamak isteyenler için korumalar üç konuya
 * ayrılmış alt sayfalardadır.
 */
@Composable
internal fun ReflexPage(state: ReflexState, actions: SettingsActions) {
    val filters by LocalContext.current.components.myFilters.saved.collectAsState()
    ReflexStatus(state)

    SectionHeader(stringResource(R.string.reflex_level_header))
    SectionCard(
        ReflexPreset.entries.map { preset ->
            {
                ChoiceRow(presetTitle(preset), preset == state.preset, summary = presetText(preset)) { state.applyPreset(preset) }
            }
        },
    )
    if (state.preset == null) SectionNote(stringResource(R.string.reflex_level_custom))

    SectionHeader(stringResource(R.string.reflex_details))
    SectionCard(
        state.pages.map<SettingsPage, List<Boolean>, @Composable () -> Unit> { (page, on) ->
            {
                val open = on.count { it }
                val summary = if (open == on.size) stringResource(R.string.reflex_all_on) else stringResource(R.string.reflex_some_on, open, on.size - open)
                NavRow(stringResource(page.title), summary, page.icon, hue = Color(page.hue)) { actions.goTo(page) }
            }
        } + {
            NavRow(
                stringResource(R.string.filters_title),
                if (filters.isEmpty()) stringResource(R.string.filters_summary_none) else pluralStringResource(R.plurals.filters_summary, filters.size, filters.size),
                Icons.Rounded.FilterAlt,
                hue = Color(SettingsPage.PRIVATE.hue),
                onClick = actions.onFilters,
            )
        },
    )

    SectionHeader(stringResource(R.string.reflex_related))
    SectionCard(
        listOf(SettingsPage.PRIVATE, SettingsPage.CONNECTION).map { page ->
            { NavRow(stringResource(page.title), stringResource(page.summary), page.icon, hue = Color(page.hue)) { actions.goTo(page) } }
        },
    )
}

/** Durum: korunuyor mu, neler kapalı, bugüne kadar ne yaptı. Eksik varsa tek düğmeyle tamamlanır. */
@Composable
private fun ReflexStatus(state: ReflexState) {
    ReflexSurface(state.level, onClick = null) { icon ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            icon()
            Column(Modifier.weight(1f)) {
                Text(levelTitle(state.level), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(layersText(state), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (state.level != ReflexLevel.FULL) Button(onClick = state.enableAll) { Text(stringResource(R.string.reflex_turn_on)) }
        Counts(state)
    }
}

/** Ayarların girişindeki büyük kart: tek bakışta durum, dokununca Reflex sayfası. */
@Composable
internal fun ReflexHero(state: ReflexState, onClick: () -> Unit) {
    ReflexSurface(state.level, onClick) { icon ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            icon()
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.reflex_title), style = MaterialTheme.typography.labelLarge)
                Text(levelTitle(state.level), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (state.level == ReflexLevel.FULL) listOfNotNull(
                        state.preset?.let { presetTitle(it) },
                        stringResource(R.string.reflex_blocked, number(state.trackers)).takeIf { state.trackers > 0 },
                    ).joinToString(" · ").ifEmpty { layersText(state) } else layersText(state),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
        }
    }
}

@Composable
private fun ReflexSurface(level: ReflexLevel, onClick: (() -> Unit)?, content: @Composable (icon: @Composable () -> Unit) -> Unit) {
    val full = level == ReflexLevel.FULL
    val colors = MaterialTheme.colorScheme
    val container = if (full) colors.primaryContainer else colors.tertiaryContainer
    val onContainer = if (full) colors.onPrimaryContainer else colors.onTertiaryContainer
    val modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.sm)
    val body = @Composable {
        Column(Modifier.padding(Spacing.lg + Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            content {
                Surface(shape = CircleShape, color = onContainer, contentColor = container) {
                    Icon(if (full) Icons.Rounded.GppGood else Icons.Rounded.GppMaybe, null, Modifier.padding(Spacing.md).size(Size.icon + Spacing.xs))
                }
            }
        }
    }
    if (onClick == null) Surface(modifier, AppShape.xl, container, onContainer) { body() }
    else Surface(onClick, modifier, shape = AppShape.xl, color = container, contentColor = onContainer) { body() }
}

@Composable
private fun Counts(state: ReflexState) {
    if (state.trackers == 0L && state.warnings == 0L) return
    Text(
        listOfNotNull(
            stringResource(R.string.reflex_blocked, number(state.trackers)),
            stringResource(R.string.reflex_warned, number(state.warnings)).takeIf { state.warnings > 0 },
        ).joinToString(" · "),
        style = MaterialTheme.typography.labelLarge,
    )
}

private fun number(value: Long): String = NumberFormat.getIntegerInstance().format(value)

@Composable
private fun levelTitle(level: ReflexLevel) = stringResource(
    when (level) {
        ReflexLevel.FULL -> R.string.reflex_state_full
        ReflexLevel.PARTIAL -> R.string.reflex_state_partial
        ReflexLevel.LOW -> R.string.reflex_state_low
    },
)

/** Kapalı olanların adı yazılır: sayı tek başına neyin eksik olduğunu söylemiyordu. */
@Composable
private fun layersText(state: ReflexState): String {
    val off = state.layers.filterNot { it.second }.map { stringResource(it.first) }
    return if (off.isEmpty()) stringResource(R.string.reflex_state_layers, state.layers.size) else stringResource(R.string.reflex_state_off, off.joinToString(", "))
}

@Composable
private fun presetTitle(preset: ReflexPreset) = stringResource(
    when (preset) {
        ReflexPreset.BALANCED -> R.string.reflex_preset_balanced
        ReflexPreset.STRONG -> R.string.reflex_preset_strong
        ReflexPreset.MAXIMUM -> R.string.reflex_preset_max
    },
)

@Composable
private fun presetText(preset: ReflexPreset) = stringResource(
    when (preset) {
        ReflexPreset.BALANCED -> R.string.reflex_level_balanced
        ReflexPreset.STRONG -> R.string.reflex_level_strong
        ReflexPreset.MAXIMUM -> R.string.reflex_level_max
    },
)
