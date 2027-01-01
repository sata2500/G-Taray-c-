package com.gtarayici.browser.sites

import com.gtarayici.browser.settings.HistoryKeep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVideoDayTest {
    private fun ShortVideoDay.watch(seconds: Int, limit: Int) = (1..seconds).fold(this) { day, _ -> day.tick(limit) }

    @Test
    fun `sinir dolunca sayac durur, ek sure tam bes dakikadir`() {
        val full = ShortVideoDay(1).watch(5_000, limit = 10)
        assertEquals(600, full.seconds)
        assertTrue(full.over(10))
        val more = full.more(10, 5)
        assertFalse(more.over(10))
        assertEquals(900, more.watch(5_000, 10).seconds)
        assertEquals(1_200, more.watch(5_000, 10).more(10, 5).watch(5_000, 10).seconds)
    }

    @Test
    fun `sinir yoksa hicbir sey sayilmaz`() {
        assertEquals(ShortVideoDay(1), ShortVideoDay(1).watch(100, 0))
        assertFalse(ShortVideoDay(1, seconds = 99_999).over(0))
    }

    @Test
    fun `yeni gunde sifirlanir`() {
        val full = ShortVideoDay(1, seconds = 600, extra = 5)
        assertEquals(full, full.on(1))
        assertEquals(ShortVideoDay(2), full.on(2))
    }

    @Test
    fun `sinir sonradan kucultulunce ek sure yine su andan baslar`() {
        val day = ShortVideoDay(1, seconds = 30 * 60)
        assertTrue(day.over(10))
        assertEquals(35 * 60, day.more(10, 5).watch(5_000, 10).seconds)
    }

    @Test
    fun `gecmis suresi`() {
        val day = 86_400_000L
        assertNull(HistoryKeep.ALWAYS.before(100 * day))
        assertEquals(93 * day, HistoryKeep.DAYS_7.before(100 * day))
        assertEquals(10 * day, HistoryKeep.DAYS_90.before(100 * day))
    }
}
