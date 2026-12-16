package com.gtarayici.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SyncCryptoTest {
    private val key = SyncKey.generate()
    private val crypto = SyncCrypto(key.derive())

    @Test
    fun sealsAndOpens() {
        val id = crypto.recordId("b", "default\nhttps://ornek.com")
        val box = crypto.seal("b", id, "{\"merhaba\":\"dünya\"}")
        assertEquals("{\"merhaba\":\"dünya\"}", crypto.open("b", id, box))
        assertTrue(!box.contains("merhaba"))
    }

    @Test
    fun sameTextGivesDifferentBoxes() {
        assertNotEquals(crypto.seal("b", "x".repeat(32), "a"), crypto.seal("b", "x".repeat(32), "a"))
    }

    @Test
    fun recordIdsAreStableAndKeyed() {
        val a = crypto.recordId("b", "default\nhttps://ornek.com")
        assertEquals(a, SyncCrypto(SyncKey.parse(key.text)!!.derive()).recordId("b", "default\nhttps://ornek.com"))
        assertEquals(32, a.length)
        assertNotEquals(a, crypto.recordId("l", "default\nhttps://ornek.com"))
        assertNotEquals(a, SyncCrypto(SyncKey.generate().derive()).recordId("b", "default\nhttps://ornek.com"))
    }

    @Test
    fun movedOrTamperedBoxesAreRefused() {
        val id = crypto.recordId("l", "k")
        val box = crypto.seal("l", id, "gizli")
        assertFails { crypto.open("b", id, box) }
        assertFails { crypto.open("l", crypto.recordId("l", "baska"), box) }
        assertFails { SyncCrypto(SyncKey.generate().derive()).open("l", id, box) }
        val bytes = Base64.getDecoder().decode(box)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertFails { crypto.open("l", id, Base64.getEncoder().encodeToString(bytes)) }
        assertFails { crypto.open("l", id, "") }
    }

    private fun assertFails(block: () -> Unit) {
        val failed = runCatching(block).isFailure
        assertTrue("açılmamalıydı", failed)
    }
}
