package com.gtarayici.browser.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlesTest {
    @Test
    fun `YouTube altyazisi satirlar binmeden okunur`() {
        val json = """{"events":[{"tStartMs":0,"dDurationMs":9000,"id":1},
            {"tStartMs":1000,"dDurationMs":4000,"segs":[{"utf8":"mer"},{"utf8":"haba"}]},
            {"tStartMs":2900,"dDurationMs":100,"aAppend":1,"segs":[{"utf8":"\\n"}]},
            {"tStartMs":3000,"dDurationMs":2000,"segs":[{"utf8":"dünya"}]}]}"""
        val cues = SubtitleParser.parse(json)
        assertEquals(listOf(SubtitleCue(1000, 3000, "merhaba"), SubtitleCue(3000, 5000, "dünya")), cues)
        assertEquals("merhaba", SubtitleParser.at(cues, 2999))
        assertEquals("dünya", SubtitleParser.at(cues, 3000))
        assertNull(SubtitleParser.at(cues, 5000))
    }

    @Test
    fun `WebVTT ve SRT okunur, altyazi olmayan dosyalar elenir`() {
        val vtt = "WEBVTT\n\nSTYLE\n::cue {}\n\n1\n00:01.500 --> 00:03.000 align:start\n<b>Tom &amp; Jerry</b>\nikinci satır\n"
        assertEquals(listOf(SubtitleCue(1500, 3000, "Tom & Jerry\nikinci satır")), SubtitleParser.parse(vtt))
        val srt = "\uFEFF1\r\n01:00:01,000 --> 01:00:02,250\r\nselam\r\n\r\n2\r\n01:00:03,000 --> 01:00:04,000\r\ntamam\r\n"
        assertEquals(listOf(SubtitleCue(3_601_000, 3_602_250, "selam"), SubtitleCue(3_603_000, 3_604_000, "tamam")), SubtitleParser.parse(srt))
        assertTrue(SubtitleParser.parse("WEBVTT\n\n00:00.000 --> 00:05.000\nresim.jpg#xywh=0,0,160,90").isEmpty())
        assertTrue(SubtitleParser.parse("WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\n\n00:00.000 --> 00:05.000\na").isEmpty())
        assertTrue(SubtitleParser.parse("").isEmpty() && SubtitleParser.parse("<html>").isEmpty())
    }

    @Test
    fun `yabanci videoda Turkce altyazi acilir, Turkce videoda acilmaz`() {
        val english = Subtitle("https://y/en", "İngilizce", "en-US")
        val spokenEnglish = Subtitle("https://y/en-auto", "İngilizce", "en", automatic = true)
        val turkish = Subtitle("https://y/tr", "Türkçe", "tr")
        val spokenTurkish = Subtitle("https://y/tr-auto", "Türkçe", "tr", automatic = true)

        val translated = SubtitleChooser.withTranslation(listOf(spokenEnglish, english))
        assertEquals("https://y/en&tlang=tr", translated.first().url)
        assertTrue(translated.first().translated && translated.size == 3)
        assertNull(SubtitleChooser.initial(translated, SubtitleChooser.AUTO))
        assertEquals(translated.first(), SubtitleChooser.initial(translated, "tr"))
        assertEquals(english, SubtitleChooser.original(translated, translated.first()))
        assertEquals(turkish, SubtitleChooser.initial(listOf(turkish, english), SubtitleChooser.AUTO))
        assertEquals(english, SubtitleChooser.initial(translated, "en-US"))
        assertNull(SubtitleChooser.initial(translated, SubtitleChooser.OFF))

        assertEquals(turkish, SubtitleChooser.withTranslation(listOf(english, turkish)).first())
        assertNull(SubtitleChooser.initial(SubtitleChooser.withTranslation(listOf(spokenTurkish)), SubtitleChooser.AUTO))
        assertEquals(spokenTurkish, SubtitleChooser.initial(listOf(spokenTurkish), "tr"))
        assertNull(SubtitleChooser.initial(listOf(spokenTurkish, turkish), SubtitleChooser.AUTO))
        assertTrue(SubtitleChooser.withTranslation(emptyList()).isEmpty())
    }
}
