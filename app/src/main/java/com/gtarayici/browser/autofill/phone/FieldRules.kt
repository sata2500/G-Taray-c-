package com.gtarayici.browser.autofill.phone

/** Başka bir uygulamanın ekranındaki yazı kutusundan okunanlar (saf bilgi; kutunun içeriği alınmaz). */
data class FieldInfo(
    /** Uygulamanın açıkça söylediği doldurma ipuçları (View.AUTOFILL_HINT_…). */
    val hints: List<String> = emptyList(),
    /** Web sayfasında `autocomplete` değeri. */
    val autocomplete: String = "",
    /** Kutunun adı, kimliği ve etiketi; hepsi küçük harf. */
    val names: String = "",
    val password: Boolean = false,
    val email: Boolean = false,
    val phone: Boolean = false,
    val focused: Boolean = false,
)

enum class FieldKind {
    USERNAME, PASSWORD, NEW_PASSWORD,
    CARD_NUMBER, CARD_HOLDER, CARD_EXPIRY, CARD_MONTH, CARD_YEAR,
    NAME, GIVEN_NAME, FAMILY_NAME, ORGANIZATION, STREET, CITY, REGION, POSTAL_CODE, COUNTRY, PHONE, EMAIL,
    ;

    val isCard: Boolean get() = this in CARD_NUMBER..CARD_YEAR
    val isLogin: Boolean get() = this <= NEW_PASSWORD
    val isAddress: Boolean get() = this >= NAME
}

/** Ekranda doldurulacak bölüm: seçili kutunun ait olduğu form ve o formun kutuları (ekrandaki sıralarıyla). */
data class FillForm(val type: Type, val fields: Map<Int, FieldKind>) {
    enum class Type { LOGIN, CARD, ADDRESS }
}

/**
 * Hangi kutuya ne yazılacağının kuralları (saf, test edilebilir). Emin olunamayan kutu doldurulmaz: yanlış kutuya parola
 * yazmak, hiç yazmamaktan kötüdür. Güvenlik kodu (CVV) ve tek kullanımlık şifre kutuları bilerek tanınmaz.
 */
object FieldRules {
    private val NEVER = listOf(
        "cvv", "cvc", "csc", "cc-csc", "securitycode", "security_code", "güvenlik kodu", "guvenlik kodu", "otp", "one-time", "onetime", "smscode", "sms_code",
        "sms kodu", "doğrulama kodu", "dogrulama kodu", "verification", "captcha", "arama", "search", "pin kodu",
    )

    private val STANDARD = mapOf(
        "username" to FieldKind.USERNAME, "newusername" to FieldKind.USERNAME, "password" to FieldKind.PASSWORD, "current-password" to FieldKind.PASSWORD,
        "newpassword" to FieldKind.NEW_PASSWORD, "new-password" to FieldKind.NEW_PASSWORD,
        "creditcardnumber" to FieldKind.CARD_NUMBER, "cc-number" to FieldKind.CARD_NUMBER, "cc-name" to FieldKind.CARD_HOLDER,
        "creditcardexpirationdate" to FieldKind.CARD_EXPIRY, "cc-exp" to FieldKind.CARD_EXPIRY,
        "creditcardexpirationmonth" to FieldKind.CARD_MONTH, "cc-exp-month" to FieldKind.CARD_MONTH,
        "creditcardexpirationyear" to FieldKind.CARD_YEAR, "cc-exp-year" to FieldKind.CARD_YEAR,
        "name" to FieldKind.NAME, "personname" to FieldKind.NAME, "given-name" to FieldKind.GIVEN_NAME, "persongivenname" to FieldKind.GIVEN_NAME,
        "family-name" to FieldKind.FAMILY_NAME, "personfamilyname" to FieldKind.FAMILY_NAME, "organization" to FieldKind.ORGANIZATION,
        "street-address" to FieldKind.STREET, "address-line1" to FieldKind.STREET, "postaladdress" to FieldKind.STREET, "streetaddress" to FieldKind.STREET,
        "address-level2" to FieldKind.CITY, "addresslocality" to FieldKind.CITY, "address-level1" to FieldKind.REGION, "addressregion" to FieldKind.REGION,
        "postal-code" to FieldKind.POSTAL_CODE, "postalcode" to FieldKind.POSTAL_CODE, "country" to FieldKind.COUNTRY, "country-name" to FieldKind.COUNTRY,
        "addresscountry" to FieldKind.COUNTRY, "tel" to FieldKind.PHONE, "phone" to FieldKind.PHONE, "phonenumber" to FieldKind.PHONE,
        "phonenational" to FieldKind.PHONE, "tel-national" to FieldKind.PHONE, "email" to FieldKind.EMAIL, "emailaddress" to FieldKind.EMAIL,
    )

