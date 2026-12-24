package com.gtarayici.browser.ui.components

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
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
 * Sayfada video oynatılınca beliren indirme düğmesi (tarayıcıda ve yüklü web uygulamalarında).
 *
 * İlk belirdiğinde ne işe yaradığını yazar, sonra yalnızca simgesi kalır. Sağ kenarda durur, parmakla yukarı-aşağı taşınabilir (yeri hatırlanır) ve birkaç saniye dokunulmazsa
 * içeriği kapatmamak için soluklaşır.
 */
@Composable
fun VideoDownloadButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Kendi oynatıcımızda açma düğmesi (yalnızca ayar açıksa). */
    onPlay: (() -> Unit)? = null,
    /** Video oynatıcı için hazırlanıyor. */
    preparing: Boolean = false,
    /** İndirme düğmesi ayarlardan kapatılabilir. */
    showDownload: Boolean = true,
    /** Değişince (ör. yeni video) düğme yeniden belirginleşir. */
    resetKey: Any? = null,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("gtarayici_state", Context.MODE_PRIVATE) }
    // Konum, yüksekliğin oranı olarak saklanır (yön değişince de doğru yerde kalır).
    var fraction by remember { mutableFloatStateOf(prefs.getFloat(KEY_POSITION, DEFAULT_POSITION)) }
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableIntStateOf(0) }
    LaunchedEffect(visible, touches, resetKey) {
        idle = 0
        if (!visible) return@LaunchedEffect
        delay(FADE_DELAY_MS)
        idle = 1
    }
    val alpha by animateFloatAsState(if (idle == 1) 0.45f else 1f, label = "download-alpha")

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val size = 48.dp
        val count = (if (onPlay != null) 1 else 0) + (if (showDownload) 1 else 0)
        val travel = with(density) { (maxHeight - size * count - 8.dp).toPx().coerceAtLeast(1f) }
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (fraction * travel).roundToInt()) }
                .padding(end = 10.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .alpha(alpha)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta ->
                            fraction = (fraction + delta / travel).coerceIn(0f, 1f)
                        },
                        onDragStarted = { touches++ },
                        onDragStopped = {
                            prefs.edit { putFloat(KEY_POSITION, fraction) }
                            touches++
                        },
                    ),
            ) {
                val labels = idle == 0 && touches == 0
                if (onPlay != null) {
                    FloatingAction(Icons.Rounded.SmartDisplay, R.string.own_player_open, labels, preparing) {
                        touches++
                        onPlay()
                    }
                }
                if (showDownload) {
                    FloatingAction(Icons.Rounded.Download, R.string.menu_download_video, labels) {
                        touches++
                        onClick()
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingAction(icon: ImageVector, label: Int, showLabel: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.height(48.dp).widthIn(min = 48.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
            } else {
                Icon(icon, contentDescription = stringResource(label), modifier = Modifier.padding(12.dp))
            }
            AnimatedVisibility(visible = showLabel) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    // Aynı metin simgenin açıklamasında var; ekran okuyucu iki kez okumasın.
                    modifier = Modifier.padding(end = 18.dp).clearAndSetSemantics {},
                )
            }
        }
    }
}

private const val KEY_POSITION = "video_download_button_position"
private const val DEFAULT_POSITION = 0.62f
private const val FADE_DELAY_MS = 3_000L
