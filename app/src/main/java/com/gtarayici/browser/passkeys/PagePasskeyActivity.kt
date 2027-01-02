package com.gtarayici.browser.passkeys

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.ListRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.screens.UnlockDialog
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import kotlinx.coroutines.launch

/** Açık sitenin geçiş anahtarı isteği: ne istendiğini söyler, kimliği doğrular. Ekran görüntüsü alınamaz. */
class PagePasskeyActivity : AppCompatActivity() {
    private var request: PagePasskeys.Request? = null
    private var busy by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val asked = components.pagePasskeys.current ?: return finish()
        request = asked
        components.pagePasskeys.attach(this)
        setContent {
            val theme by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = theme) {
                UnlockDialog()
                if (!busy) Question(asked)
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) request?.let { components.pagePasskeys.finished(it) }
        super.onDestroy()
    }

    private fun confirm(title: Int, work: suspend (Boolean) -> Unit) {
        if (busy) return
        busy = true
        val lock = components.appLock
        lock.lock(LOCK_KEY)
        lock.authenticate(this, LOCK_KEY, getString(title), subtitle = request?.site) { ok ->
            lock.lock(LOCK_KEY)
            if (!ok) return@authenticate finish()
            lifecycleScope.launch {
                runCatching { work(lock.canLock(this@PagePasskeyActivity)) }.onFailure { request?.fail("UnknownError") }
                finish()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Question(asked: PagePasskeys.Request) {
        val passkeys = components.pagePasskeys
        val create = asked.create
        var chosen by remember { mutableStateOf(asked.keys.firstOrNull()) }
        ModalBottomSheet(onDismissRequest = ::finish, sheetState = rememberFullSheetState()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Icon(Icons.Rounded.Fingerprint, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(if (create != null) R.string.passkey_page_create else R.string.passkey_page_use),
                    style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Spacing.xl),
                )
                Text(
                    if (create != null) stringResource(R.string.passkey_page_create_text, asked.site) else asked.site,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Spacing.xl),
                )
                if (create != null) {
                    ListRow(
                        headline = { Text(create.userName.ifEmpty { create.displayName }.ifEmpty { create.rpId }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = { Text(stringResource(R.string.passkey_create_note)) },
                        leading = { Icon(Icons.Rounded.Key, null) },
                    )
                } else {
                    asked.keys.forEach { key ->
                        ListRow(
                            headline = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = { Text(key.rpId, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leading = { Icon(Icons.Rounded.Key, null, tint = if (key == chosen && asked.keys.size > 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                            modifier = Modifier.clickable {
                                chosen = key
                                confirm(R.string.passkey_use) { passkeys.use(asked, key, it) }
                            },
                        )
                    }
                }
                Button(
                    onClick = {
                        val key = chosen
                        if (create != null) confirm(R.string.passkey_create) { passkeys.create(asked, it) } else if (key != null) confirm(R.string.passkey_use) { passkeys.use(asked, key, it) }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl),
                ) { Text(stringResource(if (create != null) R.string.passkey_page_create_do else R.string.passkey_page_use_do)) }
                TextButton(onClick = { asked.pass(); finish() }) { Text(stringResource(R.string.passkey_page_other)) }
            }
        }
    }

    private companion object {
        const val LOCK_KEY = "page_passkey"
    }
}
