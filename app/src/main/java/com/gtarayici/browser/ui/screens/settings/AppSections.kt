package com.gtarayici.browser.ui.screens.settings

import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.BuildConfig
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.settings.BatterySaverMode
import com.gtarayici.browser.settings.DataSaverMode
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.update.UpdateState
import mozilla.components.concept.engine.Engine

// Veri ve depolama, yardım ve hakkında sayfaları.

@Composable
internal fun dataSaverLabel(mode: DataSaverMode) = stringResource(
    when (mode) {
        DataSaverMode.OFF -> R.string.data_saver_off
        DataSaverMode.AUTO -> R.string.opt_saver_auto
        DataSaverMode.ON -> R.string.data_saver_on
    },
)

@Composable
internal fun storageSections(actions: SettingsActions): List<SettingSection> {
    val context = LocalContext.current
    val components = context.components
    val settings = components.settings
    val mode by settings.dataSaver.collectAsState()
    val images by settings.dataSaverBlockImages.collectAsState()
    val battery by settings.batterySaver.collectAsState()
    val saving by components.batterySaver.active.collectAsState()
    val cacheSize by settings.cacheSize.collectAsState()
    val smart by settings.smartCache.collectAsState()
    val saved by components.cacheStats.totals.collectAsState()
    val link by components.dataSaver.link.collectAsState()
    // Önbellek boyutu temizlemeden sonra yeniden ölçülsün diye sürüm sayacı.
    var cacheVersion by remember { mutableIntStateOf(0) }
    val cacheBytes by produceState<Long?>(null, cacheVersion) { value = components.dataSaver.cacheBytes() }
    return listOf(
        SettingSection(
            stringResource(R.string.settings_data_saver),
            listOfNotNull(
                SettingItem.Segments(
                    stringResource(R.string.settings_data_saver),
                    stringResource(R.string.opt_saver_summary),
                    Icons.Rounded.DataSaverOn,
                    DataSaverMode.entries.map { it to dataSaverLabel(it) },
                    mode,
                ) { settings.setDataSaver(it) },
                if (mode != DataSaverMode.OFF) {
                    SettingItem.Toggle(stringResource(R.string.settings_data_saver_images), stringResource(R.string.settings_data_saver_images_summary), Icons.Rounded.HideImage, images) {
                        settings.setDataSaverBlockImages(it)
                    }
                } else null,
                SettingItem.Info(stringResource(R.string.data_saver_connection), connectionLabel(link), Icons.Rounded.NetworkCheck),
            ),
        ),
        SettingSection(
            stringResource(R.string.battery_saver),
            listOf(
                SettingItem.Segments(
                    stringResource(R.string.battery_saver),
                    stringResource(if (saving) R.string.battery_saver_active else R.string.battery_saver_summary),
                    Icons.Rounded.BatterySaver,
                    BatterySaverMode.entries.map {
                        it to stringResource(
                            when (it) {
                                BatterySaverMode.OFF -> R.string.data_saver_off
                                BatterySaverMode.AUTO -> R.string.opt_saver_auto
                                BatterySaverMode.ON -> R.string.data_saver_on
                            },
                        )
                    },
                    battery,
                ) { settings.setBatterySaver(it) },
            ),
            note = stringResource(R.string.battery_saver_note),
        ),
        SettingSection(
            stringResource(R.string.smart_cache_section),
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.smart_cache), stringResource(R.string.smart_cache_summary), Icons.Rounded.Bolt, smart) { settings.setSmartCache(it) },
                if (saved.files > 0) {
                    SettingItem.Info(
                        stringResource(R.string.smart_cache_stats, saved.percent),
                        stringResource(R.string.smart_cache_stats_summary, saved.hits, saved.files, Formatter.formatShortFileSize(context, saved.bytes)),
                        Icons.Rounded.Speed,
                    )
                } else null,
                SettingItem.Choice(stringResource(R.string.settings_cache_size), cacheSizeLabel(cacheSize), Icons.Rounded.Storage) { actions.open(SettingsDialog.CACHE_SIZE) },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_delete),
            listOf(
                SettingItem.Choice(
                    stringResource(R.string.settings_history_keep),
                    historyKeepLabel(settings.historyKeep.collectAsState().value),
                    Icons.Rounded.History,
                ) { actions.open(SettingsDialog.HISTORY_KEEP) },
                SettingItem.Action(stringResource(R.string.settings_clear_data), stringResource(R.string.settings_clear_data_summary), Icons.Rounded.CleaningServices) {
                    actions.open(SettingsDialog.CLEAR_DATA)
                },
                SettingItem.Action(
                    stringResource(R.string.settings_cache_clear),
                    cacheBytes?.let { stringResource(R.string.settings_cache_clear_summary, Formatter.formatShortFileSize(context, it)) },
                    Icons.Rounded.DeleteSweep,
                ) {
                    components.engine.clearData(
                        Engine.BrowsingData.allCaches(),
                        onSuccess = {
                            cacheVersion++
                            components.cacheStats.reset()
                            components.messenger.success(UiText.res(R.string.settings_cache_cleared))
                        },
                    )
                },
            ),
        ),
    )
}

