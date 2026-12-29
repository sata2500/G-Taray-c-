package com.gtarayici.browser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateTabsKeepTest {
    private val start = 1_000_000L
    private fun after(minutes: Long) = start + minutes * 60_000

    @Test
    fun `sure dolunca kapanir, dolmadan kapanmaz`() {
        assertFalse(PrivateTabsKeep.MINUTES_15.expired(start, after(15)))
        assertTrue(PrivateTabsKeep.MINUTES_15.expired(start, after(16)))
        assertFalse(PrivateTabsKeep.WEEK_1.expired(start, after(6 * 24 * 60)))
        assertTrue(PrivateTabsKeep.WEEK_1.expired(start, after(8 * 24 * 60)))
    }

    @Test
    fun `hicbir zaman secilince sure dolmaz`() = assertFalse(PrivateTabsKeep.ALWAYS.expired(0, Long.MAX_VALUE))

    @Test
    fun `uygulama kapaninca seceneginde zamanlayici ve kayit yoktur`() {
        assertFalse(PrivateTabsKeep.APP_CLOSED.expired(0, Long.MAX_VALUE))
        assertEquals(PrivateTabsKeep.entries - PrivateTabsKeep.APP_CLOSED, PrivateTabsKeep.entries.filter { it.stored })
    }

    @Test
    fun `telefonun saati geri alinirsa sekmeler kapanmaz`() = assertFalse(PrivateTabsKeep.HOUR_1.expired(start, start - 1))
}
