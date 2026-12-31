package com.gtarayici.browser.network

import com.gtarayici.browser.settings.BatterySaverMode
import org.junit.Assert.assertEquals
import org.junit.Test

class BatterySaverPolicyTest {
    private fun auto(level: Int, charging: Boolean = false, system: Boolean = false) =
        BatterySaverPolicy.active(BatterySaverMode.AUTO, PowerState(level, charging, system))

    @Test
    fun opensWhenBatteryIsLow() {
        assertEquals(listOf(false, true, true), listOf(auto(21), auto(20), auto(3)))
    }

    @Test
    fun followsPhoneSaver() = assertEquals(true, auto(80, system = true))

    @Test
    fun staysOffWhileChargingOrUnknown() {
        assertEquals(false, auto(5, charging = true))
        assertEquals(false, auto(-1))
    }

    @Test
    fun manualChoiceWins() {
        assertEquals(true, BatterySaverPolicy.active(BatterySaverMode.ON, PowerState(100, charging = true)))
        assertEquals(false, BatterySaverPolicy.active(BatterySaverMode.OFF, PowerState(2, systemSaver = true)))
    }
}
