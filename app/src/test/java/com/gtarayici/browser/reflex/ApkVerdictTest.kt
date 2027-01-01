package com.gtarayici.browser.reflex

import com.gtarayici.browser.reflex.ApkVerdict.Finding
import com.gtarayici.browser.reflex.ApkVerdict.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkVerdictTest {
    private fun facts(
        name: String = "Not Defteri",
        packageName: String = "com.ornek.not",
        permissions: Set<String> = emptySet(),
        powers: Set<String> = emptySet(),
        sameOwner: Boolean? = null,
    ) = ApkFacts(name, packageName, permissions, powers, sameOwner)

    private val accessibility = "android.permission.BIND_ACCESSIBILITY_SERVICE"
    private val readSms = "android.permission.READ_SMS"

    @Test
    fun `siradan uygulama sakin gecer`() {
        assertEquals(ApkVerdict(Level.CALM, emptyList()), ApkVerdict.of(facts(permissions = setOf("android.permission.INTERNET"))))
    }

    @Test
    fun `okunamayan dosya icin dikkat denir`() {
        assertEquals(ApkVerdict(Level.CAREFUL, listOf(Finding.UNREADABLE)), ApkVerdict.of(null))
    }

    @Test
    fun `ekrani yoneten ve SMS okuyan uygulama tehlikelidir`() {
        assertEquals(Level.CAREFUL, ApkVerdict.of(facts(powers = setOf(accessibility))).level)
        assertEquals(Level.CAREFUL, ApkVerdict.of(facts(permissions = setOf(readSms))).level)
        assertEquals(Level.DANGER, ApkVerdict.of(facts(permissions = setOf(readSms), powers = setOf(accessibility))).level)
    }

    @Test
    fun `bilinen adi kullanan baska paket sahtedir`() {
        listOf("Instagram", "WhatsApp", "İşCep", "INSTAGRAM", "Ziraat Mobil", "YouTube").forEach {
            assertTrue(it, Finding.FAKE_NAME in ApkVerdict.of(facts(name = it)).findings)
        }
        assertEquals(Level.CALM, ApkVerdict.of(facts(name = "Instagram", packageName = "com.instagram.android")).level)
    }

    @Test
    fun `yuklu uygulamanin yerine baskasinin imzasiyla gelen dosya tehlikelidir`() {
        assertEquals(Level.DANGER, ApkVerdict.of(facts(sameOwner = false)).level)
        assertEquals(Level.CALM, ApkVerdict.of(facts(permissions = setOf(readSms), sameOwner = true)).level)
    }
}
