package com.gtarayici.browser.reflex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRulesTest {
    private fun rule(line: String) = (FilterRules.parse(line) as? ParsedFilter.Valid)?.rule
    private fun problem(line: String) = (FilterRules.parse(line) as? ParsedFilter.Invalid)?.problem

    @Test
    fun `gizleme filtreleri`() {
        assertEquals(FilterRule.Hide(listOf("example.com"), emptyList(), "div.promo"), rule("Example.com##div.promo"))
        assertEquals(FilterRule.Hide(listOf("a.com", "b.com"), listOf("x.a.com"), "#kutu"), rule("a.com, b.com,~x.a.com###kutu"))
        assertEquals(FilterRule.Hide(emptyList(), emptyList(), ".ad"), rule("##.ad"))
        assertEquals(FilterRule.Hide(listOf("a.com"), emptyList(), ".ad", exception = true), rule("a.com#@#.ad"))
        assertEquals(FilterRule.Hide(listOf("xn--rnek-4qa.com"), emptyList(), ".ad"), rule("örnek.com##.ad"))
        assertEquals("a[href=\"x,{y}\"]:not(.b, .c)", (rule("a.com##a[href=\"x,{y}\"]:not(.b, .c)") as FilterRule.Hide).selector)
        assertEquals("div:has(> .reklam)", (rule("a.com##div:has(> .reklam)") as FilterRule.Hide).selector)
    }

    @Test
    fun `kaydirma acma satiri`() {
        val lines = FilterRules.linesFor("a.com", "div.duvar", unlock = true)
        assertEquals(2, lines.size)
        assertEquals(FilterRule.Hide(listOf("a.com"), emptyList(), ":is(html, body)", unlock = true), rule(lines[1]))
        assertEquals(FilterProblem.ADVANCED, problem("a.com##.x:style(color: red)"))
    }

    @Test
    fun `istek filtreleri`() {
        assertEquals(FilterRule.Request("||ads.com^"), rule("||Ads.com^"))
        assertEquals(FilterRule.Request("||ads.com^"), rule("||ads.com"))
        assertEquals(FilterRule.Request("||ads.com/izle/*.js", allow = true), rule("@@||ads.com/izle/*.js"))
        assertEquals(FilterProblem.OPTIONS, problem("||ads.com^\$third-party"))
        assertEquals(FilterProblem.SITE, problem("||com^"))
        assertEquals(FilterProblem.SYNTAX, problem("ads.com"))
        assertEquals(FilterProblem.SYNTAX, problem("/reklam[0-9]/"))
    }

    @Test
    fun `aciklama ve bos satir`() {
        listOf("", "  ", "! not", "[Adblock Plus 2.0]").forEach { assertEquals(ParsedFilter.Nothing, FilterRules.parse(it)) }
    }

    @Test
    fun `stili bozacak ya da sayfayi yok edecek seciciler alinmaz`() {
        listOf("a.com##.x{color:red}", "a.com##.x[", "a.com##a[b=\"c]", "a.com##.x /* y", "a.com##", "a.com##.a,,.b", "a.com##.x\\")
            .forEach { assertEquals(it, FilterProblem.SELECTOR, problem(it)) }
        listOf("a.com##body", "##*", "a.com##.x, html").forEach { assertEquals(it, FilterProblem.TOO_BROAD, problem(it)) }
        assertEquals(FilterProblem.ADVANCED, problem("a.com##.x:has-text(Reklam)"))
        assertEquals(FilterProblem.ADVANCED, problem("a.com#?#.x"))
        assertEquals(FilterProblem.SCRIPT, problem("a.com##+js(abort)"))
        assertEquals(FilterProblem.SITE, problem("google.*##.x"))
    }

    @Test
    fun `eklentiye giden bicim`() {
        val json = FilterRules.compile(
            listOf("##.ad", "a.com#@#.ad", "b.com##.y", "#@#.y", "||t.com^", "bozuk satır"),
            session = listOf("c.com##.z"),
        )
        val hide = json.getJSONArray("hide")
        assertEquals(2, hide.length())
        assertEquals("a.com", hide.getJSONObject(0).getJSONArray("not").getString(0))
        assertEquals(".z", hide.getJSONObject(1).getString("selector"))
        assertTrue(hide.getJSONObject(1).getBoolean("private"))
        assertEquals("||t.com^", json.getJSONArray("net").getJSONObject(0).getString("pattern"))
    }

    @Test
    fun `hazir duzeyler`() {
        ReflexPreset.entries.forEach { assertEquals(it, ReflexPreset.of(true, it.fingerprint, it.localNetwork, it.shortReferrer)) }
        assertNull(ReflexPreset.of(false, FingerprintGuard.PRIVATE, localNetwork = false, shortReferrer = false))
        assertNull(ReflexPreset.of(true, FingerprintGuard.OFF, localNetwork = false, shortReferrer = false))
    }

    @Test
    fun `baglanti temizleme`() {
        assertEquals("https://a.com/x?id=5#bolum", LinkCleaner.clean("https://a.com/x?utm_source=z&id=5&fbclid=q#bolum"))
        assertEquals("https://a.com/x", LinkCleaner.clean("https://a.com/x?gclid=1"))
        assertEquals("https://www.youtube.com/watch?v=abc&t=10", LinkCleaner.clean("https://www.youtube.com/watch?v=abc&t=10&si=kim"))
        assertEquals("https://magaza.com/ara?s=ayakkabı&si=1", LinkCleaner.clean("https://magaza.com/ara?s=ayakkabı&si=1"))
        assertEquals("https://a.com/?a=b%20c&&d", LinkCleaner.clean("https://a.com/?a=b%20c&&d"))
        assertEquals("about:blank", LinkCleaner.clean("about:blank"))
    }

    @Test
    fun `YouTube sadeleştirme satırlarının hepsi geçerli filtredir`() {
        val lines = YoutubeFocus.lines(shorts = true, related = true, comments = true)
        lines.forEach { assertTrue(it, FilterRules.parse(it) is ParsedFilter.Valid) }
        assertEquals(lines.size, FilterRules.compile(lines).getJSONArray("hide").length())
        assertTrue(YoutubeFocus.lines(shorts = false, related = false, comments = false).isEmpty())
    }
}
