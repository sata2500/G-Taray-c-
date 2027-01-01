package com.gtarayici.browser.engine

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityGateTest {
    @Test
    fun onlyServicesThatLookAtTheScreenNeedPageContent() {
        val reads = AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT
        val gestures = AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES
        val focus = AccessibilityEvent.TYPE_VIEW_FOCUSED
        assertEquals(listOf(false, false, true, true), listOf(0 to 0, 0 to gestures, 0 to reads, focus to 0).map { AccessibilityGate.readsPages(it.first, it.second) })
    }
}
