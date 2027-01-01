package com.gtarayici.browser.player.sound

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechModelFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val content = ByteArray(200_000) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private val names get() = File(folder.root, "modeller").list().orEmpty().toList()

    @Test
    fun `bir kez iner, sonra dosyadan gelir`() {
        var downloads = 0
        val model = SpeechModelFile(folder.root, sha) { file, _ -> downloads++; file.writeBytes(content) }
        assertFalse(model.ready)
        repeat(2) { assertTrue(model.get {}.readBytes().contentEquals(content)) }
        assertTrue(model.ready)
        assertEquals(1, downloads)
        assertEquals(1, names.size)
    }

    @Test
    fun `bozuk ya da degistirilmis dosya kullanilmaz ve silinir`() {
        val model = SpeechModelFile(folder.root, sha) { file, _ -> file.writeBytes(content.copyOf(1000)) }
        assertThrows(IOException::class.java) { model.get {} }
        assertFalse(model.ready)
        assertEquals(emptyList<String>(), names)
    }

    @Test
    fun `yarida kesilen indirme iz birakmaz, sonraki deneme calisir`() {
        var fail = true
        val model = SpeechModelFile(folder.root, sha) { file, _ ->
            file.writeBytes(content)
            if (fail) throw IOException("bağlantı koptu")
        }
        assertThrows(IOException::class.java) { model.get {} }
        assertEquals(emptyList<String>(), names)
        fail = false
        assertTrue(model.get {}.exists())
    }

    @Test
    fun `uygulamadaki ozet depodaki dosyanindir`() {
        val file = File("../modeller/konusma.tflite")
        val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val model = SpeechModelFile(folder.root) { target, _ -> file.copyTo(target) }
        assertEquals(digest, MessageDigest.getInstance("SHA-256").digest(model.get {}.readBytes()).joinToString("") { "%02x".format(it) })
    }
}