    private val GUESSES = listOf(
        FieldKind.CARD_NUMBER to Regex("card.?number|cc.?num|kart.?no|kart numaras|kartnumaras"),
        FieldKind.CARD_HOLDER to Regex("card.?holder|name.?on.?card|kart.?sahib|kart üzerindeki"),
        FieldKind.CARD_EXPIRY to Regex("expir|son kullanma|sonkullanma|\\bskt\\b"),
        FieldKind.USERNAME to Regex("user.?name|user.?id|login.?id|kullan[ıi]c[ıi]|m[üu]şteri no|musteri.?no|tckn|t\\.?c\\.? kimlik"),
        FieldKind.GIVEN_NAME to Regex("first.?name|given.?name"),
        FieldKind.FAMILY_NAME to Regex("last.?name|family.?name|surname|soyad"),
        FieldKind.POSTAL_CODE to Regex("post.?(al)?.?code|zip|posta kodu"),
        FieldKind.STREET to Regex("street|address.?line|açık adres|acik.?adres|adres sat"),
        FieldKind.NAME to Regex("full.?name|ad soyad|ad.soyad"),
    )

    fun kind(field: FieldInfo): FieldKind? {
        val standard = (field.hints + field.autocomplete.split(' ')).map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotEmpty() }
        if (standard.any { hint -> hint == "cc-csc" || hint == "one-time-code" || hint == "creditcardsecuritycode" || "otp" in hint }) return null
        standard.firstNotNullOfOrNull { STANDARD[it] }?.let { return it }
        if (NEVER.any { it in field.names }) return null
        if (field.password) return if (Regex("new|yeni|confirm|repeat|tekrar").containsMatchIn(field.names)) FieldKind.NEW_PASSWORD else FieldKind.PASSWORD
        GUESSES.firstOrNull { (_, pattern) -> pattern.containsMatchIn(field.names) }?.let { return it.first }
        return when {
            field.email || Regex("e-?mail|e-?posta").containsMatchIn(field.names) -> FieldKind.EMAIL
            field.phone || Regex("phone|telefon|gsm|cep no").containsMatchIn(field.names) -> FieldKind.PHONE
            else -> null
        }
    }

    /** Seçili kutunun formu; seçili kutu tanınmıyorsa null. [asked]: kullanıcı menüden "Otomatik doldur" dedi, tanınmasa da yazılır. */
    fun form(fields: List<FieldInfo>, asked: Boolean = false): FillForm? {
        val focused = fields.indexOfFirst { it.focused }.takeIf { it >= 0 } ?: return null
        val kinds = fields.map(::kind).toMutableList()
        val password = kinds.indexOfFirst { it == FieldKind.PASSWORD || it == FieldKind.NEW_PASSWORD }
        if (password >= 0) {
            // Parola kutusundan hemen önceki kutu kullanıcı adıdır: çoğu uygulama adını söylemez, kimi yerde e-posta ya da telefondur.
            val before = (password - 1 downTo 0).firstOrNull { fields[it].names.let { n -> NEVER.none { word -> word in n } } }
            if (kinds.none { it == FieldKind.USERNAME } && before != null && kinds[before].let { it == null || it == FieldKind.EMAIL || it == FieldKind.PHONE }) {
                kinds[before] = FieldKind.USERNAME
            }
        } else if (kinds.none { it == FieldKind.USERNAME } && kinds.count { it?.isAddress == true } == 1) {
            // Girişin ilk adımı: ekranda yalnızca e-posta ya da telefon kutusu var, parola sonraki ekranda sorulacak.
            val only = kinds.indexOfFirst { it == FieldKind.EMAIL || it == FieldKind.PHONE }
            if (only >= 0) kinds[only] = FieldKind.USERNAME
        }
        if (kinds[focused] == null) {
            if (!asked) return null
            kinds[focused] = if (fields[focused].password) FieldKind.PASSWORD else FieldKind.USERNAME
        }
        val own = kinds[focused]!!
        val type = if (own.isLogin) FillForm.Type.LOGIN else if (own.isCard) FillForm.Type.CARD else FillForm.Type.ADDRESS
        val part = kinds.withIndex().filter { (_, kind) ->
            when (type) {
                FillForm.Type.LOGIN -> kind?.isLogin == true
                FillForm.Type.CARD -> kind?.isCard == true
                FillForm.Type.ADDRESS -> kind?.isAddress == true
            }
        }
        // Aynı türden ikinci kutuya yazılmaz (üyelik ve giriş formu aynı ekrandaysa karışmasın); yeni parola tekrarı hariç.
        val seen = HashSet<FieldKind>()
        val chosen = part.sortedBy { if (it.index == focused) -1 else it.index }.filter { it.value == FieldKind.NEW_PASSWORD || seen.add(it.value!!) }
        return FillForm(type, chosen.sortedBy { it.index }.associate { it.index to it.value!! })
    }
}
