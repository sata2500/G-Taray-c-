package com.gtarayici.browser.reflex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DangerRulesTest {
    private fun listed(list: List<String>, host: String): Boolean {
        val table = DangerRules.hosts(list.asSequence()).map(DangerRules::hash).toList().sorted()
        return DangerRules.candidates(host).any { DangerRules.contains(table.size, table::get, DangerRules.hash(it)) }
    }

    @Test
    fun `listedeki site ve alt alanlari bulunur`() {
        val list = listOf("# baslik", "kotu.net", "sahte.web.app", "10.20.30.40", "www.giris.xyz")
        for (host in listOf("kotu.net", "a.b.kotu.net", "WWW.kotu.net.", "sahte.web.app", "10.20.30.40", "giris.xyz")) assertTrue(host, listed(list, host))
        for (host in listOf("iyi.net", "kotu.net.tr", "web.app", "baska.web.app", "30.40", "net")) assertFalse(host, listed(list, host))
    }

    @Test
    fun `buyuk siteler listeye girse de engellenmez`() {
        val list = listOf("github.com", "google.com", "turkiye.gov.tr", "pages.dev")
        for (host in listOf("github.com", "docs.google.com", "giris.turkiye.gov.tr", "x.pages.dev")) assertFalse(host, listed(list, host))
    }

    @Test
    fun `resmi yanitta yalnizca alan adlari ve adresler alinir`() {
        val json = """{"models":[{"id":5,"url":"Bedel.lol","type":"domain"},{"id":4,"url":"site.com/yol","type":"url"},{"id":3,"url":"1.2.3.4","type":"ip"},{"id":2,"url":"google.com","type":"domain"}]}"""
        assertEquals(listOf(5L to "bedel.lol", 3L to "1.2.3.4"), DangerRules.official(json))
    }
}
