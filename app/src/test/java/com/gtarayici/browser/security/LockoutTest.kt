package com.gtarayici.browser.security

import org.junit.Assert.assertEquals
import org.junit.Test

class LockoutTest {
    private val lockout = Lockout(lengthMs = 30_000, startedElapsed = 1_000, bootCount = 7)

    @Test
    fun countsDownWithTimeSinceBoot() {
        assertEquals(20_000, lockout.remaining(Lockout.Clock(11_000, 7)))
        assertEquals(0, lockout.remaining(Lockout.Clock(90_000, 7)))
    }

    @Test
    fun rebootDoesNotShortenTheWait() {
        val now = Lockout.Clock(500_000, 8)
        assertEquals(30_000, lockout.remaining(now))
        val restarted = lockout.restartedAt(now)
        assertEquals(10_000, restarted.remaining(Lockout.Clock(520_000, 8)))
    }

    @Test
    fun waitDoublesUpToAnHour() {
        assertEquals(listOf(30L, 60L, 120L), (0..2).map { Lockout.length(it) / 1000 })
        assertEquals(3_600L, Lockout.length(50) / 1000)
    }
}
