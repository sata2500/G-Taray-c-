package com.gtarayici.browser.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Haber görselinin farklı besleme biçimlerinden ve haber sayfasının başından okunması. */
class FeedImagesParseTest {
    private val now = 1_797_400_000_000L

    private fun rss(item: String) = """<?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/">
          <channel><title>K</title>
            <image><url>https://ornek.com/logo.png</url></image>
            <item><title>Haber</title><link>https://ornek.com/haber/1</link>$item</item>
          </channel>
        </rss>""".toByteArray()

    private fun imageOf(item: String) = FeedParser.parse(rss(item), "x", now).single().image

    @Test
    fun `metin olarak verilen görsel etiketleri okunur`() {
        assertEquals("https://ornek.com/a.jpg", imageOf("<image>https://ornek.com/a.jpg</image>"))
        assertEquals("https://ornek.com/b.jpg", imageOf("<thumbnail>https://ornek.com/b.jpg</thumbnail>"))
        assertEquals("https://ornek.com/c.jpg", imageOf("<ipimage>https://ornek.com/c.jpg</ipimage>"))
    }

    @Test
    fun `media thumbnail ve göreli adres tam adrese çevrilir`() {
        assertEquals("https://ornek.com/d.jpg", imageOf("""<media:thumbnail url="//ornek.com/d.jpg"/>"""))
        assertEquals("https://ornek.com/resim/e.jpg", imageOf("""<media:content url="/resim/e.jpg" medium="image"/>"""))
    }

    @Test
    fun `kanal logosu habere görsel sayılmaz`() {
        assertNull(imageOf("<description>yalnızca metin</description>"))
    }

    @Test
    fun `özetteki tembel yüklenen görsel ve srcset okunur, izleme pikseli atlanır`() {
        val lazy = """<description><![CDATA[<img src="data:image/gif;base64,R0lG" data-src="https://ornek.com/f.jpg"> metin]]></description>"""
        assertEquals("https://ornek.com/f.jpg", imageOf(lazy))
        val srcset = """<description><![CDATA[<img srcset="https://ornek.com/g-480.jpg 480w, https://ornek.com/g-960.jpg 960w"> metin]]></description>"""
        assertEquals("https://ornek.com/g-480.jpg", imageOf(srcset))
        val pixel = """<description><![CDATA[<img src="https://izle.com/p.gif" width="1" height="1"><img src="https://ornek.com/h.jpg">]]></description>"""
        assertEquals("https://ornek.com/h.jpg", imageOf(pixel))
    }

    @Test
    fun `tam adres çözümleme`() {
        assertEquals("https://a.com/x.jpg", FeedParser.absoluteUrl("//a.com/x.jpg", "https://b.com/1"))
        assertEquals("https://b.com/r/x.jpg", FeedParser.absoluteUrl("/r/x.jpg", "https://b.com/haber/1"))
        assertNull(FeedParser.absoluteUrl("data:image/png;base64,AAAA", "https://b.com/1"))
        assertNull(FeedParser.absoluteUrl("javascript:alert(1)", "https://b.com/1"))
    }

    @Test
    fun `og image öncelik sırasıyla bulunur`() {
        val html = """<html><head>
            <meta name="twitter:image" content="https://ornek.com/tw.jpg">
            <meta content="https://ornek.com/og.jpg" property="og:image" />
            </head><body><meta property="og:image" content="https://ornek.com/govde.jpg"></body></html>"""
        assertEquals("https://ornek.com/og.jpg", OgImage.find(html, "https://ornek.com/haber/1"))
    }

    @Test
    fun `og image göreli adres, kaçırılmış karakter ve image_src`() {
        assertEquals(
            "https://ornek.com/i.jpg?a=1&b=2",
            OgImage.find("""<head><meta property='og:image' content='/i.jpg?a=1&amp;b=2'></head>""", "https://ornek.com/h/1"),
        )
        assertEquals(
            "https://cdn.ornek.com/j.jpg",
            OgImage.find("""<head><link rel="image_src" href="https://cdn.ornek.com/j.jpg"></head>""", "https://ornek.com/h/1"),
        )
    }

    @Test
    fun `yer tutucu logo ve görselsiz sayfa null döner`() {
        assertNull(OgImage.find("""<head><meta property="og:image" content="https://ornek.com/static/logo.png"></head>""", "https://ornek.com/1"))
        assertNull(OgImage.find("""<head><title>Başlık</title></head><body>…</body>""", "https://ornek.com/1"))
    }

    @Test
    fun `sayfa kodlaması meta charset ile okunur`() {
        val bytes = """<html><head><meta charset="windows-1254"><title>Ğüş</title></head>""".toByteArray(charset("windows-1254"))
        assertEquals(true, FeedParser.decodeHtml(bytes).contains("Ğüş"))
    }
}
