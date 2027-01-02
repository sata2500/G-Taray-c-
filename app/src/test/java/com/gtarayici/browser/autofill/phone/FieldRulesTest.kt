package com.gtarayici.browser.autofill.phone

import com.gtarayici.browser.autofill.phone.FieldKind.*
import com.gtarayici.browser.autofill.phone.FillForm.Type
import com.gtarayici.browser.passwords.SavedLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FieldRulesTest {
    private fun f(names: String = "", hint: String = "", auto: String = "", password: Boolean = false, email: Boolean = false, focused: Boolean = false) =
        FieldInfo(listOf(hint).filter { it.isNotEmpty() }, auto, names, password, email, focused = focused)

    @Test
    fun `adini soylemeyen giris ekrani`() {
        val form = FieldRules.form(listOf(f("edittext1", focused = true), f("edittext2", password = true)))
        assertEquals(FillForm(Type.LOGIN, mapOf(0 to USERNAME, 1 to PASSWORD)), form)
    }

    @Test
    fun `eposta ile giris ve ilk adim`() {
        assertEquals(mapOf(0 to USERNAME, 1 to PASSWORD), FieldRules.form(listOf(f("e-posta", email = true), f("şifre", password = true, focused = true)))!!.fields)
        assertEquals(mapOf(0 to USERNAME), FieldRules.form(listOf(f("email", focused = true)))!!.fields)
    }

    @Test
    fun `guvenlik kodu ve tek kullanimlik sifre doldurulmaz`() {
        assertNull(FieldRules.form(listOf(f("cvv", password = true, focused = true))))
        assertNull(FieldRules.form(listOf(f("sms kodu", focused = true))))
        assertNull(FieldRules.form(listOf(f(auto = "one-time-code", focused = true))))
        assertNull(FieldRules.form(listOf(f(hint = "creditCardSecurityCode", focused = true))))
        val card = FieldRules.form(listOf(f(auto = "cc-number", focused = true), f(auto = "cc-exp"), f("cvc", password = true)))
        assertEquals(FillForm(Type.CARD, mapOf(0 to CARD_NUMBER, 1 to CARD_EXPIRY)), card)
    }

    @Test
    fun `parola ile kart ayni oneride verilmez`() {
        val fields = listOf(f(hint = "username"), f(hint = "password", password = true), f(auto = "cc-number", focused = true))
        assertEquals(mapOf(2 to CARD_NUMBER), FieldRules.form(fields)!!.fields)
    }

    @Test
    fun `mesaj ve arama kutusu icin bir sey onerilmez`() {
        assertNull(FieldRules.form(listOf(f("mesaj yazın", focused = true))))
        assertNull(FieldRules.form(listOf(f("search_src_text", focused = true))))
        assertEquals(mapOf(0 to USERNAME), FieldRules.form(listOf(f("bilinmeyen", focused = true)), asked = true)!!.fields)
    }

    @Test
    fun `teslimat formu`() {
        val fields = listOf(f(auto = "shipping name", focused = true), f(auto = "street-address"), f(auto = "address-level2"), f(auto = "address-level1"), f("posta kodu"), f(auto = "email"))
        assertEquals(FillForm(Type.ADDRESS, mapOf(0 to NAME, 1 to STREET, 2 to CITY, 3 to REGION, 4 to POSTAL_CODE, 5 to EMAIL)), FieldRules.form(fields))
    }

    @Test
    fun `uyelikte yeni parola iki kutuya da yazilir`() {
        val fields = listOf(f(hint = "emailAddress"), f(hint = "newPassword", password = true, focused = true), f("parola tekrar", password = true))
        assertEquals(mapOf(0 to USERNAME, 1 to NEW_PASSWORD, 2 to NEW_PASSWORD), FieldRules.form(fields)!!.fields)
    }

    private fun login(guid: String, origin: String, used: Long = 0) = SavedLogin(guid, origin, "ali", "x", 1, used, 0)
    private fun browser(site: String, scheme: String = "https") = FillTarget("com.android.chrome", "Chrome", "a1", site, scheme, trusted = true)

    @Test
    fun `tarayicida yalniz ayni sitenin kaydi onerilir`() {
        val all = listOf(login("1", "https://ornek.com"), login("2", "https://www.ornek.com", 5), login("3", "https://baska.com"), login("4", "https://hesap.ornek.com"))
        assertEquals(listOf("2", "1"), TargetRules.matches(browser("www.ornek.com"), all, emptySet()).map { it.guid })
        assertEquals(listOf("4", "2", "1").toSet(), TargetRules.matches(browser("hesap.ornek.com"), all, emptySet()).map { it.guid }.toSet())
        assertEquals(emptyList<SavedLogin>(), TargetRules.matches(browser("ornek.com.kotu.net"), all, emptySet()))
        assertEquals(emptyList<SavedLogin>(), TargetRules.matches(browser("kotuornek.com"), all, emptySet()))
        assertEquals(emptyList<SavedLogin>(), TargetRules.matches(browser("ornek.com", "http"), all, emptySet()))
    }

    @Test
    fun `baska uygulama site adi soyleyerek parola alamaz`() {
        val fake = FillTarget("com.kotu.uygulama", "Banka", "b2", "ornek.com", "https", trusted = false)
        val all = listOf(login("1", "https://ornek.com"), login("2", "https://baska.com"))
        assertEquals(emptyList<SavedLogin>(), TargetRules.matches(fake, all, emptySet()))
        assertEquals(listOf("2"), TargetRules.matches(fake, all, setOf("2")).map { it.guid })
        assertEquals("android://com.kotu.uygulama", fake.origin)
        assertEquals("1", TargetRules.ranked(fake, all).first().guid)
    }

    @Test
    fun `uygulama adina benzeyen kayit listede ustte`() {
        val app = FillTarget("com.instagram.android", "Instagram", "c3", "", "", trusted = false)
        assertEquals("2", TargetRules.ranked(app, listOf(login("1", "https://a.com", 9), login("2", "https://www.instagram.com"))).first().guid)
    }

    @Test
    fun `uygulama kendi adina ve dogrulanmis sitesine kaydedilen parolayi bulur`() {
        val app = FillTarget("com.ornek", "Örnek", "a1", "", "", trusted = false, fromStore = true, sites = setOf("ornek.com"))
        val logins = listOf(login("site", "https://www.ornek.com", 1), login("uygulama", "android://com.ornek", 2), login("baska", "https://baska.com", 9), login("benzer", "https://ornek.com.kotu.net", 9))
        assertEquals(listOf("uygulama", "site"), TargetRules.matches(app, logins, emptySet()).map { it.guid })
        // Dosyadan kurulmuş uygulama yalnızca adı aynı diye parola alamaz; kullanıcı bağladıysa alır ve o en üsttedir.
        val copy = app.copy(fromStore = false, sites = emptySet())
        assertEquals(emptyList<String>(), TargetRules.matches(copy, logins, emptySet()).map { it.guid })
        assertEquals(listOf("baska", "uygulama", "site"), TargetRules.matches(app, logins, setOf("baska")).map { it.guid })
        // İçinde web sayfası açan uygulama o sitenin parolasını kendi sitesi sayesinde alamaz.
        assertEquals(emptyList<String>(), TargetRules.matches(app.copy(site = "baska.com", scheme = "https"), logins, emptySet()).map { it.guid })
    }
}
