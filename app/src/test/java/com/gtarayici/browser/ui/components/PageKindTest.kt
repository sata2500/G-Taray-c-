package com.gtarayici.browser.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageKindTest {
    private val everything = PageKind.entries.flatMap { it.tools }.toSet() + setOf("hide_part")

    @Test
    fun kindComesFromPageThenEngine() {
        assertEquals(PageKind.RECIPE, PageKind.of("recipe", readable = true, video = true, installable = false))
        assertEquals(PageKind.ARTICLE, PageKind.of("", readable = true, video = true, installable = true))
        assertEquals(PageKind.ARTICLE, PageKind.of("video", readable = true, video = false, installable = false))
        assertEquals(PageKind.VIDEO, PageKind.of("video", readable = true, video = true, installable = false))
        assertEquals(PageKind.VIDEO, PageKind.of("", readable = false, video = true, installable = true))
        assertEquals(PageKind.APP, PageKind.of("bilinmeyen", readable = false, video = false, installable = true))
        assertEquals(PageKind.OTHER, PageKind.of("", readable = false, video = false, installable = false))
    }

    @Test
    fun suggestionsComeFirstAndPinsFillTheRest() {
        val order = MenuUsage.order(PageKind.ARTICLE, emptyMap(), listOf("find", "hide_part"), everything)
        assertEquals(PageKind.ARTICLE.tools + "hide_part", order)
        // Türü bilinmeyen sayfada yalnızca kullanıcının seçtikleri vardır.
        assertEquals(listOf("find", "hide_part"), MenuUsage.order(PageKind.OTHER, emptyMap(), listOf("find", "hide_part"), everything))
        // O sayfada olmayan araç önerilmez (gizli sekmede "sayfayı izle" yoktur).
        assertTrue("watch" !in MenuUsage.order(PageKind.PRODUCT, emptyMap(), emptyList(), everything - "watch"))
    }

    @Test
    fun oftenUsedToolMovesUp() {
        var usage = ""
        repeat(6) { usage = MenuUsage.add(usage, PageKind.ARTICLE, "save_page") }
        repeat(8) { usage = MenuUsage.add(usage, PageKind.ARTICLE, "hide_part") }
        val order = MenuUsage.order(PageKind.ARTICLE, MenuUsage.parse(usage), emptyList(), everything)
        assertEquals(setOf("save_page", "hide_part"), order.take(2).toSet())
        // Başka türdeki sayfayı etkilemez.
        assertEquals(PageKind.RECIPE.tools, MenuUsage.order(PageKind.RECIPE, MenuUsage.parse(usage), emptyList(), everything))
    }

    @Test
    fun usageStaysSmallAndSurvivesBadText() {
        var usage = "bozuk,=,a=b"
        repeat(500) { usage = MenuUsage.add(usage, PageKind.ARTICLE, "pdf") }
        assertTrue(usage.length < 60)
        assertTrue(MenuUsage.parse(usage).values.all { it <= 20 })
    }
}
