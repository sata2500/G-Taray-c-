package com.gtarayici.browser.links

import com.gtarayici.browser.links.AppLinkRules.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLinkRulesTest {
    private fun request(
        url: String,
        from: String? = "https://ornek.com/",
        gesture: Boolean = true,
        redirect: Boolean = false,
        direct: Boolean = false,
        subframe: Boolean = false,
        private: Boolean = false,
    ) = LinkRequest(url, from, gesture, redirect, direct, subframe, private)

    private val store = "https://play.google.com/store/apps/details?id=a.b"

    @Test
    fun `baska siteden dokunulan web baglantisinda uygulamaya bakilir`() {
        assertTrue(AppLinkRules.shouldLookUp(request(store), AppLinksMode.ASK))
        assertTrue(AppLinkRules.shouldLookUp(request(store, gesture = false, redirect = true), AppLinksMode.ASK))
        assertEquals(Decision.ASK, AppLinkRules.decide(request(store), AppLinksMode.ASK, alwaysAllowed = false))
        assertEquals(Decision.OPEN, AppLinkRules.decide(request(store), AppLinksMode.ASK, alwaysAllowed = true))
        assertEquals(Decision.OPEN, AppLinkRules.decide(request(store), AppLinksMode.ALWAYS, alwaysAllowed = false))
    }

    @Test
    fun `yazilan adres ayni site cerceve ve kendiliginden gezinme tarayicida kalir`() {
        assertFalse(AppLinkRules.shouldLookUp(request(store, direct = true), AppLinksMode.ALWAYS))
        assertFalse(AppLinkRules.shouldLookUp(request("https://m.youtube.com/watch?v=1", from = "https://www.youtube.com/"), AppLinksMode.ALWAYS))
        assertFalse(AppLinkRules.shouldLookUp(request(store, subframe = true), AppLinksMode.ALWAYS))
        assertFalse(AppLinkRules.shouldLookUp(request(store, gesture = false), AppLinksMode.ALWAYS))
        assertFalse(AppLinkRules.shouldLookUp(request(store), AppLinksMode.NEVER))
    }

    @Test
    fun `dokunmadan gelen site ici yonlendirme tarayicida kalir`() {
        fun ask(from: String, to: String, gesture: Boolean = false) =
            AppLinkRules.shouldLookUp(request(to, from = from, gesture = gesture, redirect = true), AppLinksMode.ASK)
        assertFalse(ask("https://www.ornek.com/", "https://secure.ornek.com/giris"))
        assertFalse(ask("https://www.ornek.com.tr/", "https://secure.ornek.com.tr/giris"))
        assertTrue(ask("https://bir.com.tr/", "https://iki.com.tr/"))
        assertTrue(ask("https://t.co/a", "https://youtube.com/watch?v=1"))
        // Kullanıcının dokunduğu alt alan (ör. Google → Haritalar) yine uygulamada açılabilir.
        assertTrue(ask("https://www.google.com/", "https://maps.google.com/", gesture = true))
    }

    @Test
    fun `yalnizca uygulamanin acabildigi adresler`() {
        val market = "market://details?id=a.b"
        assertTrue(AppLinkRules.shouldLookUp(request(market), AppLinksMode.NEVER))
        assertEquals(Decision.ASK, AppLinkRules.decide(request(market), AppLinksMode.NEVER, alwaysAllowed = false))
        // Reklam çerçevesi dokunulmadan uygulama açtıramaz; sayfa kendiliğinden denerse her ayarda sorulur.
        assertFalse(AppLinkRules.shouldLookUp(request(market, gesture = false, subframe = true), AppLinksMode.ALWAYS))
        assertEquals(Decision.ASK, AppLinkRules.decide(request(market, gesture = false), AppLinksMode.ALWAYS, alwaysAllowed = true))
        assertEquals(Decision.OPEN, AppLinkRules.decide(request("tel:123"), AppLinksMode.ASK, alwaysAllowed = false))
    }

    @Test
    fun `gizli sekmede her zaman sorulur`() {
        listOf(store, "market://details?id=a", "tel:123").forEach {
            assertEquals(Decision.ASK, AppLinkRules.decide(request(it, private = true), AppLinksMode.ALWAYS, alwaysAllowed = true))
        }
    }

    @Test
    fun `tehlikeli semalar hic acilmaz`() {
        listOf("file:///sdcard/a", "content://a/b", "javascript:alert(1)", "data:text/html,a", "about:config", "resource://android/a", "moz-extension://a", "a b:c", "")
            .forEach { assertFalse(it, AppLinkRules.shouldLookUp(request(it), AppLinksMode.ALWAYS)) }
    }

    @Test
    fun `magaza baglantisinin web karsiligi`() {
        assertEquals("https://play.google.com/store/apps/details?id=a.b&hl=tr", AppLinkRules.marketWebUrl("market://details?id=a.b&hl=tr"))
        assertEquals("https://play.google.com/store/search?q=harita", AppLinkRules.marketWebUrl("market://search?q=harita"))
        assertNull(AppLinkRules.marketWebUrl("market://details"))
        assertNull(AppLinkRules.marketWebUrl("intent://details?id=a"))
    }
}
