package com.gtarayici.browser.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedParserTest {
    private val now = 1_797_400_000_000L

    @Test
    fun `RSS 2_0 ile media content ve CDATA içindeki görsel okunur`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Kanal</title>
                <image><url>https://ornek.com/logo.png</url><title>Logo</title><link>https://ornek.com</link></image>
                <item>
                  <title>Birinci &amp; haber</title>
                  <link>https://ornek.com/1</link>
                  <description><![CDATA[<p>Özet <b>kalın</b> metin&nbsp;burada.</p>]]></description>
                  <pubDate>Wed, 16 Dec 2026 06:40:25 GMT</pubDate>
                  <media:content url="https://ornek.com/1.jpg" medium="image"/>
                </item>
                <item>
                  <title><![CDATA[İkinci haber]]></title>
                  <link>https://ornek.com/2</link>
                  <description><![CDATA[<img src="https://ornek.com/2.webp" /> Görselli özet]]></description>
                  <pubDate>Wed, 16 Dec 2026 09:40:25 +0300</pubDate>
                </item>
                <item>
                  <title>Görsel ekli</title>
                  <link>https://ornek.com/3</link>
                  <enclosure url="https://ornek.com/3.png" type="image/png" length="1"/>
                </item>
              </channel>
            </rss>"""
        val items = FeedParser.parse(xml.toByteArray(), "x", now)
        assertEquals(3, items.size)
        assertEquals("Birinci & haber", items[0].title)
        assertEquals("Özet kalın metin burada.", items[0].summary)
        assertEquals("https://ornek.com/1.jpg", items[0].image)
        assertEquals(1_797_403_225_000L, items[0].published)
        assertEquals("İkinci haber", items[1].title)
        assertEquals("https://ornek.com/2.webp", items[1].image)
        assertEquals("Görselli özet", items[1].summary)
        // Saat dilimi farklı yazılsa da aynı an.
        assertEquals(items[0].published, items[1].published)
        assertEquals("https://ornek.com/3.png", items[2].image)
        // Kanal logosu habere görsel sayılmaz; tarihsiz haber biraz eski sayılır.
        assertTrue(items[2].published < now)
    }

    @Test
    fun `Atom akışı okunur ve kaçırılmış HTML çözülür`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>NTV</title>
              <link href="https://ornek.com/" rel="alternate"/>
              <entry>
                <title type="html">Atom &amp;#252; başlığı</title>
                <link href="https://ornek.com/self.xml" rel="self"/>
                <link href="https://ornek.com/a/1" rel="alternate"/>
                <published>2026-12-16T09:00:00+03:00</published>
                <updated>2026-12-16T10:00:00+03:00</updated>
                <summary type="html">&lt;img src="https://ornek.com/a.jpg"&gt;&lt;p&gt;Atom özeti&lt;/p&gt;</summary>
              </entry>
            </feed>"""
        val items = FeedParser.parse(xml.toByteArray(), "ntv", now)
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("Atom ü başlığı", item.title)
        assertEquals("https://ornek.com/a/1", item.link)
        assertEquals("Atom özeti", item.summary)
        assertEquals("https://ornek.com/a.jpg", item.image)
        assertEquals(java.time.OffsetDateTime.parse("2026-12-16T09:00:00+03:00").toInstant().toEpochMilli(), item.published)
    }

    @Test
    fun `RSS 1_0 RDF ve dc date okunur`() {
        val xml = """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel rdf:about="https://ornek.com"><title>Kanal</title><link>https://ornek.com</link></channel>
              <item rdf:about="https://ornek.com/r1"><title>RDF haber</title><link>https://ornek.com/r1</link><dc:date>2026-12-16T06:00:00Z</dc:date></item>
            </rdf:RDF>"""
        val item = FeedParser.parse(xml.toByteArray(), "rdf", now).single()
        assertEquals("RDF haber", item.title)
        assertEquals(java.time.Instant.parse("2026-12-16T06:00:00Z").toEpochMilli(), item.published)
    }

    @Test
    fun `XML bildirimindeki kodlama kullanılır`() {
        val xml = """<?xml version="1.0" encoding="ISO-8859-9"?><rss><channel><item><title>Şişli'de çığ</title><link>https://ornek.com/t</link></item></channel></rss>"""
        val item = FeedParser.parse(xml.toByteArray(charset("ISO-8859-9")), "t", now).single()
        assertEquals("Şişli'de çığ", item.title)
    }

    @Test
    fun `dış varlıklar çözülmez`() {
        val secret = java.io.File.createTempFile("gizli", ".txt").apply { writeText("GIZLI-ICERIK") }
        val xml = """<?xml version="1.0"?>
            <!DOCTYPE rss [ <!ENTITY xxe SYSTEM "${secret.toURI()}"> ]>
            <rss><channel>
              <item><title>Güvenli</title><link>https://ornek.com/ok</link></item>
              <item><title>&xxe;</title><link>https://ornek.com/xxe</link></item>
            </channel></rss>"""
        val items = FeedParser.parse(xml.toByteArray(), "xxe", now)
        assertTrue(items.none { "GIZLI" in it.title || "GIZLI" in it.summary })
        assertEquals("Güvenli", items.first().title)
        secret.delete()
    }

    @Test
    fun `bozuk ya da HTML yanıt boş liste döner, bağlantısız haber atlanır`() {
        assertTrue(FeedParser.parse("<html><body>Hata</body></html>".toByteArray(), "x", now).isEmpty())
        assertTrue(FeedParser.parse(ByteArray(0), "x", now).isEmpty())
        val xml = """<rss><channel>
            <item><title>Bağlantısız</title></item>
            <item><title>Betik</title><link>javascript:alert(1)</link></item>
            <item><title>Doğru</title><link>https://ornek.com/d</link></item>
            </channel></rss>"""
        assertEquals(listOf("Doğru"), FeedParser.parse(xml.toByteArray(), "x", now).map { it.title })
    }

    @Test
    fun `en çok MAX_ITEMS haber alınır`() {
        val items = (1..60).joinToString("") { "<item><title>H$it</title><link>https://ornek.com/$it</link></item>" }
        assertEquals(FeedParser.MAX_ITEMS, FeedParser.parse("<rss><channel>$items</channel></rss>".toByteArray(), "x", now).size)
    }

    @Test
    fun `tarih biçimleri`() {
        assertNotNull(FeedParser.parseDate("Tue, 3 Jun 2026 11:05:30 GMT"))
        assertNotNull(FeedParser.parseDate("Tue, 03 Jun 2026 11:05:30 +0300"))
        assertNotNull(FeedParser.parseDate("2026-06-03T11:05:30Z"))
        assertNotNull(FeedParser.parseDate("2026-06-03T11:05:30.123+03:00"))
        assertNotNull(FeedParser.parseDate("Tue, 03 Jun 2026 11:05:30 EEST"))
        assertNull(FeedParser.parseDate("dün"))
    }

    @Test
    fun `HTML metne çevrilir`() {
        assertEquals("a b <c> “d”", Html.toText("<p>a</p><br>b &lt;c&gt; &ldquo;d&rdquo;"))
        assertEquals("ç", Html.toText("&#231;"))
        assertEquals("x", Html.toText("<script>kötü()</script>x"))
        assertFalse(Html.toText("<style>p{}</style>y").contains("p{}"))
    }
}
