package com.gtarayici.browser.ui.viewer

import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.reading.BookNarrator
import kotlinx.coroutines.delay
import java.util.Locale

/** Okuyucunun altında sesli okuma çubuğu: bölüm/paragraf atlama, oynat-duraklat, ayarlar, kapat. */
@Composable
internal fun NarrationBar(
    narrator: BookNarrator,
    color: Color,
    away: Boolean,
    onFollow: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (narrator.unavailable) {
            Text(stringResource(R.string.narration_unavailable), color = color, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
        } else if (narrator.languageMissing) {
            Text(stringResource(R.string.narration_language_missing), color = color.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp))
        }
        SleepLeft(narrator, color)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = { narrator.close() }) { Icon(Icons.Rounded.Close, stringResource(R.string.narration_close), tint = color) }
            IconButton(onClick = { narrator.skipChapter(-1) }) { Icon(Icons.Rounded.FastRewind, stringResource(R.string.narration_previous_chapter), tint = color) }
            IconButton(onClick = { narrator.skip(-1) }) { Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.narration_previous), tint = color) }
            FilledIconButton(
                onClick = { narrator.toggle() },
                modifier = Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.surface),
            ) {
                Icon(
                    if (narrator.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    stringResource(if (narrator.playing) R.string.pip_pause else R.string.pip_play),
                )
            }
            IconButton(onClick = { narrator.skip(1) }) { Icon(Icons.Rounded.SkipNext, stringResource(R.string.narration_next), tint = color) }
            IconButton(onClick = { narrator.skipChapter(1) }) { Icon(Icons.Rounded.FastForward, stringResource(R.string.narration_next_chapter), tint = color) }
            if (away) {
                IconButton(onClick = onFollow) { Icon(Icons.Rounded.MyLocation, stringResource(R.string.narration_follow), tint = color) }
            } else {
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Tune, stringResource(R.string.narration_settings), tint = color) }
            }
        }
    }
}

/** Uyku zamanlayıcısı kuruluysa kalan süre. */
@Composable
private fun SleepLeft(narrator: BookNarrator, color: Color) {
    val at = narrator.sleepAt
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(at) {
        while (at != null) {
            now = SystemClock.elapsedRealtime()
            delay(15_000)
        }
    }
    val text = when {
        at != null -> stringResource(R.string.narration_sleep_left, ((at - now) / 60_000 + 1).toInt().coerceAtLeast(1))
        narrator.sleepAtChapterEnd -> stringResource(R.string.narration_sleep_chapter)
        else -> return
    }
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bedtime, null, tint = color.copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
        Text(text, color = color.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Dinleme ayarları: hız, ton, ses ve uyku zamanlayıcısı. */
@Composable
internal fun NarrationSettings(narrator: BookNarrator) {
    val context = LocalContext.current
    val voices = remember(narrator.languageMissing, narrator.bookKey) { narrator.voices() }
    val displayLocale = LocalConfiguration.current.locales[0]
    Column(
        Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.narration_settings), style = MaterialTheme.typography.titleMedium)

        Text(stringResource(R.string.narration_speed, String.format(Locale.ROOT, "%.2f", narrator.rate).trimEnd('0').trimEnd('.')), style = MaterialTheme.typography.labelLarge)
        Slider(value = narrator.rate, onValueChange = { narrator.changeRate((it * 20).toInt() / 20f) }, valueRange = 0.5f..3f, steps = 49)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.8f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                FilterChip(selected = narrator.rate == value, onClick = { narrator.changeRate(value) }, label = { Text("${value}x".replace(".0x", "x")) })
            }
        }

        Text(stringResource(R.string.narration_pitch), style = MaterialTheme.typography.labelLarge)
        Slider(value = narrator.pitch, onValueChange = { narrator.changePitch((it * 20).toInt() / 20f) }, valueRange = 0.6f..1.6f, steps = 19)

        Text(stringResource(R.string.narration_sleep), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val off = narrator.sleepAt == null && !narrator.sleepAtChapterEnd
            FilterChip(selected = off, onClick = { narrator.sleepAfter(0) }, label = { Text(stringResource(R.string.narration_sleep_off)) })
            listOf(15, 30, 45, 60).forEach { minutes ->
                FilterChip(selected = false, onClick = { narrator.sleepAfter(minutes) }, label = { Text(stringResource(R.string.narration_sleep_minutes, minutes)) })
            }
            FilterChip(selected = narrator.sleepAtChapterEnd, onClick = { narrator.sleepAtEndOfChapter() }, label = { Text(stringResource(R.string.narration_sleep_chapter)) })
        }

        Text(stringResource(R.string.narration_voice), style = MaterialTheme.typography.labelLarge)
        if (voices.isEmpty()) {
            Text(stringResource(R.string.narration_voice_none), style = MaterialTheme.typography.bodySmall)
        } else {
            VoiceRow(stringResource(R.string.narration_voice_default), narrator.voiceName == null) { narrator.selectVoice(null) }
            val network = stringResource(R.string.narration_voice_network)
            voices.forEachIndexed { index, voice ->
                val label = buildString {
                    append(voice.locale.getDisplayName(displayLocale))
                    append(" · ")
                    append(index + 1)
                    if (voice.isNetworkConnectionRequired) append(" (").append(network).append(")")
                }
                VoiceRow(label, narrator.voiceName == voice.name) { narrator.selectVoice(voice.name) }
            }
        }
        TextButton(onClick = {
            runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }) { Text(stringResource(R.string.narration_tts_settings)) }
    }
}

@Composable
private fun VoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
