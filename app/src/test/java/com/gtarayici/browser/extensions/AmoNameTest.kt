package com.gtarayici.browser.extensions

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmoNameTest {
    @Test
    fun turkcesiYoksaIngilizceAdKullanilir() {
        val addon = JSONObject("""{"name": {"tr": null, "_default": "en-US", "en-US": "Tree Style Tab"}}""")
        assertEquals("Tree Style Tab", DesktopAddonInstaller.translated(addon, "name"))
    }

    @Test
    fun duzYaziOlarakGelenAd() {
        assertEquals("OneTab", DesktopAddonInstaller.translated(JSONObject("""{"name": "OneTab"}"""), "name"))
        assertNull(DesktopAddonInstaller.translated(JSONObject("""{"name": null}"""), "name"))
    }
}
