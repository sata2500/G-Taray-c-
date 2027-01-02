package com.gtarayici.browser.autofill.phone

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.passwords.LoginMatching
import com.gtarayici.browser.passwords.PasswordMaker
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

/**
 * Parola ya da kart başka bir uygulamaya verilmeden önce açılan pencere: kimlik doğrulanır, gerekirse kayıt seçilir ve
 * değerler Android'e döner. Ekran görüntüsü alınamaz.
 */
class FillActivity : AppCompatActivity() {
    private val vault by lazy { PhoneVault(this) }
    private lateinit var target: FillTarget
    private lateinit var fields: List<Field>
    private var logins by mutableStateOf<List<SavedLogin>?>(null)

    private class Field(val id: AutofillId, val kind: FieldKind, val options: List<String>?, val max: Int, val month: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        target = intent.getBundleExtra(TARGET)?.toTarget() ?: return finish()
        fields = IntentCompat.getParcelableArrayListExtra(intent, FIELDS, Bundle::class.java).orEmpty().mapNotNull(::field)
        if (fields.isEmpty()) return finish()
        setContent {
            val theme by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = theme) {
                UnlockDialog()
                logins?.let { Chooser(it) }
            }
        }
        // Her doldurmada yeniden sorulur: önceki doğrulama bu süreçte açık kalmaz.
        val lock = components.appLock
        lock.lock(LOCK_KEY)
        lock.authenticate(this, LOCK_KEY, getString(R.string.phonefill_unlock)) { ok ->
            lock.lock(LOCK_KEY)
            if (ok) lifecycleScope.launch { proceed() } else finish()
        }
    }

    private suspend fun proceed() {
        val guid = intent.getStringExtra(GUID)
        val card = fields.any { it.kind.isCard }
        if (!withContext(Dispatchers.IO) { vault.open() }) return finish()
        if (card) {
            val entry = vault.forms.cards().firstOrNull { it.guid == guid } ?: return finish()
            vault.forms.used(entry.guid)
            return deliver { FillValues.of(entry, it.kind, it.max, it.month) }
        }
        val all = vault.passwords.ready()
        if (guid == null) logins = TargetRules.ranked(target, all) else all.firstOrNull { it.guid == guid }?.let { fill(it) } ?: finish()
    }

    private suspend fun fill(login: SavedLogin) {
        vault.link(target, login.guid)
        vault.passwords.touch(login.guid)
        deliver { FillValues.of(login, it.kind) }
    }

    private fun deliver(values: (Field) -> List<String>) {
        @Suppress("DEPRECATION")
        val dataset = Dataset.Builder(PhoneAutofillService.row(packageName, getString(R.string.app_name), ""))
        var any = false
        fields.forEach { field ->
            val found = values(field)
            val value = if (field.options == null) found.firstOrNull()?.let(AutofillValue::forText) else FillValues.pick(field.options, found)?.let(AutofillValue::forList)
            value?.let { dataset.setValue(field.id, it); any = true }
        }
        if (any) setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset.build()))
        finish()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Chooser(all: List<SavedLogin>) {
        var query by remember { mutableStateOf("") }
        var doubtful by remember { mutableStateOf<SavedLogin?>(null) }
        val choose = { login: SavedLogin -> lifecycleScope.launch { fill(login) }; Unit }
        ModalBottomSheet(onDismissRequest = ::finish, sheetState = rememberFullSheetState()) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Text(stringResource(R.string.phonefill_pick_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.xl))
                Text(
                    stringResource(R.string.phonefill_pick_for, target.site.ifEmpty { "${target.appName} (${target.packageName})" }) +
                        if (target.linkable) "\n" + stringResource(R.string.phonefill_remember) else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm),
                )
                if (fields.any { it.kind == FieldKind.NEW_PASSWORD }) {
                    ListRow(
                        headline = { Text(stringResource(R.string.phonefill_make)) },
                        supporting = { Text(stringResource(R.string.phonefill_make_note)) },
                        leading = { Icon(Icons.Rounded.AutoAwesome, null) },
                        modifier = Modifier.clickable {
                            val made = PasswordMaker.create()
                            deliver { if (it.kind == FieldKind.NEW_PASSWORD) listOf(made) else emptyList() }
                        },
                    )
                }
                if (all.size > 5) FilterField(query) { query = it }
                val shown = all.filter { query.isBlank() || TextMatch.containsAny(query, name(it), it.username) }
                if (all.isEmpty()) Text(stringResource(R.string.phonefill_empty), Modifier.padding(Spacing.xl))
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(shown, key = { it.guid }) { login ->
                        ListRow(
                            headline = { Text(name(login), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = { Text(login.username.ifEmpty { stringResource(R.string.passwords_no_username) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leading = { Icon(Icons.Rounded.Key, null) },
                            modifier = Modifier.clickable {
                                if (target.site.isNotEmpty() && !TargetRules.sameSite(target, login)) doubtful = login else choose(login)
                            },
                        )
                    }
                }
            }
        }
        doubtful?.let { login ->
            AlertDialog(
                onDismissRequest = { doubtful = null },
                title = { Text(stringResource(R.string.phonefill_other_title)) },
                text = { Text(stringResource(R.string.phonefill_other_text, name(login), target.site)) },
                confirmButton = { TextButton(onClick = { doubtful = null }) { Text(stringResource(R.string.action_cancel)) } },
                dismissButton = {
                    TextButton(onClick = { choose(login) }) { Text(stringResource(R.string.phonefill_other_anyway), color = MaterialTheme.colorScheme.error) }
                },
            )
        }
    }

    private fun name(login: SavedLogin) = if (LoginMatching.isApp(login.origin)) PhoneAutofillService.appLabel(this, login.origin) else login.host

    private fun field(bundle: Bundle): Field? {
        val id = androidx.core.os.BundleCompat.getParcelable(bundle, "id", AutofillId::class.java) ?: return null
        val kind = FieldKind.entries.getOrNull(bundle.getInt("kind", -1)) ?: return null
        return Field(id, kind, bundle.getStringArrayList("options"), bundle.getInt("max"), bundle.getBoolean("month"))
    }

    private fun Bundle.toTarget() = FillTarget(
        getString("package").orEmpty(), getString("app").orEmpty(), getString("signer").orEmpty(), getString("site").orEmpty(), getString("scheme").orEmpty(), getBoolean("trusted"),
    )

    companion object {
        private const val LOCK_KEY = "phone_fill"
        private const val TARGET = "hedef"
        private const val FIELDS = "kutular"
        private const val GUID = "kayit"
        private val next = java.util.concurrent.atomic.AtomicInteger(System.nanoTime().toInt())

        /** Her öneri için ayrı ve değiştirilemez açma izni: başka uygulama içeriğini değiştiremez. */
        fun sender(context: Context, target: FillTarget, form: FillForm, screen: Screen, guid: String?): IntentSender {
            val fields = form.fields.map { (index, kind) ->
                val field = screen.fields[index]
                Bundle().apply {
                    putParcelable("id", field.id)
                    putInt("kind", kind.ordinal)
                    field.options?.let { putStringArrayList("options", ArrayList(it.take(300))) }
                    putInt("max", field.maxLength)
                    putBoolean("month", field.month)
                }
            }
            val intent = Intent(context, FillActivity::class.java)
                .putExtra(TARGET, Bundle().apply {
                    putString("package", target.packageName)
                    putString("app", target.appName)
                    putString("signer", target.signer)
                    putString("site", target.site)
                    putString("scheme", target.scheme)
                    putBoolean("trusted", target.trusted)
                })
                .putParcelableArrayListExtra(FIELDS, ArrayList(fields))
                .putExtra(GUID, guid)
            return PendingIntent.getActivity(context, next.incrementAndGet(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT).intentSender
        }
    }
}
