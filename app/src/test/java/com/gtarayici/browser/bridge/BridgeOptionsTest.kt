package com.gtarayici.browser.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeOptionsTest {
    @Test
    fun `sunucu adresi yalnızca https ve yolsuz olabilir`() {
        assertEquals("https://kopru.ornek.workers.dev", BridgeOptions.cleanServer(" kopru.ornek.workers.dev/ "))
        assertEquals("https://kopru.ornek.dev:8443", BridgeOptions.cleanServer("https://kopru.ornek.dev:8443"))
        listOf("", "http://ornek.dev", "ornek", "https://ornek.dev/k#gizli", "https://a@ornek.dev", "https://ornek.dev?x=1", "iki sözcük.dev").forEach {
            assertNull(it, BridgeOptions.cleanServer(it))
        }
    }

    @Test
    fun `eklenen paketler ayıklanır, kullanıcının kendi tarayıcısı eklenemez`() {
        val options = BridgeOptions(apps = "com.ornek.a, com.ornek.b\ncom.gtarayici.browser; rm -rf com.x;y tek")
        assertEquals(setOf("com.ornek.a", "com.ornek.b"), options.packages)
    }

    @Test
    fun `yaması eski Android 14-16 telefonda köprü açılmaz`() {
        assertFalse(BridgeManager.patchIsSafe(35, "2026-04-05"))
        assertTrue(BridgeManager.patchIsSafe(35, "2026-06-01"))
        assertTrue(BridgeManager.patchIsSafe(33, "2024-01-01"))
        assertTrue(BridgeManager.patchIsSafe(37, "2026-04-01"))
    }

    @Test
    fun `pil sınırı seçilen yüzdede, zaten azken yalnız kapanmaya yakın kapatır`() {
        assertEquals(20, BridgeManager.batteryStop(20, 60))
        assertEquals(5, BridgeManager.batteryStop(20, 20))
        assertEquals(5, BridgeManager.batteryStop(20, 12))
        assertNull(BridgeManager.batteryStop(0, 60))
    }

    @Test
    fun `kilit açılınca açılan USB işlevi okunur`() {
        assertEquals("mtp", BridgeManager.usbFunctions("current_functions=MTP\n      screen_unlocked_functions=MTP\n"))
        assertEquals("mtp,ptp", BridgeManager.usbFunctions("screen_unlocked_functions=MTP|PTP\n"))
        listOf("screen_unlocked_functions=NONE\n", "screen_unlocked_functions=0\n", "screen_unlocked_functions=\n  screen_locked=false", "").forEach { assertNull(it, BridgeManager.usbFunctions(it)) }
    }

    @Test
    fun `ekranın ölçüsü telefondan okunur, değiştirilmişse yenisi geçerlidir`() {
        assertEquals(Triple(1080, 2400, 440), BridgeManager.parseScreen("Physical size: 1080x2400\nPhysical density: 440\n"))
        assertEquals(Triple(720, 1600, 300), BridgeManager.parseScreen("Physical size: 1080x2400\nOverride size: 720x1600\nPhysical density: 440\nOverride density: 300\n"))
        assertNull(BridgeManager.parseScreen("hata"))
    }

    @Test
    fun `ekranda gorunen uygulama yigin listesinden bulunur`() {
        val list = """
            RootTask id=812 bounds=[0,0][1080,2400] displayId=40 userId=0
             configuration={1.0 tr_TR}
              taskId=812: com.ornek.deneme/com.ornek.deneme.Ana bounds=[0,0][1080,2400] userId=0 visible=true topActivity=ComponentInfo{com.ornek.deneme/com.ornek.deneme.Ana}
            RootTask id=700 bounds=[0,0][1080,2400] displayId=0 userId=0
              taskId=700: com.ornek.gizli/.Eski bounds=[0,0][1080,2400] userId=0 visible=false topActivity=null
            RootTask id=701 bounds=[0,0][1080,2400] displayId=0 userId=0
              taskId=701: com.ornek.ana/.Ana bounds=[0,0][1080,2400] userId=0 visible=true topActivity=ComponentInfo{x/y}
        """.trimIndent()
        assertEquals(812 to "com.ornek.deneme", BridgeManager.visibleTask(list, 40))
        assertEquals(701 to "com.ornek.ana", BridgeManager.visibleTask(list, 0))
        assertEquals(null, BridgeManager.visibleTask(list, 7))
    }
}
