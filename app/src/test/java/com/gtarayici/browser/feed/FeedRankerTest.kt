package com.gtarayici.browser.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRankerTest {
    private val now = 1_797_400_000_000L
    private val hour = 3_600_000L

    private fun item(source: String, n: Int, ageHours: Double, title: String = "$source-$n") =
        FeedItem(source, title, "https://$source.com/$n", "", null, now - (ageHours * hour).toLong())

    @Test
    fun `yeni haber eskiden önce gelir`() {
        val ranked = FeedRanker.rank(listOf(item("a", 1, 10.0), item("b", 1, 1.0)), emptyMap(), personal = false, now = now)
        assertEquals(listOf("b-1", "a-1"), ranked.map { it.title })
    }

    @Test
    fun `senin için sekmesinde sık açılan kaynak öne çıkar`() {
        val items = listOf(item("a", 1, 2.0), item("b", 1, 3.0))
        val plain = FeedRanker.rank(items, mapOf("b" to 20), personal = false, now = now)
        val personal = FeedRanker.rank(items, mapOf("b" to 20), personal = true, now = now)
        assertEquals("a-1", plain.first().title)
        assertEquals("b-1", personal.first().title)
    }

    @Test
    fun `aynı bağlantı ve aynı başlık bir kez gösterilir`() {
        val a = item("a", 1, 1.0, title = "Deprem oldu!")
        val b = item("b", 2, 2.0, title = "deprem oldu")
        val c = a.copy(sourceId = "c", title = "Başka başlık")
        val ranked = FeedRanker.rank(listOf(a, b, c), emptyMap(), personal = false, now = now)
        assertEquals(1, ranked.size)
    }

    @Test
    fun `aynı kaynaktan üç haber art arda gelmez`() {
        val items = (1..5).map { item("a", it, it * 0.1) } + item("b", 1, 5.0)
        val ranked = FeedRanker.rank(items, emptyMap(), personal = false, now = now)
        val sources = ranked.map { it.sourceId }
        assertEquals(6, ranked.size)
        assertEquals(listOf("a", "a", "b"), sources.take(3))
    }

    @Test
    fun `tek kaynak kalsa da akış dolar`() {
        val items = (1..20).map { item("a", it, it.toDouble()) }
        assertEquals(20, FeedRanker.rank(items, emptyMap(), personal = true, now = now).size)
    }

    @Test
    fun `kaynak seçimi gizlenenleri ve açılmamış Google kaynaklarını atlar`() {
        val forYou = FeedCatalog.sourcesFor(FeedTopic.FOR_YOU, hidden = setOf("trt-gundem"), google = false, clicked = setOf("sozcu"))
        val ids = forYou.map { it.id }
        assertFalse("trt-gundem" in ids)
        assertTrue("sozcu" in ids)
        assertTrue("habernexus" in ids)
        assertTrue(ids.none { it in FeedCatalog.GOOGLE_IDS })
        val withGoogle = FeedCatalog.sourcesFor(FeedTopic.GUNDEM, emptySet(), google = true, clicked = emptySet())
        assertTrue("google-gundem" in withGoogle.map { it.id })
        val sport = FeedCatalog.sourcesFor(FeedTopic.SPOR, emptySet(), google = true, clicked = emptySet())
        assertTrue(sport.all { FeedTopic.SPOR in it.topics })
        // Katalogda yinelenen kimlik ya da güvensiz adres yok.
        assertEquals(FeedCatalog.ALL.size, FeedCatalog.ALL.map { it.id }.toSet().size)
        assertTrue(FeedCatalog.ALL.all { it.url.startsWith("https://") })
    }
}
