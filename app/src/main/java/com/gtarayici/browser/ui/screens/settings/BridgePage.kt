package com.gtarayici.browser.ui.screens.settings

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.bridge.BridgeEvent
import com.gtarayici.browser.bridge.BridgeManager
import com.gtarayici.browser.bridge.BridgeMessages
import com.gtarayici.browser.bridge.BridgeOptions
import com.gtarayici.browser.bridge.BridgeProblem
import com.gtarayici.browser.bridge.BridgeQuestion
import com.gtarayici.browser.bridge.BridgeScope
import com.gtarayici.browser.bridge.BridgeSession
import com.gtarayici.browser.bridge.BridgeStatus
import com.gtarayici.browser.bridge.PairingStep
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.ChoiceRow
import com.gtarayici.browser.ui.designsystem.InfoRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionContent
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.SegmentedRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.feedback.UiText
import java.text.DateFormat
import java.util.Date

private const val SERVER_GUIDE = "https://github.com/sata2500/G-Taray-c-/blob/main/tools/device-bridge/README.md"
private val HOURS = listOf(1, 2, 4, 8)

/** Köprünün kapanacağı pil yüzdeleri; 0: kapanmaz. */
private val BATTERY_LIMITS = listOf(0, 15, 20, 30)
private const val SHOWN_EVENTS = 50

/** Cihaz köprüsü: kurulum, seçenekler, bağlantı ve açık oturum tek sayfada; hangi aşamadaysa o görünür. */
@Composable
internal fun BridgePage(actions: SettingsActions) {
    val bridge = LocalContext.current.components.bridge
    val status by bridge.status.collectAsState()
    val paired by bridge.paired.collectAsState()
    val options by bridge.options.collectAsState()
    bridge.problem?.let {
        SectionCard(listOf { SectionContent { Text(problemText(it), style = MaterialTheme.typography.bodyLarge) } })
        return
    }
    when (val now = status) {
        is BridgeStatus.Off -> {
            Outcome(now)
            if (paired) Create(bridge, options, actions) else Setup(bridge)
        }
        is BridgeStatus.Pairing -> PairingCard(bridge, now.message)
        BridgeStatus.Preparing -> SectionCard(
            listOf {
                SectionContent {
                    Text(stringResource(R.string.bridge_preparing), style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = Spacing.lg))
                    StopButton(bridge)
                }
            },
        )
        is BridgeStatus.Waiting -> LinkCard(bridge, now.link)
        is BridgeStatus.Asking -> SectionCard(listOf { SectionContent { AskText(now.code, options) } })
        is BridgeStatus.Active -> Active(bridge, now, options)
    }
}

/** Ayarların girişindeki satırda görünen kısa durum. */
@Composable
internal fun bridgeStatusLabel(): String {
    val status by LocalContext.current.components.bridge.status.collectAsState()
    return stringResource(
        when (status) {
            is BridgeStatus.Active -> R.string.bridge_status_on
            is BridgeStatus.Waiting, is BridgeStatus.Asking -> R.string.bridge_status_waiting
            else -> R.string.bridge_summary
        },
    )
}

@Composable
private fun problemText(problem: BridgeProblem) = when (problem) {
    BridgeProblem.OLD_ANDROID -> stringResource(R.string.bridge_old_android)
    BridgeProblem.OLD_PATCH -> stringResource(R.string.bridge_old_patch, Build.VERSION.SECURITY_PATCH)
    BridgeProblem.NO_SERVER -> stringResource(R.string.bridge_no_server)
    BridgeProblem.NOT_PAIRED -> stringResource(R.string.bridge_not_paired)
    BridgeProblem.WIRELESS_OFF -> stringResource(R.string.bridge_wireless_off)
    BridgeProblem.NO_FIXED_PORT -> stringResource(R.string.bridge_no_fixed_port)
    BridgeProblem.OWN_SCREEN -> stringResource(R.string.bridge_own_screen_failed)
    BridgeProblem.OTHER -> stringResource(R.string.bridge_other_problem)
}

/** Son denemenin sonucu; sorun varsa ne yapılacağıyla birlikte. */
@Composable
private fun Outcome(status: BridgeStatus.Off) {
    val context = LocalContext.current
    val problem = status.problem
    val text = when {
        problem != null -> problemText(problem)
        else -> when (status.ended) {
            null, BridgeSession.End.STOPPED -> return
            BridgeSession.End.LOW_BATTERY -> stringResource(R.string.bridge_end_battery)
            BridgeSession.End.TOOL_LEFT -> stringResource(R.string.bridge_end_tool)
            BridgeSession.End.DENIED -> stringResource(R.string.bridge_end_denied)
            BridgeSession.End.ROOM_CLOSED -> stringResource(R.string.bridge_end_room)
            BridgeSession.End.UNREACHABLE -> stringResource(R.string.bridge_end_unreachable)
            BridgeSession.End.ERROR -> stringResource(R.string.bridge_end_error)
        }
    }
    SectionCard(
        listOf {
            SectionContent {
                Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (problem == BridgeProblem.WIRELESS_OFF) {
                    FilledTonalButton(onClick = { openDeveloperOptions(context) }, Modifier.padding(top = Spacing.md)) { Text(stringResource(R.string.bridge_open_developer)) }
                }
            }
        },
    )
}

