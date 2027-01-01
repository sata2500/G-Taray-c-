package com.gtarayici.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.sites.ShortVideoLimit
import mozilla.components.concept.engine.mediasession.MediaSession

/**
 * Kısa videolar için konan günlük süre dolunca akışın üstünü kaplar ve çalan videoyu durdurur. Sayfa kapanmaz: isteyen
 * birkaç dakika daha ekler ya da çıkar.
 */
@Composable
fun ShortVideoNotice(
    limit: Int,
    /** Çalan video; arkada yenisi başlarsa o da durdurulur. */
    playing: MediaSession.Controller?,
    onMore: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(playing) { playing?.pause() }
    Box(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            // Alttaki sayfa kaydırılmasın.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Rounded.HourglassBottom, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.short_limit_over), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.short_limit_over_text, limit),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onLeave) { Text(stringResource(R.string.short_limit_leave)) }
            TextButton(onClick = onMore) { Text(stringResource(R.string.short_limit_more, ShortVideoLimit.MORE)) }
        }
    }
}
