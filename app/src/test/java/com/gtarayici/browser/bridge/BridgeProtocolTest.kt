package com.gtarayici.browser.bridge

import com.gtarayici.browser.bridge.BridgeProtocol.hex
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeProtocolTest {
    /** Araç tarafıyla aynı örnek: tools/device-bridge/ornek.json */
    @Test
    fun `araç programıyla aynı anahtarları ve çerçeveyi üretir`() {
        val h = "BG_wO5SSQc4drdQ1GeaWDgqFtBppoFwygQOqK84VlMoWPE91OlW_AdxT9sCwx-7ni0DG_30lqW4igrmJzvccFEo"
        val p = "BFUPRxAD89-Xw99QaseX9nIfsaH7e49vg9IkSYplyI4kE2CT1wEuUJpzcVy9CwCjzA_0tcAbP_oZarH7MnA2uOY"
        val secret = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM"
        val json = java.io.File("../tools/device-bridge/ornek.json").readText()
        fun field(name: String) = Regex("\"$name\": \"([^\"]+)\"").find(json)!!.groupValues[1]
        val params = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
        val phone = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, ByteArray(32) { 2 }), params))
        val keys = BridgeProtocol.deriveKeys(phone, h, p, secret)
        assertEquals(field("h"), h)
        assertEquals(field("p"), p)
        assertEquals(field("toPhone"), keys.toPhone.hex())
        assertEquals(field("toHost"), keys.toHost.hex())
        assertEquals(field("oda"), BridgeProtocol.roomOf(secret))
        assertEquals(field("kod"), BridgeProtocol.shortCode(h))
        val frame = BridgeProtocol.seal(keys.toPhone, 1, BridgeProtocol.Message(BridgeProtocol.OPEN, 1, "shell:id".toByteArray()).encode())
        assertEquals(field("cerceve"), frame.hex())
        assertNotEquals(keys.toPhone.hex(), BridgeProtocol.deriveKeys(phone, h, p, secret, epoch = 1).toPhone.hex())
    }

    @Test
    fun `sırası ya da içeriği bozulan çerçeve açılmaz`() {
        val key = ByteArray(32) { 7 }
        val frame = BridgeProtocol.seal(key, 5, "merhaba".toByteArray())
        assertArrayEquals("merhaba".toByteArray(), BridgeProtocol.open(key, 5, frame))
        assertThrows(Exception::class.java) { BridgeProtocol.open(key, 6, frame) }
        frame[10] = (frame[10].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { BridgeProtocol.open(key, 5, frame) }
    }

    @Test
    fun `eğride olmayan anahtar kabul edilmez`() {
        val pair = BridgeProtocol.newKeys()
        val key = BridgeProtocol.encodePublic(pair.public as ECPublicKey)
        val bad = java.util.Base64.getUrlDecoder().decode(key).also { it[40] = (it[40].toInt() xor 1).toByte() }
        val secret = BridgeProtocol.randomSecret()
        assertThrows(Exception::class.java) { BridgeProtocol.deriveKeys(pair.private, java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bad), key, secret) }
    }

    @Test
    fun `her bağlantı farklıdır ve araç programının beklediği biçimdedir`() {
        val links = List(20) { BridgeProtocol.link("https://ornek.workers.dev", BridgeProtocol.randomSecret(), BridgeProtocol.encodePublic(BridgeProtocol.newKeys().public as ECPublicKey)) }
        assertEquals(20, links.toSet().size)
        assertTrue(links.all { Regex("^(https?://[^/?#]+)/k#([A-Za-z0-9_-]{43})\\.([A-Za-z0-9_-]{80,100})$").matches(it) })
    }

    @Test
    fun `gönderici yer açılmadan fazlasını yollamaz`() {
        var sent = 0
        var done = 0
        val sender = BridgeSender { sent += it.size }
        sender.write(ByteArray(BridgeProtocol.WINDOW + 10)) { done++ }
        assertEquals(BridgeProtocol.WINDOW to 0, sent to done)
        sender.grant(10)
        assertEquals(BridgeProtocol.WINDOW + 10 to 1, sent to done)
    }

    @Test
    fun `eşleştirmede doğru kod aynı, yanlış kod farklı anahtar verir`() {
        fun run(a: String, b: String): Boolean {
            val phone = Spake2(client = false, a.toByteArray())
            val browser = Spake2(client = true, b.toByteArray())
            return phone.finish(browser.message).contentEquals(browser.finish(phone.message))
        }
        assertTrue(run("123456", "123456"))
        assertTrue(!run("123456", "123457"))
    }

    @Test
    fun `adb anahtarı saklanır ve adb biçiminde yazılır`() {
        val file = java.io.File.createTempFile("anahtar", null).also { it.delete() }
        val key = AdbKey.loadOrCreate(file)
        val again = AdbKey.loadOrCreate(file)
        file.delete()
        assertEquals(key.public.modulus, again.public.modulus)
        key.certificate.verify(key.public)
        val raw = java.util.Base64.getDecoder().decode(key.adbPublicKey.substringBefore(' '))
        assertEquals(524, raw.size)
        val b = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.getInt())
        val word = BigInteger.ONE.shiftLeft(32)
        assertEquals(word - BigInteger.ONE, (BigInteger.valueOf(b.getInt().toLong() and 0xffffffffL) * key.public.modulus).mod(word))
        assertEquals(65537, java.nio.ByteBuffer.wrap(raw, 520, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt())
    }
}
