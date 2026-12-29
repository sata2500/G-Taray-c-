package com.gtarayici.browser.ui.settings

import com.gtarayici.browser.ui.screens.settings.SettingsPage
import com.gtarayici.browser.ui.screens.settings.matchesSettingQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {
    @Test
    fun `her sayfaya girisen ulasilir`() {
        SettingsPage.entries.forEach { page ->
            val root = generateSequence(page) { it.parent }.take(5).last()
            assertTrue(page.name, root == SettingsPage.REFLEX || root.group != null)
            // Alt sayfa ayrıca girişte durmaz; iki yerde aynı satır olmaz.
            if (page.parent != null) assertEquals(page.name, null, page.group)
        }
    }

    @Test
    fun `gunluk sozcukler ayarlari bulur`() {
        assertTrue(matchesSettingQuery("şifre", "Uygulama parolası"))
        assertTrue(matchesSettingQuery("Sifre", "Uygulama parolası"))
        assertTrue(matchesSettingQuery("doh", "Güvenli DNS"))
        assertTrue(matchesSettingQuery("pip", "Uygulama içinde küçük pencere"))
        assertTrue(matchesSettingQuery("gece", "Tema"))
        assertFalse(matchesSettingQuery("şifre", "Tema"))
    }
}
