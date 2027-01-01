package com.gtarayici.browser.autofill.phone

import android.app.assist.AssistStructure
import android.os.Build
import android.service.autofill.FillContext
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import java.util.Locale

/** Ekrandaki doldurulabilir kutu. */
class ScreenField(
    val id: AutofillId,
    val info: FieldInfo,
    /** Açılır listeyse seçenekleri. */
    val options: List<String>?,
    val maxLength: Int,
    val month: Boolean,
    /** Kutuda yazan (yalnızca kaydetme sırasında okunur). */
    val text: String,
)

/** Doldurma isteğiyle gelen ekran: yalnızca seçili kutuyla aynı siteye ait kutular alınır. */
class Screen(val packageName: String, val site: String, val scheme: String, val fields: List<ScreenField>)

/** Android'in verdiği ekran yapısını okur; ne olduklarına [FieldRules] karar verir. */
object FillStructure {
    private class Found(val field: ScreenField, val site: String, val scheme: String)

    fun read(context: FillContext, focusedId: AutofillId? = null): Screen? {
        val structure = context.structure
        val focused = focusedId ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.focusedId else null
        val found = ArrayList<Found>()
        for (i in 0 until structure.windowNodeCount) walk(structure.getWindowNodeAt(i).rootViewNode, "", "", focused, found, 0)
        val own = found.firstOrNull { it.field.info.focused }
        // Kaydederken seçili kutu kalmamış olabilir; parola kutusunun sitesi esas alınır.
        val site = own ?: found.firstOrNull { it.field.info.password } ?: return null
        return Screen(structure.activityComponent?.packageName.orEmpty(), site.site, site.scheme, found.filter { it.site == site.site }.map { it.field })
    }

    private fun walk(node: AssistStructure.ViewNode, site: String, scheme: String, focused: AutofillId?, out: MutableList<Found>, depth: Int) {
        // Bozuk ya da kötü niyetli bir uygulamanın verdiği çok derin ekran yığını taşırmasın.
        if (depth > MAX_DEPTH || out.size > MAX_FIELDS) return
        val domain = node.webDomain?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: site
        val protocol = node.webScheme?.takeIf { it.isNotEmpty() } ?: scheme
        if (node.visibility == View.VISIBLE) field(node, focused)?.let { out += Found(it, domain, protocol) }
        for (i in 0 until node.childCount) walk(node.getChildAt(i), domain, protocol, focused, out, depth + 1)
    }

    private fun field(node: AssistStructure.ViewNode, focused: AutofillId?): ScreenField? {
        val id = node.autofillId ?: return null
        val html = node.htmlInfo?.attributes.orEmpty().associate { it.first.lowercase(Locale.ROOT) to it.second.orEmpty() }
        val list = node.autofillType == View.AUTOFILL_TYPE_LIST
        if (node.autofillType != View.AUTOFILL_TYPE_TEXT && !list) return null
        val type = html["type"].orEmpty().lowercase(Locale.ROOT)
        val input = node.inputType
        val kind = input and InputType.TYPE_MASK_CLASS
        val variation = input and InputType.TYPE_MASK_VARIATION
        val password = type == "password" ||
            (kind == InputType.TYPE_CLASS_TEXT && variation in TEXT_PASSWORDS) ||
            (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val email = type == "email" || (kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS))
        val names = listOf(node.idEntry, node.hint, html["name"], html["id"], html["label"], html["placeholder"], html["aria-label"])
            .filterNotNull().joinToString(" ").take(MAX_NAMES).lowercase(Locale.ROOT).replace("i̇", "i")
        return ScreenField(
            id = id,
            info = FieldInfo(
                hints = node.autofillHints.orEmpty().toList(),
                autocomplete = html["autocomplete"].orEmpty(),
                names = names,
                password = password,
                email = email,
                phone = type == "tel" || kind == InputType.TYPE_CLASS_PHONE,
                focused = if (focused != null) id == focused else node.isFocused,
            ),
            options = if (list) node.autofillOptions.orEmpty().map { it?.toString().orEmpty() } else null,
            maxLength = node.maxTextLength.coerceAtLeast(0),
            month = type == "month",
            text = node.autofillValue?.takeIf { it.isText }?.textValue?.toString() ?: node.text?.toString().orEmpty(),
        )
    }

    private val TEXT_PASSWORDS = setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
    )
    private const val MAX_DEPTH = 120
    private const val MAX_FIELDS = 200
    private const val MAX_NAMES = 400
}
