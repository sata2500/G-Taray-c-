package com.gtarayici.browser.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.gtarayici.browser.R
import com.gtarayici.browser.passwords.AppLinks
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.SavedLogin
import com.gtarayici.browser.ui.components.Favicon
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.search.TextMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Kayda uygulama seçerken listelenen uygulama. */
internal data class AppChoice(val packageName: String, val label: String)

/** Telefonda simgesi olan uygulamalar; tarayıcının kendisi listelenmez. */
private fun installedApps(context: Context): List<AppChoice> {
    val packages = context.packageManager
    return packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .asSequence().filter { it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { AppChoice(it.activityInfo.packageName, it.activityInfo.applicationInfo.loadLabel(packages).toString()) }
        .sortedWith(compareBy(java.text.Collator.getInstance()) { it.label }).toList()
}

@Composable
internal fun AppIcon(packageName: String, size: Dp = 24.dp) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        icon?.let { Image(it, null, Modifier.size(size)) } ?: Icon(Icons.Rounded.Android, null, Modifier.size(size), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Kaydın simgesi: sitenin ya da uygulamanın kendi simgesi. */
@Composable
internal fun LoginIcon(origin: String, size: Dp = 24.dp) =
    if (LoginMatching.isApp(origin)) AppIcon(LoginMatching.packageOf(origin), size) else Favicon(origin, size = size)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppPickerSheet(onPick: (AppChoice) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<AppChoice>?>(null) { value = withContext(Dispatchers.IO) { installedApps(context) } }
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.passwords_app_pick), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm))
            FilterField(query) { query = it }
            val list = apps
            if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(Spacing.xl))
            LazyColumn(Modifier.fillMaxWidth()) {
                items(list.orEmpty().filter { query.isBlank() || TextMatch.containsAny(query, it.label, it.packageName) }, key = { it.packageName }) { app ->
                    ListRow(
                        headline = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leading = { AppIcon(app.packageName, 32.dp) },
                        modifier = Modifier.clickable { onPick(app) },
                    )
                }
            }
        }
    }
}

/** Kaydın kullanıldığı uygulamalar: eklenir, çıkarılır. Bağlı uygulamada bu hesap doğrudan önerilir. */
@Composable
internal fun LinkedApps(login: SavedLogin) {
    val links = AppLinks(LocalContext.current)
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    val own = LoginMatching.packageOf(login.origin)
    val apps by produceState(emptyList<AppChoice>(), login.guid, version) {
        value = withContext(Dispatchers.IO) { links.appsOf(login.guid).filter { it != own }.map { AppChoice(it, links.label(it)) } }
    }
    fun change(work: () -> Unit) = scope.launch { withContext(Dispatchers.IO) { work() }; version++ }
    Column {
        Text(stringResource(R.string.passwords_linked_apps), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        apps.forEach { app ->
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName)
                Text(app.label, Modifier.padding(start = 12.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { change { links.unlink(app.packageName, login.guid) } }) { Icon(Icons.Rounded.Close, stringResource(R.string.passwords_unlink_app)) }
            }
        }
        TextButton(onClick = { picking = true }) {
            Icon(Icons.Rounded.Add, null)
            Text(stringResource(R.string.passwords_link_app), Modifier.padding(start = 6.dp))
        }
    }
    if (picking) AppPickerSheet(onPick = { app -> picking = false; change { links.link(app.packageName, login.guid) } }, onDismiss = { picking = false })
}
