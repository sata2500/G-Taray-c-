package com.gtarayici.browser.reflex

import com.gtarayici.browser.reflex.LinkRisk.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkRiskTest {
    private fun reason(url: String) = LinkRisk.of(url)?.reason

    @Test
    fun `durust siteler uyari vermez`() {
        listOf(
            "https://www.google.com/search?q=a", "https://google.com.tr/", "https://accounts.google.com/", "https://www.isbank.com.tr/",
            "https://turkiye.gov.tr/", "https://giris.turkiye.gov.tr/", "https://ı.com/", "https://türkiye.com/", "https://xn--trkiye-3ya.com/",
            "https://example.com/?next=https://user@paypal.com", "https://example.com/@paypal.com", "http://192.168.1.1/", "https://[::1]/",
            "https://яндекс.рф/", "https://github.com.mcas.ms/a", "https://github-com.translate.goog/a", "https://www-github-com.kutuphane.edu.tr/",
            "https://googleblog.com/", "https://steampowered.com/", "https://user:pass@example.com/", "about:blank", "https://amazon.co.uk/",
            "https://apple.news/", "https://discord.gg/abc", "https://microsoftonline.com/", "https://akbank.com.tr/", "https://denizbank.com/",
            // Bir markanın bütün alan adları (farklı uzantı) sahte sayılmaz.
            "https://işbank.com.tr/", "https://paypal.me/a", "https://netflix.net/", "https://telegram.me/a",
        ).forEach { assertNull(it, LinkRisk.of(it)) }
    }

    @Test
    fun `gizlenmis adres`() {
        assertEquals(Reason.HIDDEN_ADDRESS, reason("https://www.isbank.com.tr@kotu.site/giris"))
        assertEquals(Reason.HIDDEN_ADDRESS, reason("https://google.com:443@kotu.site/"))
    }

    @Test
    fun `benzer harfli adres`() {
        assertEquals(LinkRisk(Reason.LOOKALIKE, "google.com"), LinkRisk.of("https://goog1e.com/"))
        assertEquals(LinkRisk(Reason.LOOKALIKE, "paypal.com"), LinkRisk.of("https://login.paypaI.com/".replace("I", "1")))
        // "раypal": ilk iki harf Kiril (punycode olarak da gelebilir).
        assertEquals(Reason.LOOKALIKE, reason("https://\u0440\u0430ypal.com/"))
        assertEquals(Reason.LOOKALIKE, reason("https://" + java.net.IDN.toASCII("\u0440\u0430ypal.com") + "/"))
        assertEquals(Reason.LOOKALIKE, reason("https://\u0430\u0440\u0440\u04cf\u0435.com/"))
        assertEquals(Reason.LOOKALIKE, reason("https://rnicrosoft.com/"))
        assertEquals(Reason.LOOKALIKE, reason("https://ísbank.com.tr/"))
        assertEquals(Reason.LOOKALIKE, reason("https://twıtter.com/"))
    }

    @Test
    fun `karisik alfabe`() {
        assertEquals(Reason.MIXED_LETTERS, reason("https://b\u0430nkam.com/"))
    }

    @Test
    fun `odunc alinmis ad`() {
        assertEquals(LinkRisk(Reason.BORROWED_NAME, "turkiye.gov.tr"), LinkRisk.of("https://turkiye.gov.tr.giris.xyz/"))
        assertEquals(Reason.BORROWED_NAME, reason("https://www.paypal.com.hesap-dogrula.net/"))
        assertEquals(Reason.BORROWED_NAME, reason("https://turkiye-gov-tr.com/"))
    }

    @Test
    fun `riskli dosyalar`() {
        fun kind(name: String, mime: String? = null, url: String = "https://site.com/x") = FileRisk.of(name, mime, url)?.kind
        assertEquals(FileRisk.Kind.APP, kind("oyun.apk"))
        assertEquals(FileRisk.Kind.APP, kind("indir", "application/vnd.android.package-archive"))
        assertEquals(FileRisk.Kind.DISGUISED, kind("fatura.pdf.apk"))
        assertEquals(FileRisk.Kind.DISGUISED, kind("foto.jpg", "application/vnd.android.package-archive"))
        assertEquals(FileRisk.Kind.UNSAFE_SOURCE, kind("oyun.apk", url = "http://site.com/x"))
        assertEquals(FileRisk.Kind.UNSAFE_SOURCE, kind("oyun.apk", url = "https://203.0.113.4/x"))
        assertEquals(FileRisk.Kind.PROGRAM, kind("kur.exe"))
        listOf("belge.pdf", "arsiv.tar.gz", "apk", "surum 1.2.zip").forEach { assertNull(it, kind(it)) }
    }

    @Test
    fun `reflex durumu`() {
        assertEquals(ReflexLevel.FULL, ReflexLevel.of(listOf(true, true)))
        assertEquals(ReflexLevel.PARTIAL, ReflexLevel.of(listOf(true, true, false)))
        assertEquals(ReflexLevel.LOW, ReflexLevel.of(listOf(true, false, false)))
    }
}
