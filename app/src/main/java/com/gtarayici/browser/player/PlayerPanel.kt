@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.gtarayici.browser.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import com.gtarayici.browser.R
import com.gtarayici.browser.player.sound.Equalizer
import com.gtarayici.browser.player.sound.PlayerSound
import com.gtarayici.browser.player.sound.VoiceMode

internal enum class PanelPage { MAIN, SPEED, QUALITY, TRACKS, SOUND, TIMER, CHAPTERS }

/** Panelin altındaki, oynatıcının açıldığı yere özgü işlemler (indir, sayfada izle...). */
internal class PlayerAction(val icon: ImageVector, val label: Int, val onClick: () -> Unit)

/** Seçilebilir kalite. */
internal class QualityOption(val label: String, val selected: Boolean, val onSelect: () -> Unit)

/** Dışarıdan yüklenen altyazılar ve seçimi. */
internal class SubtitleChoice(val list: List<Subtitle> = emptyList(), val chosen: Subtitle? = null, val cues: List<SubtitleCue> = emptyList(), val onChoose: (Subtitle?) -> Unit = {})

/** Oynatıcının ayar paneli: üst sayfa ve alt sayfaları. Yatay ekranda sağda, dikeyde altta durur. */
@Composable
internal fun PlayerPanel(
    state: PlayerState,
    page: PanelPage,
    onPage: (PanelPage) -> Unit,
    onClose: () -> Unit,
    qualities: List<QualityOption>,
    subtitles: SubtitleChoice,
    chapters: List<Chapter>,
    actions: List<PlayerAction>,
    video: Boolean,
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (page != PanelPage.MAIN) {
                IconButton(onClick = { onPage(PanelPage.MAIN) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            }
            Text(
                stringResource(
                    when (page) {
                        PanelPage.MAIN -> R.string.player_settings
                        PanelPage.SPEED -> R.string.player_speed
                        PanelPage.QUALITY -> R.string.player_quality
                        PanelPage.TRACKS -> R.string.player_tracks
                        PanelPage.SOUND -> R.string.player_sound
                        PanelPage.TIMER -> R.string.player_timer
                        PanelPage.CHAPTERS -> R.string.player_chapters
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp),
            )
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.action_close)) }
        }
        AnimatedContent(page, label = "panel") { shown ->
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp).padding(bottom = 8.dp)) {
                when (shown) {
                    PanelPage.MAIN -> MainPage(state, onPage, onClose, qualities, subtitles, actions, video)
                    PanelPage.SPEED -> SpeedPage(state)
                    PanelPage.QUALITY -> qualities.forEach { option -> Choice(option.label, option.selected) { option.onSelect(); onClose() } }
                    PanelPage.TRACKS -> TracksPage(state, subtitles)
                    PanelPage.SOUND -> SoundPage(state.sound)
                    PanelPage.TIMER -> {
                        Choice(stringResource(R.string.player_timer_off), state.timer == null) { state.startTimer(null); onClose() }
                        SleepTimer.entries.forEach { option -> Choice(timerLabel(option), state.timer == option) { state.startTimer(option); onClose() } }
                    }
                    PanelPage.CHAPTERS -> chapters.forEach { chapter ->
                        Choice(chapter.title, chapter == Chapters.at(chapters, state.position), time(chapter.startMs)) { state.seek(chapter.startMs); onClose() }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainPage(
    state: PlayerState,
    onPage: (PanelPage) -> Unit,
    onClose: () -> Unit,
    qualities: List<QualityOption>,
    subtitles: SubtitleChoice,
    actions: List<PlayerAction>,
    video: Boolean,
) {
    val sound by state.sound.settings.collectAsState()
    if (qualities.size > 1) {
        Entry(Icons.Rounded.HighQuality, R.string.player_quality, qualities.firstOrNull { it.selected }?.label.orEmpty()) { onPage(PanelPage.QUALITY) }
    }
    if (!state.live) Entry(Icons.Rounded.Speed, R.string.player_speed, speedLabel(state.speed)) { onPage(PanelPage.SPEED) }
    Entry(
        Icons.Rounded.GraphicEq,
        R.string.player_sound,
        stringResource(if (sound.voice != VoiceMode.OFF) voiceLabel(sound.voice) else if (sound.plain) R.string.player_sound_plain else R.string.player_sound_custom),
    ) { onPage(PanelPage.SOUND) }
    if (hasTracks(state, subtitles)) Entry(Icons.Rounded.ClosedCaption, R.string.player_tracks, "") { onPage(PanelPage.TRACKS) }
    Entry(Icons.Rounded.Bedtime, R.string.player_timer, state.timer?.let { timerLabel(it) } ?: stringResource(R.string.player_timer_off)) { onPage(PanelPage.TIMER) }
    if (!state.live) {
        val from = state.loopStart
        val to = state.loopEnd
        Entry(
            Icons.Rounded.RepeatOne,
            R.string.player_ab,
            when {
                from == null -> stringResource(R.string.player_ab_start)
                to == null -> stringResource(R.string.player_ab_end, time(from))
                else -> "${time(from)} – ${time(to)}"
            },
            chevron = false,
        ) { state.nextLoopPoint() }
        SwitchEntry(Icons.Rounded.Repeat, R.string.player_loop, null, state.loop) { state.toggleLoop() }
    }
    actions.forEach { action -> Entry(action.icon, action.label, "", chevron = false) { onClose(); action.onClick() } }
}

@Composable
private fun SpeedPage(state: PlayerState) {
    Text(speedLabel(state.speed), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
    Slider(
        value = state.speed,
        onValueChange = { state.changeSpeed(Math.round(it * 20) / 20f) },
        valueRange = 0.25f..4f,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
    Chips(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f).map { speed -> Triple(speedLabel(speed), state.speed == speed) { state.changeSpeed(speed) } })
    Hint(R.string.player_speed_hint)
}

@Composable
private fun SoundPage(sound: PlayerSound) {
    val settings by sound.settings.collectAsState()
    val voice by sound.voice.collectAsState()
    Label(Icons.Rounded.RecordVoiceOver, R.string.player_voice)
    Chips(
        VoiceMode.entries.map { mode ->
            Triple(stringResource(voiceLabel(mode)), settings.voice == mode) { sound.update { it.copy(voice = mode) } }
        },
        enabled = voice != PlayerSound.Voice.UNSUPPORTED,
    )
    if (voice == PlayerSound.Voice.DOWNLOADING) {
        val progress by sound.download.collectAsState()
        Hint(stringResource(R.string.player_voice_download, (progress * 100).toInt()))
    } else Hint(
        when (voice) {
            PlayerSound.Voice.READY, PlayerSound.Voice.DOWNLOADING -> R.string.player_voice_hint
            PlayerSound.Voice.DOWNLOAD_FAILED -> R.string.player_voice_download_failed
            PlayerSound.Voice.UNSUPPORTED -> R.string.player_voice_unsupported
            PlayerSound.Voice.TOO_SLOW -> R.string.player_voice_slow
        },
    )
    Label(Icons.AutoMirrored.Rounded.VolumeUp, R.string.player_boost, "%${Math.round(settings.boost * 100)}")
    Slider(
        value = settings.boost,
        onValueChange = { value -> sound.update { it.copy(boost = Math.round(value * 20) / 20f) } },
        valueRange = 1f..3f,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
    SwitchEntry(Icons.Rounded.NightsStay, R.string.player_night, R.string.player_night_hint, settings.night) { on -> sound.update { it.copy(night = on) } }
    Label(Icons.Rounded.GraphicEq, R.string.player_equalizer)
    Chips(
        Equalizer.entries.map { preset ->
            val label = when (preset) {
                Equalizer.FLAT -> R.string.player_eq_flat
                Equalizer.SPEECH -> R.string.player_eq_speech
                Equalizer.BASS -> R.string.player_eq_bass
                Equalizer.TREBLE -> R.string.player_eq_treble
            }
            Triple(stringResource(label), settings.equalizer == preset) { sound.update { it.copy(equalizer = preset) } }
        },
    )
}

internal fun voiceLabel(mode: VoiceMode) = when (mode) {
    VoiceMode.OFF -> R.string.player_voice_off
    VoiceMode.SOFTEN -> R.string.player_voice_soften
    VoiceMode.ONLY -> R.string.player_voice_only
}

internal fun hasTracks(state: PlayerState, subtitles: SubtitleChoice): Boolean {
    val groups = state.tracks.groups
    return subtitles.list.isNotEmpty() || groups.any { it.type == C.TRACK_TYPE_TEXT } || groups.filter { it.type == C.TRACK_TYPE_AUDIO }.sumOf { it.length } > 1
}

@Composable
private fun TracksPage(state: PlayerState, subtitles: SubtitleChoice) {
    val player = state.player
    val text = state.tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val audio = state.tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    if (text.isNotEmpty() || subtitles.list.isNotEmpty()) {
        val none = subtitles.chosen == null && text.none { it.isSelected }
        Choice(stringResource(R.string.player_subtitles_off), none) {
            player.textDisabled(true)
            subtitles.onChoose(null)
        }
        subtitles.list.forEachIndexed { i, item ->
            val name = item.name ?: item.language?.let { java.util.Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotBlank() } ?: "${i + 1}"
            val label = when {
                item.translated -> stringResource(R.string.player_subtitle_translated)
                item.automatic && !name.contains("oto", ignoreCase = true) -> stringResource(R.string.player_subtitle_automatic, name)
                else -> stringResource(R.string.player_subtitle_track, name)
            }
            Choice(label, item == subtitles.chosen) { subtitles.onChoose(item) }
        }
        text.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                Choice(
                    stringResource(R.string.player_subtitle_track, format.label ?: languageName(format.language) ?: "${i + 1}"),
                    subtitles.chosen == null && group.isTrackSelected(i),
                ) {
                    if (subtitles.chosen != null) subtitles.onChoose(null)
                    player.textDisabled(false)
                    player.choose(group.mediaTrackGroup, i)
                }
            }
        }
        if (!none) {
            Label(Icons.Rounded.ClosedCaption, R.string.player_subtitle_size)
            Chips(
                listOf(0.75f to R.string.player_size_small, 1f to R.string.player_size_normal, 1.35f to R.string.player_size_large, 1.75f to R.string.player_size_huge)
                    .map { (scale, label) -> Triple(stringResource(label), state.subtitleScale == scale) { state.subtitleScale = scale } },
            )
            // Yalnızca satırlarını kendimiz yazdığımız altyazılar kaydırılabilir.
            if (subtitles.chosen != null) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.player_subtitle_delay), Modifier.weight(1f))
                    IconButton(onClick = { state.subtitleDelayMs -= 250 }) { Icon(Icons.Rounded.Remove, stringResource(R.string.player_subtitle_earlier)) }
                    Text("%.2f sn".format(state.subtitleDelayMs / 1000f))
                    IconButton(onClick = { state.subtitleDelayMs += 250 }) { Icon(Icons.Rounded.Add, stringResource(R.string.player_subtitle_later)) }
                }
            }
        }
    }
    if (audio.sumOf { it.length } > 1) {
        audio.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                Choice(stringResource(R.string.player_audio_track, format.label ?: languageName(format.language) ?: "${i + 1}"), group.isTrackSelected(i)) {
                    player.choose(group.mediaTrackGroup, i)
                }
            }
        }
    }
}

