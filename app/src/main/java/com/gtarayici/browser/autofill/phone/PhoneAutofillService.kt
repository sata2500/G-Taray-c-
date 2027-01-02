package com.gtarayici.browser.autofill.phone

import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.gtarayici.browser.R
import com.gtarayici.browser.passwords.LoginMatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * G-Tarayıcı'daki parolaların, adreslerin ve kartların telefondaki diğer uygulamalarda ve tarayıcılarda doldurulması.
 * Kullanıcı bunu telefonun "Otomatik doldurma hizmeti" ayarından seçer. Parola ve kart, kimlik doğrulanmadan hiçbir zaman
 * verilmez (bkz. [FillActivity]); ekranda yazanlar kaydedilmez, günlüğe geçmez ve telefondan çıkmaz.
 */
class PhoneAutofillService : AutofillService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val vault by lazy { PhoneVault(this) }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val job = scope.launch {
            // Beklenmedik bir ekran, kullanıcının o anki uygulamasını bekletmesin: hata olursa yalnızca öneri çıkmaz.
            val response = runCatching { respond(request) }.getOrNull()
            runCatching { callback.onSuccess(response) }
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    private suspend fun respond(request: FillRequest): FillResponse? {
        val screen = FillStructure.read(request.fillContexts.last()) ?: return null
        if (screen.packageName.isEmpty() || screen.packageName == packageName || screen.packageName in IGNORED) return null
        val asked = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
        val form = FieldRules.form(screen.fields.map { it.info }, asked) ?: return null
        if (!vault.open()) return null
        val target = vault.target(screen)
        val inline = Inline(request)
        val response = FillResponse.Builder()
        val filled = when (form.type) {
            FillForm.Type.LOGIN -> logins(target, form, screen, inline, response)
            FillForm.Type.CARD -> cards(target, form, screen, inline, response)
            FillForm.Type.ADDRESS -> addresses(target, form, screen, inline, response)
        }
        return if (filled) response.build() else null
    }

    private suspend fun logins(target: FillTarget, form: FillForm, screen: Screen, inline: Inline, response: FillResponse.Builder): Boolean {
        val all = vault.passwords.ready()
        val creates = FieldKind.NEW_PASSWORD in form.fields.values
        TargetRules.matches(target, all, vault.linked(target)).take(MAX_ROWS).forEach { login ->
            val title = login.username.ifEmpty { getString(R.string.passwords_no_username) }
            response.addDataset(locked(target, form, screen, title, label(login.origin, login.host), inline, login.guid))
        }
        if (all.isNotEmpty() || creates) {
            val title = getString(if (creates) R.string.phonefill_new else R.string.phonefill_choose)
            response.addDataset(locked(target, form, screen, title, getString(R.string.app_name), inline))
        }
        val saves = saveInfo(target, form, screen)
        saves?.let(response::setSaveInfo)
        return all.isNotEmpty() || creates || saves != null
    }

    private suspend fun cards(target: FillTarget, form: FillForm, screen: Screen, inline: Inline, response: FillResponse.Builder): Boolean {
        // Şifresiz sayfaya kart bilgisi yazılmaz.
        if (!vault.cards || screen.scheme == "http") return false
        val cards = vault.forms.cards().take(MAX_ROWS)
        cards.forEach { card -> response.addDataset(locked(target, form, screen, "${card.network} ${card.masked}".trim(), card.expiry, inline, card.guid)) }
        return cards.isNotEmpty()
    }

    private suspend fun addresses(target: FillTarget, form: FillForm, screen: Screen, inline: Inline, response: FillResponse.Builder): Boolean {
        if (!vault.addresses) return false
        var added = false
        vault.forms.addresses().take(MAX_ROWS).forEach { address ->
            val title = address.name.ifBlank { address.summary }
            val values = form.fields.mapNotNull { (index, kind) -> value(screen.fields[index], FillValues.of(address, kind))?.let { screen.fields[index].id to it } }
            if (values.isEmpty()) return@forEach
            val dataset = builder(title, address.summary, inline)
            values.forEach { (id, value) -> dataset.setValue(id, value) }
            response.addDataset(dataset.build())
            added = true
        }
        return added
    }

    /** Kimlik doğrulanınca dolacak öneri; değerler yalnızca doğrulamadan sonra verilir. [guid] yoksa kayıt orada seçilir. */
    private fun locked(target: FillTarget, form: FillForm, screen: Screen, title: String, note: String, inline: Inline, guid: String? = null): Dataset {
        val dataset = builder(title, note, inline)
        form.fields.keys.forEach { dataset.setValue(screen.fields[it].id, null) }
        return dataset.setAuthentication(FillActivity.sender(this, target, form, screen, guid)).build()
    }

