package com.gtarayici.browser.autofill.phone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.SavedLogin
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.screens.FilterField
import com.gtarayici.browser.ui.screens.UnlockDialog
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Hızlı ayarlar karosu: o anki uygulamadan çıkmadan parola listesini açar. */
class PasswordTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            icon = Icon.createWithResource(this@PasswordTileService, R.drawable.ic_autofill_key)
            label = getString(R.string.passwords_title)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, PasswordCopyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}

/**
 * Otomatik doldurmaya kapalı uygulamalar (kimi banka uygulamaları) için: kimlik doğrulanınca liste açılır, seçilen parola
 * panoya hassas olarak kopyalanır ve kısa süre sonra panodan silinir. Ekran görüntüsü alınamaz.
 */
class PasswordCopyActivity : AppCompatActivity() {
    private val vault by lazy { PhoneVault(this) }
    private var logins by mutableStateOf<List<SavedLogin>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val theme by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = theme) {
                UnlockDialog()
                logins?.let { List(it) }
            }
        }
        val lock = components.appLock
        lock.lock(LOCK_KEY)
        lock.authenticate(this, LOCK_KEY, getString(R.string.passwords_title)) { ok ->
            lock.lock(LOCK_KEY)
            if (!ok) return@authenticate finish()
            lifecycleScope.launch {
                logins = if (withContext(Dispatchers.IO) { vault.open() }) vault.passwords.ready().sortedByDescending { it.timeLastUsed } else emptyList()
            }
        }
    }

    /** Başka uygulamaya geçilince kapanır; liste arkada açık kalmaz. */
    override fun onStop() {
        super.onStop()
        if (logins != null) finish()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun List(all: List<SavedLogin>) {
        var query by remember { mutableStateOf("") }
        val names = remember(all) { all.associate { it.guid to if (LoginMatching.isApp(it.origin)) PhoneAutofillService.appLabel(this, it.origin) else it.host } }
        ModalBottomSheet(onDismissRequest = ::finish, sheetState = rememberFullSheetState()) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Text(stringResource(R.string.copy_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
                Text(
                    stringResource(R.string.copy_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
                )
                if (all.size > 5) FilterField(query) { query = it }
                if (all.isEmpty()) Text(stringResource(R.string.phonefill_empty), Modifier.padding(Spacing.xl))
                val shown = all.filter { query.isBlank() || TextMatch.containsAny(query, names.getValue(it.guid), it.username) }
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(shown, key = { it.guid }) { login ->
                        ListRow(
                            headline = { Text(names.getValue(login.guid), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = { Text(login.username.ifEmpty { stringResource(R.string.passwords_no_username) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailing = {
                                Row {
                                    if (login.username.isNotEmpty()) {
                                        IconButton(onClick = { copy(login, password = false) }) { MaterialIcon(Icons.Rounded.Person, stringResource(R.string.copy_user)) }
                                    }
                                    IconButton(onClick = { copy(login, password = true) }) { MaterialIcon(Icons.Rounded.Key, stringResource(R.string.copy_password), tint = MaterialTheme.colorScheme.primary) }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    private fun copy(login: SavedLogin, password: Boolean) {
        val clip = ClipData.newPlainText("", if (password) login.password else login.username)
        if (password) {
            // "Hassas" işareti: klavye ve sistem önizlemesi parolayı göstermez (Android 13+ tanır, eskisi yok sayar).
            clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
        }
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
        if (password) {
            ClipboardCleaner.schedule(this)
            lifecycleScope.launch { runCatching { vault.passwords.touch(login.guid) }; finish() }
        }
        Toast.makeText(this, if (password) R.string.copy_done_password else R.string.copy_done_user, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val LOCK_KEY = "password_copy"
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

/** Kopyalanan parolayı panodan siler. Alarmla: süreç o sırada dondurulmuş ya da kapatılmış olabilir. */
class ClipboardCleaner : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { context.getSystemService(ClipboardManager::class.java)?.clearPrimaryClip() }
    }

    companion object {
        private const val AFTER = 60_000L

        fun schedule(context: Context) {
            val intent = PendingIntent.getBroadcast(context, 0, Intent(context, ClipboardCleaner::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AFTER, intent)
        }
    }
}
