package com.gtarayici.browser.webapp

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.gtarayici.browser.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Yüklü web uygulamalarında sayfa asistanını ([AssistantSheet]) açan küçük düğme.
 *
 * İlk kullanımda adını yazar, sonra yalnızca simgesi kalır. Sağ kenarda durur, parmakla yukarı-aşağı taşınabilir (yeri
 * hatırlanır); birkaç saniye dokunulmazsa soluklaşır ve kenara çekilir. Sayfada video bulununca köşesinde nokta belirir.
 */
@Composable
fun AssistantButton(visible: Boolean, found: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("gtarayici_state", Context.MODE_PRIVATE) }
    // Konum, yüksekliğin oranı olarak saklanır (yön değişince de doğru yerde kalır).
    var fraction by remember { mutableFloatStateOf(prefs.getFloat(KEY_POSITION, DEFAULT_POSITION)) }
    var introduce by remember { mutableStateOf(!prefs.getBoolean(KEY_KNOWN, false)) }
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(visible, touches, found) {
        idle = false
        if (!visible) return@LaunchedEffect
        delay(FADE_DELAY_MS)
        idle = true
        introduce = false
    }
    val alpha by animateFloatAsState(if (idle) 0.5f else 1f, label = "assistant-alpha")
    val end by animateDpAsState(if (idle) 0.dp else 10.dp, label = "assistant-edge")

    BoxWithConstraints(modifier.fillMaxSize()) {
        val travel = with(LocalDensity.current) { (maxHeight - 48.dp).toPx().coerceAtLeast(1f) }
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (fraction * travel).roundToInt()) }
                .padding(end = end),
        ) {
            Box(
                Modifier
                    .alpha(alpha)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta -> fraction = (fraction + delta / travel).coerceIn(0f, 1f) },
                        onDragStarted = { touches++ },
                        onDragStopped = {
                            prefs.edit { putFloat(KEY_POSITION, fraction) }
                            touches++
                        },
                    ),
            ) {
                Surface(
                    onClick = {
                        touches++
                        introduce = false
                        prefs.edit { putBoolean(KEY_KNOWN, true) }
                        onClick()
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shadowElevation = 4.dp,
                    modifier = Modifier.height(48.dp).widthIn(min = 48.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AutoAwesome, stringResource(R.string.assistant_open), Modifier.padding(13.dp).size(22.dp))
                        AnimatedVisibility(visible = introduce) {
                            Text(
                                stringResource(R.string.assistant_title),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                // Simgenin açıklaması var; ekran okuyucu iki kez okumasın.
                                modifier = Modifier.padding(end = 18.dp).clearAndSetSemantics {},
                            )
                        }
                    }
                }
                if (found) {
                    Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                }
            }
        }
    }
}

private const val KEY_POSITION = "video_download_button_position"
private const val KEY_KNOWN = "assistant_known"
private const val DEFAULT_POSITION = 0.62f
private const val FADE_DELAY_MS = 3_000L