@Composable
private fun Setup(bridge: BridgeManager) {
    val context = LocalContext.current
    SectionNote(stringResource(R.string.bridge_intro))
    SectionHeader(stringResource(R.string.bridge_setup_header))
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    listOf(R.string.bridge_setup_1, R.string.bridge_setup_2, R.string.bridge_setup_3, R.string.bridge_setup_4).forEachIndexed { i, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                            Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(stringResource(step), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    PairButton(bridge, R.string.bridge_pair_start)
                    OutlinedButton(onClick = { openDeveloperOptions(context) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_open_developer)) }
                }
            }
        },
    )
    NoWifi(bridge)
}

/** Wi‑Fi'si olmayanlar için: hata ayıklama bir bilgisayardan açılır, sonrası mobil veriyle sürer. */
@Composable
private fun NoWifi(bridge: BridgeManager) {
    SectionHeader(stringResource(R.string.bridge_no_wifi_header))
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_no_wifi_text), style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = bridge::useFixedPort, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_no_wifi_check)) }
                }
            }
        },
    )
}

/** Kod bildirime yazıldığı için bildirimler kapalıysa önce onlar açtırılır. */
@Composable
private fun PairButton(bridge: BridgeManager, label: Int) {
    val context = LocalContext.current
    Button(
        onClick = {
            if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                bridge.startPairing()
            } else {
                context.components.messenger.warning(UiText.res(R.string.bridge_notifications_off))
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(label)) }
}

@Composable
private fun PairingCard(bridge: BridgeManager, step: PairingStep) {
    val context = LocalContext.current
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_pair_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            when (step) {
                                PairingStep.WAITING -> R.string.bridge_pair_waiting
                                PairingStep.WORKING -> R.string.bridge_pair_working
                                PairingStep.WRONG_CODE -> R.string.bridge_pair_wrong
                                PairingStep.NOT_FOUND -> R.string.bridge_pair_not_found
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Button(onClick = { openDeveloperOptions(context) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_open_developer)) }
                    StopButton(bridge)
                }
            }
        },
    )
}

