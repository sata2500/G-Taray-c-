package com.gtarayici.browser.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProvincesTest {
    @Test
    fun `ingilizce klavyeyle yazilan il taninir`() {
        listOf("Istanbul", "ISTANBUL", "istanbul", "İSTANBUL", "İstanbul", " istanbul ", "Istanbul ili").forEach { assertEquals(it, "İstanbul", Provinces.named(it)) }
        assertEquals("Şanlıurfa", Provinces.named("Sanliurfa"))
        assertEquals("Muş", Provinces.named("mus"))
        assertEquals("Mersin", Provinces.named("İçel"))
        assertNull(Provinces.named("California"))
    }

    @Test
    fun `posta kodundan il`() {
        assertEquals("İstanbul", Provinces.byPostalCode("34710"))
        assertEquals("Adana", Provinces.byPostalCode("01010"))
        assertEquals("Düzce", Provinces.byPostalCode("81000"))
        assertNull(Provinces.byPostalCode("99000"))
        assertNull(Provinces.byPostalCode("3471"))
    }

    @Test
    fun `bos gelen il tamamlanir yabanci adrese dokunulmaz`() {
        assertEquals("İstanbul", Provinces.complete(SavedAddress(city = "Kadıköy"), "Istanbul").region)
        assertEquals("Ankara", Provinces.complete(SavedAddress(city = "Çankaya", postalCode = "06420")).region)
        assertEquals("İzmir", Provinces.complete(SavedAddress(city = "Izmir")).region)
        assertEquals("Bilinmeyen", Provinces.complete(SavedAddress(region = "Bilinmeyen", postalCode = "06420")).region)
        assertEquals("", Provinces.complete(SavedAddress(country = "DE", postalCode = "34117")).region)
    }

    @Test
    fun `acilir listede turkce harf farki sayilmaz`() {
        assertEquals(2, com.gtarayici.browser.autofill.phone.FillValues.pick(listOf("Seçin", "ANKARA", "ISTANBUL"), listOf("İstanbul")))
    }
}
