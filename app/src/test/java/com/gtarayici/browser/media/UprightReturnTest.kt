package com.gtarayici.browser.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UprightReturnTest {
    @Test
    fun `yalnızca yan tutulan telefon yan sayılır`() {
        listOf(90, 270, 60, 300).forEach { assertTrue("$it", UprightReturn.isSideways(it)) }
        listOf(0, 359, 30, 180, 45, 315).forEach { assertFalse("$it", UprightReturn.isSideways(it)) }
    }
}
