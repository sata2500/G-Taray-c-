package com.gtarayici.browser.watch

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRulesTest {
    private fun doc(html: String) = Jsoup.parse(html)

    @Test
    fun `sayi yazimlari`() {
        assertEquals(1299.90, WatchRules.amount("1.299,90 TL")!!, 0.0)
        assertEquals(1299.90, WatchRules.amount("$1,299.90")!!, 0.0)
        assertEquals(1299.9, WatchRules.amount("1299.9")!!, 0.0)
        assertEquals(1299.0, WatchRules.amount("1.299")!!, 0.0)
        assertEquals(1234567.0, WatchRules.amount("1.234.567 TL")!!, 0.0)
        assertEquals(49.0, WatchRules.amount("49")!!, 0.0)
        assertEquals(12499.5, WatchRules.amount("12 499,50")!!, 0.0)
        assertNull(WatchRules.amount("fiyat sorunuz"))
        assertNull(WatchRules.amount("0"))
        assertNull(WatchRules.amount(null))
    }

    @Test
    fun `fiyat magazanin yapilandirilmis verisinden okunur`() {
        val graph = """<script type="application/ld+json">{"@graph":[{"@type":"BreadcrumbList"},{"@type":"Product","offers":{"@type":"Offer","price":"1299.90","priceCurrency":"TRY"}}]}</script>"""
        assertEquals(Reading("1.299,90 TL", 1299.9), WatchRules.price(doc(graph)))
        val aggregate = """<script type="application/ld+json">bozuk</script><script type="application/ld+json">[{"@type":"Product","offers":[{"lowPrice":450,"priceCurrency":"USD"}]}]</script>"""
        assertEquals(Reading("450 $", 450.0), WatchRules.price(doc(aggregate)))
        assertEquals(Reading("99,50 €", 99.5), WatchRules.price(doc("""<meta property="product:price:amount" content="99,50"><meta property="product:price:currency" content="EUR">""")))
        assertEquals(Reading("75 TL", 75.0), WatchRules.price(doc("""<span itemprop="price" content="75.00">75 lira</span><meta itemprop="priceCurrency" content="TRY">""")))
        assertNull(WatchRules.price(doc("<p>Kargo 49 TL</p>")))
    }

    @Test
    fun `butun sayfada menu ve betik sayilmaz`() {
        val lines = WatchRules.lines(doc("<header>Site menüsü</header><nav>Ana sayfa</nav><script>var a = 1</script><div>Birinci <b>duyuru</b> metni<p>İkinci duyuru</p></div><footer>Telif hakkı</footer>"))
        assertEquals(listOf("Birinci duyuru metni", "İkinci duyuru"), lines)
    }

    private val base = WatchedPage("1", "p", "https://ornek.com", "Örnek", WatchMode.PAGE)

    @Test
    fun `yeni satir haber verilir, yalnizca sayisi degisen verilmez`() {
        fun page(vararg lines: String) = Reading(lines.first(), lines = lines.toList())
        val first = base.started(page("Sınav tarihi açıklandı", "1.204 görüntülenme"), 1)
        val (second, none) = first.after(page("Sınav tarihi açıklandı", "1.305 görüntülenme"), 2)
        assertNull(none)
        assertFalse(second.unseen)
        val (third, change) = second.after(page("Yeni burs duyurusu", "Sınav tarihi açıklandı", "Ek kontenjan listesi"), 3)
        assertEquals("Yeni burs duyurusu (+1)", change?.text)
        assertTrue(third.unseen)
        // Dönüp duran içerik (önerilen haberler) bir kez haber verilir.
        val (fourth, again) = third.after(page("Sınav tarihi açıklandı"), 4)
        assertNull(again)
        assertNull(fourth.after(page("Yeni burs duyurusu"), 5).second)
    }

    @Test
    fun `fiyat yalnizca dusunce`() {
        val watch = base.copy(mode = WatchMode.PRICE, onlyDrop = true).started(Reading("100 TL", 100.0), 1)
        val (raised, none) = watch.after(Reading("120 TL", 120.0), 2)
        assertNull(none)
        assertEquals("100 TL → 120 TL", raised.change)
        assertFalse(raised.unseen)
        val (dropped, change) = raised.after(Reading("90 TL", 90.0), 3)
        assertTrue(change!!.drop)
        assertEquals("120 TL → 90 TL", dropped.change)
        assertNotNull(watch.copy(onlyDrop = false).after(Reading("120 TL", 120.0), 2).second)
    }

    @Test
    fun `okunamayan denetim degeri silmez`() {
        val watch = base.copy(mode = WatchMode.PRICE).started(Reading("100 TL", 100.0), 1)
        val (failed, change) = watch.after(null, 2)
        assertNull(change)
        assertEquals(1, failed.fails)
        assertEquals("100 TL", failed.text)
        assertEquals(0, failed.after(Reading("100 TL", 100.0), 3).first.fails)
    }

    @Test
    fun `secilen bolum`() {
        val html = "<div class=stok><p>Stokta yok</p></div><p>başka</p>"
        assertEquals("Stokta yok", WatchRules.read(doc(html), WatchMode.PART, "div.stok")?.text)
        assertNull(WatchRules.read(doc(html), WatchMode.PART, "div.olmayan"))
        assertNull(WatchRules.read(doc(html), WatchMode.PART, "::bozuk["))
    }

    @Test
    fun `sirasi gelen`() {
        val hour = 3_600_000L
        val watch = base.copy(hours = 6, checkedAt = 100 * hour)
        assertFalse(watch.due(103 * hour))
        assertTrue(watch.due(106 * hour - 60_000))
        // Saat geri alınmış.
        assertTrue(watch.due(50 * hour))
    }

    @Test
    fun `kayit gidip gelir, bozuk kayit atlanir`() {
        val page = base.copy(mode = WatchMode.PRICE, amount = 12.5, known = listOf(1, -5), change = "x", unseen = true, selector = "#a > b")
        val text = JSONArray().put(page.toJson()).put(JSONObject().put("id", "2")).toString()
        assertEquals(listOf(page), WatchedPage.list(text))
        assertEquals(listOf(base), WatchedPage.list(JSONArray().put(base.toJson()).toString()))
        assertEquals(emptyList<WatchedPage>(), WatchedPage.list(null))
        assertEquals(emptyList<WatchedPage>(), WatchedPage.list("{"))
    }

    @Test
    fun `denetim yolu`() {
        val route = WatchRoute(1080, "a", setOf("b"), setOf("c"))
        assertEquals(route, WatchRoute.parse(route.toJson().toString()))
        assertEquals(WatchRoute(), WatchRoute.parse(WatchRoute().toJson().toString()))
        assertNull(WatchRoute.parse(null))
        // Kendi VPN kuralı olan profil etkin değilse denetlenmez.
        assertFalse(route.allows(base.copy(profileId = "b")))
        assertTrue(route.copy(activeProfile = "b").allows(base.copy(profileId = "b")))
        assertTrue(route.allows(base))
    }
}
