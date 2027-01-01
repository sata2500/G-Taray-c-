package com.gtarayici.browser.tabs

import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClosedTabRulesTest {
    private fun tab(id: String, url: String = "https://a.example/$id", title: String = id, private: Boolean = false, progress: Int = 100) =
        TabSessionState(id = id, content = ContentState(url = url, title = title, private = private, progress = progress))

    private val state = BrowserState(tabs = listOf(tab("a"), tab("b"), tab("gizli", private = true)))

    private fun closing(action: TabListAction) = ClosedTabRules.closing(state, action).filter(ClosedTabRules::worthKeeping).map { it.id }

    @Test
    fun `kapatilan sekmeler bulunur, gizli sekme hicbir yolla yazilmaz`() {
        assertEquals(listOf("a"), closing(TabListAction.RemoveTabAction("a")))
        assertEquals(listOf("a", "b"), closing(TabListAction.RemoveTabsAction(listOf("a", "b", "gizli"))))
        assertEquals(listOf("a", "b"), closing(TabListAction.RemoveAllTabsAction()))
        assertEquals(listOf("a", "b"), closing(TabListAction.RemoveAllNormalTabsAction))
        assertEquals(emptyList<String>(), closing(TabListAction.RemoveAllPrivateTabsAction))
        assertEquals(emptyList<String>(), closing(TabListAction.RemoveTabAction("gizli")))
        assertEquals(emptyList<String>(), closing(TabListAction.SelectTabAction("a")))
    }

    @Test
    fun `ana sayfa, yerel sayfa ve yalnizca indirme baslatan sekme yazilmaz`() {
        assertFalse(ClosedTabRules.worthKeeping(tab("x", url = "about:blank")))
        assertFalse(ClosedTabRules.worthKeeping(tab("x", url = "file:///data/sayfa.html")))
        assertFalse(ClosedTabRules.worthKeeping(tab("x", url = "https://a.example/dosya.zip", title = "", progress = 10)))
        assertTrue(ClosedTabRules.worthKeeping(tab("x", title = "")))
    }
}