private fun languageName(tag: String?) = tag?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { java.util.Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotBlank() }

private fun ExoPlayer.textDisabled(value: Boolean) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, value).build()
}

private fun ExoPlayer.choose(group: androidx.media3.common.TrackGroup, index: Int) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(group, index)).build()
}

@Composable
internal fun timerLabel(timer: SleepTimer): String =
    if (timer == SleepTimer.END) stringResource(R.string.player_timer_end) else stringResource(R.string.player_timer_minutes, timer.minutes)

// --- Satırlar ---

private val RowShape = RoundedCornerShape(16.dp)

@Composable
private fun Entry(icon: ImageVector, label: Int, value: String, chevron: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RowShape).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp))
        Text(stringResource(label), Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (value.isNotEmpty()) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (chevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchEntry(icon: ImageVector, label: Int, hint: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RowShape).clickable(role = Role.Switch) { onChange(!checked) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            hint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RowShape).clickable(role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp)) }
        if (selected) Icon(Icons.Rounded.Check, stringResource(R.string.player_subtitle_selected), Modifier.padding(start = 8.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Label(icon: ImageVector, label: Int, value: String = "") {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp))
        Text(stringResource(label), Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: List<Triple<String, Boolean, () -> Unit>>, enabled: Boolean = true) {
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (label, selected, onClick) -> FilterChip(selected, onClick, { Text(label) }, enabled = enabled) }
    }
}

@Composable
private fun Hint(text: Int) = Hint(stringResource(text))

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
)