@Composable
internal fun helpSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val log by settings.diagnosticsLog.collectAsState()
    val crash by settings.crashPrompt.collectAsState()
    // Kayıt satır sayısı: temizleme/geri alma sonrası yeniden okunsun diye sürüm sayacı.
    var logVersion by remember { mutableIntStateOf(0) }
    val lines = remember(logVersion, log) { Diagnostics.lineCount() }
    return listOf(
        SettingSection(
            stringResource(R.string.section_help),
            listOf(
                SettingItem.Action(stringResource(R.string.guide_title), stringResource(R.string.guide_summary), Icons.Rounded.Lightbulb, opensPage = true, onClick = actions.onGuide),
                SettingItem.Action(stringResource(R.string.report_title), stringResource(R.string.report_summary), Icons.Rounded.ReportProblem, opensPage = true, onClick = actions.onReport),
            ),
        ),
        SettingSection(
            stringResource(R.string.diag_section_log),
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.diag_log_enabled), stringResource(R.string.diag_log_enabled_summary), Icons.AutoMirrored.Rounded.ReceiptLong, log) {
                    settings.setDiagnosticsLog(it)
                },
                SettingItem.Toggle(stringResource(R.string.diag_crash_prompt), stringResource(R.string.diag_crash_prompt_summary), Icons.Rounded.BugReport, crash) { settings.setCrashPrompt(it) },
                SettingItem.Action(stringResource(R.string.diag_view), stringResource(R.string.diag_view_summary, lines), Icons.Rounded.Code) { actions.open(SettingsDialog.LOG) },
                if (lines > 0) {
                    SettingItem.Action(stringResource(R.string.diag_clear), null, Icons.Rounded.DeleteSweep) {
                        val removed = Diagnostics.clear()
                        logVersion++
                        components.messenger.undoable(UiText.res(R.string.diag_cleared), "tanilama-temizle") {
                            Diagnostics.restore(removed)
                            logVersion++
                        }
                    }
                } else null,
            ),
        ),
    )
}

/** Güncelleme durumu; [idle] henüz denetlenmemişken gösterilecek metindir. */
@Composable
internal fun updateLabel(idle: String): String {
    val updater = LocalContext.current.components.updater
    val state by updater.state.collectAsState()
    return when (val now = state) {
        UpdateState.Checking -> stringResource(R.string.update_checking)
        UpdateState.UpToDate -> stringResource(R.string.update_up_to_date, updater.currentVersion)
        is UpdateState.Available -> stringResource(R.string.update_title, now.release.version)
        is UpdateState.Downloading -> stringResource(R.string.update_downloading, now.release.version)
        else -> idle
    }
}

@Composable
internal fun aboutSections(): List<SettingSection> {
    val components = LocalContext.current.components
    val auto by components.settings.autoUpdateCheck.collectAsState()
    return listOf(
        SettingSection(
            stringResource(R.string.settings_updates),
            listOf(
                SettingItem.Action(
                    stringResource(R.string.update_check),
                    updateLabel(stringResource(R.string.update_check_summary, components.updater.currentVersion)),
                    Icons.Rounded.SystemUpdate,
                ) { components.updater.check() },
                SettingItem.Toggle(stringResource(R.string.update_auto), stringResource(R.string.update_auto_summary), Icons.Rounded.Autorenew, auto) { components.settings.setAutoUpdateCheck(it) },
            ),
        ),
        SettingSection(
            stringResource(R.string.settings_about),
            listOf(
                SettingItem.Info(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME, Icons.Rounded.Info),
                SettingItem.Info(stringResource(R.string.settings_engine), "GeckoView ${org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION}", Icons.Rounded.Language),
                SettingItem.Info(stringResource(R.string.settings_license), stringResource(R.string.settings_license_value), Icons.Rounded.Code),
            ),
        ),
    )
}
