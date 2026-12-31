package com.gtarayici.browser.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightsTest {
    private val paragraphs = listOf(
        "Kıyı kenti Sarıyalı'da belediye, eski tersane alanını halka açık bir parka dönüştürecek projeyi salı günü onayladı. On iki hektarlık alanın yedi hektarı yeşil alan, geri kalanı spor sahaları ve kütüphane olacak. Projenin maliyeti 340 milyon lira; bunun yüzde altmışı bakanlıktan, kalanı belediye bütçesinden karşılanacak.",
        "Tersane 1998'de kapandıktan sonra alan uzun süre boş kaldı. 2015'te buraya bir alışveriş merkezi yapılması planlanmış, ancak mahalle derneklerinin açtığı dava sonucunda mahkeme planı 2018'de iptal etmişti. Dernek başkanı Nermin Aksu, \"On yıldır bunu bekliyorduk\" dedi. Peki bundan sonra ne olacak bu alanda?",
        "Belediye, iki vinçten birinin korunacağını, diğerinin ise güvenlik gerekçesiyle söküleceğini açıkladı. Mimarlar Odası bu karara itiraz etti ve bağımsız bir inceleme istedi. Çalışmaların mart ayında başlaması ve iki yıl sürmesi bekleniyor.",
    )

    private fun article(texts: List<String>, title: String = "Eski tersane parka dönüşüyor") =
        Article("1", "https://ornek.com", title, "", "tr", 0, texts.map { ArticleBlock(ArticleBlock.Kind.PARAGRAPH, it) })

    @Test
    fun `cumleler yazidan aynen ve sirasiyla alinir`() {
        val picked = Highlights.of(article(paragraphs))
        assertEquals(3, picked.size)
        val whole = paragraphs.joinToString(" ")
        val places = picked.map { whole.indexOf(it) }
        assertTrue(places.toString(), places.all { it >= 0 } && places == places.sorted())
        assertTrue(picked.first().startsWith("Kıyı kenti Sarıyalı'da belediye"))
        assertTrue(picked.none { it.endsWith("?") })
    }

    @Test
    fun `kisa yazida bos doner`() = assertEquals(emptyList<String>(), Highlights.of(article(paragraphs.take(1))))

    @Test
    fun `ayni cumle iki kez secilmez`() {
        val repeated = article(paragraphs + "Kıyı kenti Sarıyalı'da belediye, eski tersane alanını halka açık bir parka dönüştürecek projeyi salı günü onayladı.")
        assertEquals(1, Highlights.of(repeated).count { it.startsWith("Kıyı kenti") })
    }

    @Test
    fun `kisaltma ve sira sayisinda bolunmez`() {
        assertEquals(
            listOf("Dr. Aylin Kaya 19. Yüzyıl eserlerini 3.5 milyon liraya aldı.", "A. Demir \"Çok sevindim.\" dedi!", "Sergi 2026'da açılacak."),
            Highlights.split("Dr. Aylin Kaya 19. Yüzyıl eserlerini 3.5 milyon liraya aldı. A. Demir \"Çok sevindim.\" dedi! Sergi 2026'da açılacak."),
        )
    }
}