    @Suppress("DEPRECATION")
    private fun builder(title: String, note: String, inline: Inline): Dataset.Builder {
        val builder = Dataset.Builder(row(packageName, title, note))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) inline.next(title, note)?.let(builder::setInlinePresentation)
        return builder
    }

    /** Kullanıcının tanıyacağı ad: uygulama kayıtlarında uygulamanın adı. */
    private fun label(origin: String, host: String) = if (LoginMatching.isApp(origin)) appLabel(this, origin) else host

    private fun saveInfo(target: FillTarget, form: FillForm, screen: Screen): SaveInfo? {
        if (!vault.saves || vault.passwords.isNeverSave(target.origin)) return null
        val passwords = form.fields.filterValues { it == FieldKind.PASSWORD || it == FieldKind.NEW_PASSWORD }.keys.map { screen.fields[it].id }
        val users = form.fields.filterValues { it == FieldKind.USERNAME }.keys.map { screen.fields[it].id }
        if (passwords.isEmpty()) {
            // Girişin ilk adımı: parola sonraki ekranda sorulacak. Bu ekranın bilgisi oradaki kaydetme sorusuna taşınır.
            if (users.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            return SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_USERNAME, users.toTypedArray<AutofillId>()).setFlags(SaveInfo.FLAG_DELAY_SAVE).build()
        }
        val type = SaveInfo.SAVE_DATA_TYPE_PASSWORD or if (users.isEmpty()) 0 else SaveInfo.SAVE_DATA_TYPE_USERNAME
        return SaveInfo.Builder(type, passwords.toTypedArray<AutofillId>()).apply {
            if (users.isNotEmpty()) setOptionalIds(users.toTypedArray<AutofillId>())
            if (target.site.isEmpty()) setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
        }.build()
    }

    /** Android "kaydedilsin mi?" diye sordu ve kullanıcı onayladı. */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        scope.launch {
            val saved = runCatching { save(request) }.getOrNull()
            runCatching { if (saved != null) callback.onSuccess() else callback.onFailure(getString(R.string.phonefill_not_saved)) }
            if (saved != null) withContext(Dispatchers.Main) { runCatching { Toast.makeText(applicationContext, getString(R.string.phonefill_saved, saved), Toast.LENGTH_SHORT).show() } }
        }
    }

    /** Kaydedilen yerin adı; kaydedilemediyse null. */
    private suspend fun save(request: SaveRequest): String? {
        if (!vault.open()) return null
        var username = ""
        var password = ""
        var target: FillTarget? = null
        // Kullanıcı adı ile parola ayrı ekranlarda sorulmuş olabilir: önceki ekranlara da bakılır, sonraki öncekini ezer.
        for (context in request.fillContexts) {
            val screen = FillStructure.read(context) ?: continue
            val here = vault.target(screen)
            // Bir sitede yazılan kullanıcı adı başka sitenin parolasına eklenmez.
            if (target != null && target.origin != here.origin) { username = ""; password = "" }
            target = here
            val form = FieldRules.form(withFocus(screen)) ?: continue
            if (form.type != FillForm.Type.LOGIN) continue
            form.fields.forEach { (index, kind) ->
                val text = screen.fields[index].text
                if (text.isBlank()) return@forEach
                if (kind == FieldKind.USERNAME) username = text.trim() else if (kind == FieldKind.NEW_PASSWORD || password.isEmpty() || FieldKind.NEW_PASSWORD !in form.fields.values) password = text
            }
        }
        val where = target ?: return null
        if (password.isEmpty()) return null
        vault.save(where, username, password)
        return if (where.trusted && where.site.isNotEmpty()) where.site else where.appName
    }

    /** Kaydederken seçili kutu olmayabilir; kurallar için parola kutusu (yoksa ilk kutu) seçili sayılır. */
    private fun withFocus(screen: Screen): List<FieldInfo> {
        val fields = screen.fields.map { it.info }
        val at = fields.indexOfFirst { FieldRules.kind(it)?.let { kind -> kind == FieldKind.PASSWORD || kind == FieldKind.NEW_PASSWORD } == true }
        return if (at < 0) fields else fields.mapIndexed { index, field -> field.copy(focused = index == at) }
    }

    /** Klavyenin öneri çubuğundaki (Android 11+) gösterim; klavye istemediyse yalnızca kutunun altındaki liste görünür. */
    private inner class Inline(private val request: FillRequest) {
        private var used = 0

        @RequiresApi(Build.VERSION_CODES.R)
        fun next(title: String, note: String): InlinePresentation? {
            val wanted = request.inlineSuggestionsRequest ?: return null
            val specs = wanted.inlinePresentationSpecs
            if (used >= wanted.maxSuggestionCount || specs.isEmpty()) return null
            return InlineRow.create(this@PhoneAutofillService, title, note, specs[used.coerceAtMost(specs.lastIndex)])?.also { used++ }
        }
    }

    companion object {
        private const val MAX_ROWS = 5
        private val IGNORED = setOf("android", "com.android.systemui", "com.android.settings")

        fun row(packageName: String, title: String, note: String) = RemoteViews(packageName, R.layout.autofill_row).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_note, note)
        }

        /** Açılır listede eşleşen seçenek, yazı kutusunda ilk değer. */
        fun value(field: ScreenField, values: List<String>): AutofillValue? {
            val options = field.options ?: return values.firstOrNull()?.let(AutofillValue::forText)
            return FillValues.pick(options, values)?.let(AutofillValue::forList)
        }

        /** "android://com.ornek" → "Örnek"; uygulama telefonda değilse paket adı. */
        fun appLabel(context: android.content.Context, origin: String): String {
            val name = origin.removePrefix("android://")
            return runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(name, 0)).toString() } }.getOrDefault(name)
        }
    }
}