@Composable
private fun Create(bridge: BridgeManager, options: BridgeOptions, actions: SettingsActions) {
    val context = LocalContext.current
    val lock = context.components.appLock
    val authTitle = stringResource(R.string.bridge_auth_title)
    fun set(value: BridgeOptions) = bridge.setOptions(value)

    KeepRunning(bridge)
    SectionHeader(stringResource(R.string.bridge_scope_header))
    SectionCard(
        BridgeScope.entries.map<BridgeScope, @Composable () -> Unit> { scope ->
            { ChoiceRow(scopeTitle(scope), scope == options.scope, summary = scopeText(scope)) { set(options.copy(scope = scope)) } }
        } + if (options.scope == BridgeScope.CHOSEN_APPS) {
            listOf {
                SectionContent {
                    OutlinedTextField(
                        value = options.apps,
                        onValueChange = { set(options.copy(apps = it)) },
                        label = { Text(stringResource(R.string.bridge_apps_label)) },
                        placeholder = { Text(stringResource(R.string.bridge_apps_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            emptyList()
        },
    )

    SectionHeader(stringResource(R.string.bridge_screen_header))
    SectionCard(
        listOf(
            { SwitchRow(stringResource(R.string.bridge_own_screen), stringResource(R.string.bridge_own_screen_text), options.ownScreen, Icons.Rounded.Tab) { set(options.copy(ownScreen = it)) } },
            {
                SwitchRow(stringResource(R.string.bridge_marks), stringResource(R.string.bridge_marks_text), options.marks, Icons.Rounded.Visibility) { set(options.copy(marks = it)) }
            },
            { SwitchRow(stringResource(R.string.bridge_without_wifi), stringResource(R.string.bridge_without_wifi_text), options.withoutWifi, Icons.Rounded.WifiOff) { on ->
                set(options.copy(withoutWifi = on))
                if (!on) bridge.closeFixedPort()
            } },
            {
                SegmentedRow(stringResource(R.string.bridge_hours), null, Icons.Rounded.Schedule, HOURS.map { it to stringResource(R.string.bridge_hours_value, it) }, options.hours) { set(options.copy(hours = it)) }
            },
            {
                val off = stringResource(R.string.bridge_battery_off)
                SegmentedRow(
                    stringResource(R.string.bridge_battery_limit),
                    stringResource(R.string.bridge_battery_limit_text),
                    Icons.Rounded.BatteryAlert,
                    BATTERY_LIMITS.map { it to if (it == 0) off else stringResource(R.string.bridge_battery_value, it) },
                    options.batteryLimit,
                ) { set(options.copy(batteryLimit = it)) }
            },
        ),
    )

    SectionHeader(stringResource(R.string.bridge_server_header))
    val badServer = options.server.isNotBlank() && BridgeOptions.cleanServer(options.server) == null
    SectionCard(
        listOf {
            SectionContent {
                OutlinedTextField(
                    value = options.server,
                    onValueChange = { set(options.copy(server = it.trim())) },
                    label = { Text(stringResource(R.string.bridge_server_label)) },
                    placeholder = { Text(stringResource(R.string.bridge_server_hint)) },
                    singleLine = true,
                    isError = badServer,
                    supportingText = { Text(stringResource(if (badServer) R.string.bridge_server_bad else R.string.bridge_server_text)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { actions.onOpenUrl(SERVER_GUIDE) }) { Text(stringResource(R.string.bridge_server_how)) }
            }
        },
    )

    Button(
        onClick = {
            val activity = context as? FragmentActivity
            // En geniş izin, telefonu elinde tutan herkesin iki dokunuşla verebileceği bir şey olmasın.
            if (options.scope == BridgeScope.WHOLE_PHONE && activity != null && lock.canLock(context)) {
                lock.lock(LOCK_KEY)
                lock.authenticate(activity, LOCK_KEY, authTitle) { ok -> if (ok) bridge.start() }
            } else {
                bridge.start()
            }
        },
        enabled = options.server.isNotBlank() && !badServer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.lg),
    ) { Text(stringResource(R.string.bridge_create)) }
    SectionNote(stringResource(R.string.bridge_create_note))

    SectionCard(
        listOf(
            { InfoRow(stringResource(R.string.bridge_paired), stringResource(R.string.bridge_paired_text), Icons.Rounded.PhonelinkSetup) },
            { SettingRow(SettingItem.Action(stringResource(R.string.bridge_pair_again), null, Icons.Rounded.DeveloperMode) { bridge.startPairing() }) },
        ),
        Modifier.padding(top = Spacing.lg),
    )
}

private const val LOCK_KEY = "bridge"

/** Pil kısıtlaması tarayıcıyı arka planda durdurup köprüyü koparabilir; izin verilmediyse istenir. */
@Composable
private fun KeepRunning(bridge: BridgeManager) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(bridge.runsInBackground()) }
    LifecycleResumeEffect(bridge) {
        allowed = bridge.runsInBackground()
        onPauseOrDispose {}
    }
    if (allowed) return
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_battery), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.bridge_battery_text), style = MaterialTheme.typography.bodyLarge)
                    FilledTonalButton(onClick = { askToKeepRunning(context) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_battery_allow)) }
                }
            }
        },
        Modifier.padding(bottom = Spacing.lg),
    )
}

// Mağazada yayınlanmayan, kullanıcının elle başlattığı uzun bir oturum: istisna tam bunun için.
@SuppressLint("BatteryLife")
private fun askToKeepRunning(context: Context) {
    val app = "package:${context.packageName}".toUri()
    try {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
    }
}

@Composable
private fun LinkCard(bridge: BridgeManager, link: String) {
    val context = LocalContext.current
    val shareText = stringResource(R.string.bridge_share_text, link)
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_waiting), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.bridge_waiting_text), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        link,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Button(onClick = { copyText(context, shareText) }, Modifier.weight(1f)) { Text(stringResource(R.string.bridge_copy)) }
                        FilledTonalButton(
                            onClick = {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText), null))
                            },
                            Modifier.weight(1f),
                        ) { Text(stringResource(R.string.bridge_share)) }
                    }
                    TextButton(onClick = { copyText(context, link) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_copy_link)) }
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    StopButton(bridge)
                }
            }
        },
    )
}

