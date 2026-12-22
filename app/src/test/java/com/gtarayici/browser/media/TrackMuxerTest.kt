package com.gtarayici.browser.media

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackMuxerTest {
    @Test
    fun wrappedPrimingFramesAreSkipped() {
        val wrapped = 97_391_526_000L
        assertEquals(1, TrackMuxer.primingSamples(listOf(wrapped, 0, 23_219, 46_439)))
        assertEquals(2, TrackMuxer.primingSamples(listOf(wrapped, wrapped + 23_219, 0)))
        assertEquals(0, TrackMuxer.primingSamples(listOf(0, 83_333, 41_666)))
        // Yayının kendi saati büyük bir sayıdan başlıyorsa kare atılmaz.
        assertEquals(0, TrackMuxer.primingSamples(listOf(wrapped, wrapped + 23_219)))
        assertEquals(0, TrackMuxer.primingSamples(emptyList()))
    }
}
