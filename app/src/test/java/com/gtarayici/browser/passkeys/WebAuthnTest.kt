package com.gtarayici.browser.passkeys

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAuthnTest {
    private val create = """{"challenge":"AAECAw","rp":{"id":"ornek.com","name":"Örnek"},"user":{"id":"dXNlcg","name":"ayse","displayName":"Ayşe"},
        "pubKeyCredParams":[{"type":"public-key","alg":-257},{"type":"public-key","alg":-7}],"excludeCredentials":[{"type":"public-key","id":"eski="}]}"""

    private fun verify(publicKey: String, data: ByteArray, hash: ByteArray, signature: String) = Signature.getInstance("SHA256withECDSA").run {
        initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKey.unb64())))
        update(data)
        update(hash)
        verify(signature.unb64())
    }

    @Test
    fun `created key signs in and the signature verifies`() {
        val client = WebAuthn.Client("https://ornek.com", null, null)
        val (key, json) = WebAuthn.create(CreateOptions(create), client, verified = true)
        val made = JSONObject(json).getJSONObject("response")
        val stored = Passkey.parse("g", key.toJson())
        assertEquals(key.copy(guid = "g"), stored)
        val answer = JSONObject(WebAuthn.get(stored, GetOptions("""{"challenge":"CQk","rpId":"ornek.com"}"""), client, verified = true)).getJSONObject("response")
        val clientData = answer.getString("clientDataJSON").unb64()
        val parsed = JSONObject(clientData.decodeToString())
        assertEquals("webauthn.get", parsed.getString("type"))
        assertEquals("CQk", parsed.getString("challenge"))
        assertEquals("https://ornek.com", parsed.getString("origin"))
        assertTrue("https://ornek.com" in clientData.decodeToString())
        assertEquals("dXNlcg", answer.getString("userHandle"))
        assertTrue(verify(made.getString("publicKey"), answer.getString("authenticatorData").unb64(), WebAuthn.sha256(clientData), answer.getString("signature")))
    }

    @Test
    fun `browser supplied hash is what gets signed`() {
        val (key, json) = WebAuthn.create(CreateOptions(create), WebAuthn.Client("https://ornek.com", ByteArray(32), null), verified = true)
        val hash = ByteArray(32) { it.toByte() }
        val answer = JSONObject(WebAuthn.get(key, GetOptions("""{"challenge":"CQk","rpId":"ornek.com"}"""), WebAuthn.Client("https://ornek.com", hash, null), true)).getJSONObject("response")
        assertTrue(verify(JSONObject(json).getJSONObject("response").getString("publicKey"), answer.getString("authenticatorData").unb64(), hash, answer.getString("signature")))
    }

    @Test
    fun `authenticator data layout`() {
        val (key, json) = WebAuthn.create(CreateOptions(create), WebAuthn.Client("https://ornek.com", null, null), verified = true)
        val response = JSONObject(json).getJSONObject("response")
        val data = response.getString("authenticatorData").unb64()
        assertArrayEquals(WebAuthn.sha256("ornek.com".toByteArray()), data.copyOf(32))
        assertEquals(0x5D, data[32].toInt())
        assertEquals(37 + 16 + 2 + 32 + 77, data.size)
        assertEquals(key.credentialId, data.copyOfRange(55, 87).b64())
        // COSE anahtarındaki noktalar açık anahtarla aynı.
        val spki = response.getString("publicKey").unb64()
        assertArrayEquals(spki.copyOfRange(spki.size - 64, spki.size - 32), data.copyOfRange(97, 129))
        assertArrayEquals(spki.copyOfRange(spki.size - 32, spki.size), data.copyOfRange(132, 164))
        val attestation = response.getString("attestationObject").unb64()
        assertArrayEquals(data, attestation.copyOfRange(attestation.size - data.size, attestation.size))
        val unverified = JSONObject(WebAuthn.get(key, GetOptions("""{"challenge":"CQk","rpId":"ornek.com"}"""), WebAuthn.Client("https://ornek.com", null, null), false))
        assertEquals(0x19, unverified.getJSONObject("response").getString("authenticatorData").unb64()[32].toInt())
    }

    @Test
    fun `only keys of the asking site are offered`() {
        val options = CreateOptions(create)
        assertTrue(options.supported)
        assertEquals(setOf("eski"), options.excluded)
        assertFalse(CreateOptions(create.replace("\"alg\":-7", "\"alg\":-8")).supported)
        val a = Passkey("1", "aa", "ornek.com", "", "", "a", "", "")
        val b = a.copy(guid = "2", credentialId = "bb")
        val other = a.copy(guid = "3", rpId = "ornek.com.sahte.com")
        assertEquals(listOf(a, b), GetOptions("""{"challenge":"x","rpId":"ornek.com"}""").matches(listOf(a, b, other)))
        assertEquals(listOf(b), GetOptions("""{"challenge":"x","rpId":"ornek.com","allowCredentials":[{"id":"bb"}]}""").matches(listOf(a, b, other)))
        assertEquals(emptyList<Passkey>(), GetOptions("""{"challenge":"x"}""").matches(listOf(a, b, other)))
    }

    @Test
    fun `an app needs its site's consent`() {
        val print = "AB:CD"
        fun links(relation: String, name: String, found: String) =
            """[{"relation":["$relation"],"target":{"namespace":"android_app","package_name":"$name","sha256_cert_fingerprints":["$found"]}}]"""
        val creds = "delegate_permission/common.get_login_creds"
        assertTrue(AssetLinks.trusts(links(creds, "com.ornek", "ab:cd"), "com.ornek", setOf(print)))
        assertFalse(AssetLinks.trusts(links(creds, "com.ornek", "AB:CE"), "com.ornek", setOf(print)))
        assertFalse(AssetLinks.trusts(links(creds, "com.baska", print), "com.ornek", setOf(print)))
        assertFalse(AssetLinks.trusts(links("delegate_permission/common.handle_all_urls", "com.ornek", print), "com.ornek", setOf(print)))
        assertFalse(AssetLinks.trusts("<html>", "com.ornek", setOf(print)))
    }
}
