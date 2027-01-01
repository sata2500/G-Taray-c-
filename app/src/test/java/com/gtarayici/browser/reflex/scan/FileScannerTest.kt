package com.gtarayici.browser.reflex.scan

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileScannerTest {
    @get:Rule val folder = TemporaryFolder()

    /** Antivirüslerin denendiği zararsız EICAR yazısı; depoda düz durmasın diye parçalı. */
    private val eicar = ("X5O!P%@AP[4\\PZX54(P^)7CC)7}$" + "EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$" + "H+H*").toByteArray()

    private fun list(vararg md5: Pair<String, String>): SignatureList {
        val names = md5.map { it.second }
        val header = JSONObject().put("date", 1L).put("families", JSONArray(names))
            .put("certs", JSONObject().put("ab12", "mSpy")).put("packages", JSONObject().put("com.kotu", "Kotu")).toString().toByteArray()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0x47545A31); writeInt(header.size); write(header)
            writeInt(md5.size)
            md5.withIndex().sortedBy { it.value.first }.forEach { (index, row) ->
                write(row.first.take(12).chunked(2).map { it.toInt(16).toByte() }.toByteArray()); writeShort(index)
            }
            writeInt(0)
        }
        return SignatureList.open(folder.newFile().apply { writeBytes(out.toByteArray()) })
    }

    private val known = "44d88612fea8a8f36de82e1278abb02f" to "Test.Eicar"

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>): File = folder.newFile(name).also { file ->
        ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { (entry, bytes) -> zip.putNextEntry(ZipEntry(entry)); zip.write(bytes); zip.closeEntry() } }
    }

    @Test
    fun finds_known_file_alone_and_in_archive() {
        val list = list("00000000000000000000000000000001" to "A", known, "ffffffffffffffffffffffffffffffff" to "B")
        assertEquals("Test.Eicar", FileScanner(list).scan(folder.newFile("a.com").apply { writeBytes(eicar) }).threat)
        val inner = FileScanner(list).scan(zip("b.zip", "masum.txt" to ByteArray(100), "klasor/kotu.com" to eicar))
        assertEquals("Test.Eicar", inner.threat)
        assertEquals("klasor/kotu.com", inner.inside)
        assertNull(FileScanner(list).scan(folder.newFile("c.txt").apply { writeText("merhaba") }).threat)
        assertEquals("mSpy", list.certificate("AB12"))
        assertEquals("Kotu", list.packageName("com.kotu"))
    }

    @Test
    fun finds_archive_inside_archive() {
        val deep = zip("ic.zip", "kotu.com" to eicar)
        val found = FileScanner(list(known)).scan(zip("dis.zip", "ic.zip" to deep.readBytes()))
        assertEquals("Test.Eicar", found.threat)
        assertEquals("ic.zip/kotu.com", found.inside)
    }

    @Test
    fun broken_list_is_refused() {
        assertTrue(runCatching { SignatureList.open(folder.newFile().apply { writeText("<html>hata</html>") }) }.isFailure)
    }

    @Test
    fun reads_marks_from_code_without_running_it() {
        val code = "dex\n035 xx api.telegram.org/bot123 http://45.67.89.10/panel http://192.168.1.1/ http://8.8.8.8/".toByteArray()
        // Aranan iz parça sınırına denk gelse de bulunur.
        val late = ByteArray(256 * 1024 - 8) { 'a'.code.toByte() } + "stratum+tcp://havuz".toByteArray()
        val facts = FileScanner(null).scan(zip("u.apk", "AndroidManifest.xml" to ByteArray(4), "classes.dex" to code, "classes2.dex" to late, "assets/veri.bin" to code, "lib/arm64-v8a/libjiagu.so" to ByteArray(9)))
        val read = requireNotNull(facts.code)
        assertEquals(setOf("api.telegram.org/bot", "stratum+tcp://"), read.markers)
        assertEquals(listOf("45.67.89.10"), read.addresses)
        assertEquals(listOf("assets/veri.bin"), read.hidden)
        assertEquals("Qihoo 360", read.packer)
    }

    @Test
    fun broken_app_is_called_tampered() {
        val file = folder.newFile("bozuk.apk").apply { writeBytes(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(200)) }
        val facts = FileScanner(null).scan(file)
        assertTrue(facts.partial)
        assertNotNull(facts.code)
        assertTrue(facts.code!!.tampered)
    }

    private fun permissions(vararg names: String) = names.map { "android.permission.$it" }.toSet()

    @Test
    fun structure_of_fake_cargo_app_is_malicious() {
        val verdict = DeepRules.verdict(CodeFacts(markers = setOf("api.telegram.org/bot")), permissions("RECEIVE_SMS", "INTERNET"), emptySet(), known = false)
        assertEquals(listOf(Behaviour.SMS_FORWARD), verdict.behaviours)
        assertTrue(verdict.malicious)
    }

    @Test
    fun ordinary_apps_stay_clean() {
        val browser = CodeFacts(markers = setOf("Ldalvik/system/DexClassLoader;", "application/vnd.android.package-archive", "setComponentEnabledSetting"))
        assertFalse(DeepRules.verdict(browser, permissions("INTERNET", "CAMERA", "REQUEST_INSTALL_PACKAGES"), emptySet(), known = false).suspicious)
        val banker = CodeFacts(markers = setOf("dispatchGesture"))
        assertEquals(0, DeepRules.verdict(banker, permissions("READ_SMS"), permissions("BIND_ACCESSIBILITY_SERVICE"), known = true).score)
    }

    @Test
    fun kinds_from_names() {
        assertEquals(ThreatKind.RANSOM, ThreatNames.kind("Win.Ransomware"))
        assertEquals(ThreatKind.STALKER, ThreatNames.kind("Stalkerware.mSpy"))
        assertEquals(ThreatKind.TEST, ThreatNames.kind("Test.Eicar"))
        assertEquals(ThreatKind.OTHER, ThreatNames.kind("Reported"))
        assertEquals(ThreatKind.TROJAN, ThreatNames.kind("Andr.Trojan.Abc"))
        assertTrue(ThreatNames.forComputer("Win.Trojan"))
    }
}
