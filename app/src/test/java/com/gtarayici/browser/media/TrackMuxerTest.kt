package com.gtarayici.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMuxerTest {
    /** MPEG-4 AAC-LC ADTS karesi (başlık 7 bayt). */
    private fun frame(payload: Int): ByteArray {
        val length = payload + 7
        return ByteArray(length).also {
            it[0] = 0xFF.toByte()
            it[1] = 0xF1.toByte()
            it[2] = 0x50
            it[3] = (0x40 or (length shr 11)).toByte()
            it[4] = (length shr 3).toByte()
            it[5] = ((length and 7 shl 5) or 0x1F).toByte()
            it[6] = 0xFC.toByte()
        }
    }

    @Test
    fun adtsPacketIsSplitIntoFrames() {
        val data = frame(100) + frame(3000) + frame(1)
        assertEquals(listOf(7 to 100, 114 to 3000, 3121 to 1), TrackMuxer.adtsFrames(data + ByteArray(50), data.size))
    }

    @Test
    fun otherOrBrokenDataIsNotSplit() {
        assertTrue(TrackMuxer.adtsFrames(ByteArray(40), 40).isEmpty())
        val data = frame(100)
        assertTrue(TrackMuxer.adtsFrames(data, data.size - 5).isEmpty())
    }
}
