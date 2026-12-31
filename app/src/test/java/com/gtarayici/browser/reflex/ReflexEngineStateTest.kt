package com.gtarayici.browser.reflex

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflexEngineStateTest {
    @Test
    fun `liste ve kural sayisi motorun bildirdigi listelerden toplanir`() {
        val state = ReflexEngineState(on = true).with(
            JSONObject(
                """{"type":"state","ready":820,"updating":false,"updated":5000,"lists":[
                {"key":"easylist","rules":70000,"updated":1000},{"key":"TUR-0","rules":3500,"updated":5000}]}""",
            ),
        )
        assertTrue(state.ready)
        assertEquals(2, state.lists)
        assertEquals(73_500, state.rules)
        assertEquals(5_000L, state.updatedAt)
        assertFalse(state.updating)
    }

    @Test
    fun `kume adlari saklanip geri okunur`() {
        val lists = ReflexLists(annoyances = true, social = false, cookies = true, links = false)
        assertEquals(setOf("annoyances", "cookies"), lists.names())
        assertEquals(lists, ReflexLists.of(lists.names()))
        assertFalse(lists.toJson().optBoolean("links"))
    }
}
