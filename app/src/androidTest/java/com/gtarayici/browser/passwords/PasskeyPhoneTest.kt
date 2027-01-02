package com.gtarayici.browser.passwords

import android.content.pm.PackageManager
import androidx.credentials.provider.CallingAppInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.gtarayici.browser.passkeys.Callers
import com.gtarayici.browser.passkeys.CreateOptions
import com.gtarayici.browser.passkeys.GetOptions
import com.gtarayici.browser.passkeys.WebAuthn
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Geçiş anahtarının telefondaki tarafı: Android'in şifreleme kütüphanesi ve isteyenin kimliği. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class PasskeyPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val callers = Callers(context)

    private fun caller(name: String, origin: String?) =
        CallingAppInfo(name, context.packageManager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!, origin)

    @Test
    fun createsAndSigns() {
        val client = WebAuthn.Client("https://ornek.com", ByteArray(32), null)
        val options = CreateOptions("""{"challenge":"AAEC","rp":{"id":"ornek.com","name":"Ö"},"user":{"id":"dQ","name":"a","displayName":"A"},"pubKeyCredParams":[{"type":"public-key","alg":-7}]}""")
        val (key, _) = WebAuthn.create(options, client, true)
        val answer = JSONObject(WebAuthn.get(key, GetOptions("""{"challenge":"CQ","rpId":"ornek.com"}"""), client, true))
        assertTrue(answer.getJSONObject("response").getString("signature").length > 80)
    }

    @Test
    fun ownBrowserMayNameTheSite() {
        assertEquals("https://ornek.com", callers.client(caller(context.packageName, "https://ornek.com"), "ornek.com", ByteArray(32))?.origin)
    }

    @Test
    fun anUnknownAppMayNotNameTheSite() {
        assertNull(callers.client(caller("com.android.settings", "https://ornek.com"), "ornek.com", null))
        // Sitenin güvendiğini yayımlamadığı uygulama da anahtar alamaz.
        assertNull(callers.client(caller("com.android.settings", null), "google.com", null))
    }

    @Test
    fun aKnownBrowserMayNameTheSite() {
        val chrome = runCatching { caller("com.android.chrome", "https://ornek.com") }.getOrNull() ?: return
        assertNotNull(callers.client(chrome, "ornek.com", null))
    }
}
