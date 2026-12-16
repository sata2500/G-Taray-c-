package com.gtarayici.browser.extensions

import com.gtarayici.browser.extensions.AddonCompatibility.Feature
import com.gtarayici.browser.extensions.AddonCompatibility.Limit
import com.gtarayici.browser.extensions.AddonCompatibility.Verdict
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonCompatibilityTest {
    @Test fun treeStyleTabGibiKenarCubuguEklentisi() {
        val manifest = JSONObject(
            """{"name":"TST","permissions":["tabs","menus","sessions","tabGroups"],"optional_permissions":["bookmarks"],
               "sidebar_action":{"default_panel":"sidebar.html"},"commands":{"_execute_sidebar_action":{}}}""",
        )
        val report = AddonCompatibility.analyze(manifest, AddonCompatibility.scanScript("browser.windows.getAll(); chrome.bookmarks.get(x)"))
        assertEquals(Verdict.MAIN_UI_MISSING, report.verdict)
        assertTrue(Limit(Feature.SIDEBAR, optional = false) in report.limits)
        assertTrue(Limit(Feature.MENUS, optional = false) in report.limits)
        assertTrue(Limit(Feature.WINDOWS, optional = false) in report.limits)
        // Yer imleri yalnızca isteğe bağlı izinle kullanılıyor.
        assertTrue(Limit(Feature.BOOKMARKS, optional = true) in report.limits)
    }

    @Test fun dugmesiOlanAmaSagTikKullananEklenti() {
        val manifest = JSONObject("""{"name":"OneTab","browser_action":{},"permissions":["tabs","contextMenus","storage"]}""")
        val report = AddonCompatibility.analyze(manifest)
        assertEquals(Verdict.PARTIAL, report.verdict)
        assertEquals(listOf(Limit(Feature.MENUS, optional = false)), report.limits)
    }

    @Test fun androidOlmayanOzellikYoksaCalisir() {
        val manifest = JSONObject("""{"name":"X","action":{},"permissions":["storage","tabs"]}""")
        assertEquals(Verdict.LIKELY_WORKS, AddonCompatibility.analyze(manifest).verdict)
        assertEquals(Verdict.MADE_FOR_ANDROID, AddonCompatibility.analyze(manifest, amoAndroid = true).verdict)
    }

    @Test fun windowHistoryTarayiciArayuzuSayilmaz() {
        assertEquals(emptySet<Feature>(), AddonCompatibility.scanScript("window.history.back(); history.pushState({}, '')"))
        assertEquals(setOf(Feature.NATIVE_APP), AddonCompatibility.scanScript("browser.runtime.connectNative('x')"))
    }

    @Test fun yorumluManifestOkunur() {
        val manifest = AddonCompatibility.parseManifest("﻿{\n // yorum\n \"name\": \"a//b\", \"browser_specific_settings\": {\"gecko\": {\"id\": \"a@b\"}}\n}")
        assertEquals("a//b", manifest.getString("name"))
        assertEquals("a@b", AddonCompatibility.id(manifest))
    }

    @Test fun kapsayiciSekmeEklentisi() {
        val manifest = JSONObject("""{"name":"MAC","permissions":["contextualIdentities","cookies"],"browser_action":{}}""")
        val report = AddonCompatibility.analyze(manifest, emptySet(), amoAndroid = false)
        assertEquals(Verdict.PARTIAL, report.verdict)
        assertTrue(Limit(Feature.CONTAINERS, optional = false) in report.limits)
    }
}