@Composable
private fun Active(bridge: BridgeManager, status: BridgeStatus.Active, options: BridgeOptions) {
    val events by bridge.events.collectAsState()
    val watching by bridge.watching.collectAsState()
    val question by bridge.messages.question.collectAsState()
    question?.let { QuestionCard(it) { answer -> bridge.messages.answer(it.id, answer) } }
    val end = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.until))
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_active), style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (status.online) stringResource(R.string.bridge_active_text, scopeTitle(options.scope), end) else stringResource(R.string.bridge_active_offline),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Text(
                        stringResource(if (status.ownScreen) R.string.bridge_active_own_screen else R.string.bridge_active_main_screen),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val switching by bridge.switching.collectAsState()
                    OutlinedButton(onClick = { bridge.useOwnScreen(!status.ownScreen) }, enabled = !switching, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (status.ownScreen) R.string.bridge_to_main else R.string.bridge_to_own))
                    }
                    if (status.ownScreen && options.marks && !watching) {
                        FilledTonalButton(onClick = bridge::showWatcher, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_watch_show)) }
                    }
                    Button(onClick = bridge::stop, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_stop)) }
                }
            }
        },
    )
    SectionHeader(stringResource(R.string.bridge_events))
    if (events.isEmpty()) SectionNote(stringResource(R.string.bridge_events_empty)) else SectionCard(events.take(SHOWN_EVENTS).map { event -> { EventRow(event) } })
}

/** Aracın sorusu: seçeneklerden biri seçilir ya da yanıt yazılır. */
@Composable
private fun QuestionCard(question: BridgeQuestion, onAnswer: (String) -> Unit) {
    var typed by remember(question.id) { mutableStateOf("") }
    SectionCard(
        listOf {
            SectionContent {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(stringResource(R.string.bridge_question_title), style = MaterialTheme.typography.titleMedium)
                    Text(question.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    question.options.forEach { option -> FilledTonalButton(onClick = { onAnswer(option) }, Modifier.fillMaxWidth()) { Text(option) } }
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it.take(BridgeMessages.MAX_ANSWER) },
                        label = { Text(stringResource(R.string.bridge_question_hint)) },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { onAnswer(typed) }, Modifier.fillMaxWidth(), enabled = typed.isNotBlank()) { Text(stringResource(R.string.bridge_question_send)) }
                }
            }
        },
        Modifier.padding(bottom = Spacing.lg),
    )
}

@Composable
private fun EventRow(event: BridgeEvent) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Icon(
            if (event.allowed) Icons.Rounded.CheckCircle else Icons.Rounded.Block,
            if (event.allowed) null else stringResource(R.string.bridge_event_denied),
            tint = if (event.allowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Text(event.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(event.at)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StopButton(bridge: BridgeManager) {
    OutlinedButton(onClick = bridge::stop, Modifier.fillMaxWidth()) { Text(stringResource(R.string.bridge_stop)) }
}

@Composable
private fun AskText(code: String, options: BridgeOptions) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(stringResource(R.string.bridge_ask_text), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.bridge_ask_code), style = MaterialTheme.typography.bodyMedium)
        Text(code, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.bridge_ask_scope, scopeTitle(options.scope)), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        if (options.scope == BridgeScope.WHOLE_PHONE) {
            Text(scopeText(options.scope), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Text(stringResource(R.string.bridge_ask_time, options.hours), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Araç bağlanınca, tarayıcıda hangi sayfa açık olursa olsun çıkan izin penceresi. Dışına dokunmak yanıt sayılmaz. */
@Composable
fun BridgeAskDialog() {
    val bridge = LocalContext.current.components.bridge
    val status by bridge.status.collectAsState()
    val options by bridge.options.collectAsState()
    val code = (status as? BridgeStatus.Asking)?.code ?: return
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Rounded.PhonelinkSetup, null) },
        title = { Text(stringResource(R.string.bridge_ask_title)) },
        text = { AskText(code, options) },
        confirmButton = { TextButton(onClick = { bridge.answer(true) }) { Text(stringResource(R.string.bridge_allow)) } },
        dismissButton = { TextButton(onClick = { bridge.answer(false) }) { Text(stringResource(R.string.bridge_deny)) } },
    )
}

@Composable
private fun scopeTitle(scope: BridgeScope) = stringResource(
    when (scope) {
        BridgeScope.DEBUG_APP -> R.string.bridge_scope_debug
        BridgeScope.CHOSEN_APPS -> R.string.bridge_scope_apps
        BridgeScope.WHOLE_PHONE -> R.string.bridge_scope_phone
    },
)

@Composable
private fun scopeText(scope: BridgeScope) = stringResource(
    when (scope) {
        BridgeScope.DEBUG_APP -> R.string.bridge_scope_debug_text
        BridgeScope.CHOSEN_APPS -> R.string.bridge_scope_apps_text
        BridgeScope.WHOLE_PHONE -> R.string.bridge_scope_phone_text
    },
)

private fun copyText(context: Context, text: String) {
    val clip = ClipData.newPlainText("G-Tarayıcı", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    context.components.messenger.success(UiText.res(R.string.bridge_copied))
}

/** Doğrudan "Kablosuz hata ayıklama" satırına götürür; olmazsa genel ayarlar açılır. */
private fun openDeveloperOptions(context: Context) {
    val key = "toggle_adb_wireless"
    val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", key)
        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", key) })
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
