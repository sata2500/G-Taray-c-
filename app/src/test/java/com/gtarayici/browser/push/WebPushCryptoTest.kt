package com.gtarayici.browser.push

import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WebPushCryptoTest {
    private fun b(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

    /** RFC 8291, Ek A'daki örnek. */
    private val keys = PushKeys(
        privateKey = b("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"),
        publicKey = b("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),
        auth = b("BTBZMqHH6r4Tts7J_aSIgg"),
    )
    private val body = b(
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
    )

    @Test
    fun `standarttaki ornek cozulur`() {
        assertEquals("When I grow up, I want to be a watermelon", String(WebPushCrypto.decrypt(body, keys)))
    }

    @Test
    fun `degistirilmis ileti kabul edilmez`() {
        val broken = body.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(Exception::class.java) { WebPushCrypto.decrypt(broken, keys) }
        assertThrows(Exception::class.java) { WebPushCrypto.decrypt(ByteArray(30), keys) }
    }

    @Test
    fun `egri disindaki anahtar kabul edilmez`() {
        val forged = body.copyOf().also { it[40] = (it[40] + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { WebPushCrypto.decrypt(forged, keys) }
    }

    @Test
    fun `uretilen anahtarlar dogru boydadir`() = repeat(20) {
        val made = WebPushCrypto.generate()
        assertEquals(32, made.privateKey.size)
        assertEquals(65, made.publicKey.size)
        assertArrayEquals(byteArrayOf(4), made.publicKey.copyOf(1))
    }

    @Test
    fun `belirtec kayit metninden ayrilir`() {
        assertEquals("abc:APA91", GmsPush.token("0:1234:abc:APA91"))
        assertEquals(null, GmsPush.token("bozuk"))
    }
}
