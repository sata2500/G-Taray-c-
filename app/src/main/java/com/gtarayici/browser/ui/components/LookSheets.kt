package com.gtarayici.browser.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.settings.HomeWallpaper
import com.gtarayici.browser.ui.AppIcon
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.home.Scenes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val HomeWallpaper.label: Int
    get() = when (this) {
        HomeWallpaper.NONE -> R.string.wallpaper_none
        HomeWallpaper.DAWN -> R.string.wallpaper_dawn
        HomeWallpaper.SEA -> R.string.wallpaper_sea
        HomeWallpaper.FOREST -> R.string.wallpaper_forest
        HomeWallpaper.NIGHT -> R.string.wallpaper_night
        HomeWallpaper.PHOTO -> R.string.wallpaper_photo
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PictureSheet(title: String, note: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = Spacing.xl).padding(bottom = Spacing.xl)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = Spacing.sm))
            FlowRow(
                Modifier.fillMaxWidth().padding(top = Spacing.sm).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                maxItemsInEachRow = 3,
            ) { content() }
        }
    }
}

/** Resmi ve altında adı olan seçenek. */
@Composable
private fun PictureOption(label: String, selected: Boolean, width: Dp, height: Dp, shape: Shape, onClick: () -> Unit, picture: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.width(96.dp).clip(RoundedCornerShape(16.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(width, height)
                .border(if (selected) 3.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant, shape)
                .padding(if (selected) 5.dp else 0.dp)
                .clip(shape),
            contentAlignment = Alignment.Center,
            content = picture,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) scheme.primary else scheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Ana sayfanın zemini: hazır manzaralar ya da kendi fotoğrafı. Seçim hemen uygulanır. */
@Composable
fun WallpaperSheet(onDismiss: () -> Unit) {
    val components = LocalContext.current.components
    val selected by components.settings.homeWallpaper.collectAsState()
    val wallpapers = components.homeWallpapers
    val shown by wallpapers.shown.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            // Pencere kapansa da kopyalama yarım kalmasın.
            components.applicationScope.launch {
                if (!wallpapers.usePhoto(uri)) components.messenger.error(UiText.res(R.string.wallpaper_photo_failed))
            }
        }
    }
    PictureSheet(stringResource(R.string.wallpaper_title), stringResource(R.string.wallpaper_note), onDismiss) {
        HomeWallpaper.entries.forEach { which ->
            PictureOption(stringResource(which.label), which == selected, 84.dp, 150.dp, RoundedCornerShape(18.dp), onClick = {
                // Fotoğraf seçiliyken yeniden dokunmak başka fotoğraf seçtirir.
                if (which == HomeWallpaper.PHOTO && (selected == HomeWallpaper.PHOTO || !wallpapers.hasPhoto)) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } else {
                    components.settings.setHomeWallpaper(which)
                }
            }) {
                when (which) {
                    HomeWallpaper.NONE -> com.gtarayici.browser.ui.designsystem.GlassBackdrop(Modifier.fillMaxSize()) {}
                    HomeWallpaper.PHOTO -> {
                        val photo = shown?.image?.takeIf { selected == HomeWallpaper.PHOTO }
                        if (photo != null) Picture(photo)
                        else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.AddPhotoAlternate, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                        }
                    }
                    else -> {
                        val image by produceState<Bitmap?>(null, which) { value = withContext(Dispatchers.Default) { Scenes.draw(which, 252, 450) } }
                        image?.let { Picture(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Picture(image: Bitmap) = Image(remember(image) { image.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)

/** Uygulama simgesinin rengi. */
@Composable
fun AppIconSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val current = remember { AppIcon.current(context) }
    val selected = AppIcon.pending ?: current
    PictureSheet(stringResource(R.string.icon_title), stringResource(R.string.icon_note), onDismiss) {
        AppIcon.entries.forEach { icon ->
            PictureOption(stringResource(icon.label), icon == selected, 72.dp, 72.dp, RoundedCornerShape(24.dp), onClick = {
                AppIcon.choose(context, icon)
            }) {
                // Uyarlanır simgenin yalnızca ortadaki üçte ikisi görünür.
                Image(painterResource(icon.background), null, Modifier.requiredSize(108.dp))
                Image(painterResource(icon.foreground), null, Modifier.requiredSize(108.dp))
            }
        }
    }
}
