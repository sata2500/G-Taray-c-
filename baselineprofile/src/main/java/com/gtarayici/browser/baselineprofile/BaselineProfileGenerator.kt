package com.gtarayici.browser.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Açılış ve sık kullanılan ekranların kod yollarını toplayıp Baseline Profile üretir (bkz. .github/scripts/acilis-profili.sh). */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    /** Yalnızca açılış: bu yollar ayrıca paketin en başına dizilir (Startup Profile), bu yüzden kısa tutulur. */
    @Test
    fun startup() = rule.collect(
        packageName = TARGET_PACKAGE,
        maxIterations = 4,
        stableIterations = 2,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
        skipOnboarding()
        device.waitForIdle()
    }

    /** Sık kullanılan ekranlar: önceden derlenir ama açılış dizilimine girmez. */
    @Test
    fun journeys() = rule.collect(
        packageName = TARGET_PACKAGE,
        maxIterations = 3,
        stableIterations = 2,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait()
        skipOnboarding()
        feedJourney()
        commonJourney()
        browseJourney()
        settingsJourney()
    }
}
