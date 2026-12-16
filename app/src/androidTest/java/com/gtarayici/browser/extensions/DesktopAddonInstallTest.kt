package com.gtarayici.browser.extensions

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gtarayici.browser.components
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Firefox Eklentileri sitesinde yalnızca masaüstü için işaretlenmiş eklentiler gerçekten indirilip motora kurulur.
 * İnternet gerektirir; sanal telefonda internet yoksa test atlanır. Sonuçlar logcat'e "EklentiTesti" etiketiyle yazılır.
 */
@RunWith(AndroidJUnit4::class)
class DesktopAddonInstallTest {
    private val components = ApplicationProvider.getApplicationContext<Context>().components

    @Test
    fun masaustuEklentileriKurulur() = runBlocking<Unit> {
        // Kimlik → beklenen değerlendirme. Hepsi AMO'da yalnızca "Firefox" (masaüstü) uyumlu.
        val cases = linkedMapOf(
            "onetab" to AddonCompatibility.Verdict.PARTIAL,
            "multi-account-containers" to AddonCompatibility.Verdict.PARTIAL,
            "tree-style-tab" to null,
            "tabliss" to null,
        )
        assumeTrue("İnternet yok", reachable())
        // Motorun izin istemi arayüz olmadan onaylanır.
        val approver = launch(Dispatchers.Main) {
            components.store.flow().map { it.webExtensionPromptRequest }.distinctUntilChanged().collect { request ->
                when (request) {
                    is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> {
                        request.onConfirm(PermissionPromptResponse(isPermissionsGranted = true, isPrivateModeGranted = false))
                        components.store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                    }
                    null -> Unit
                    else -> components.store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                }
            }
        }
        try {
            for ((slug, expected) in cases) {
                val prepared = withTimeout(120_000) { components.desktopAddons.prepare(AmoRef.Addon(slug)) }
                val limits = prepared.report.limits.joinToString { it.feature.name + if (it.optional) "?" else "" }
                Log.i(TAG, "$slug: ${prepared.name} ${prepared.version} → ${prepared.report.verdict} [$limits]")
                expected?.let { assertEquals(slug, it, prepared.report.verdict) }

                val extension = withTimeout(120_000) { install(prepared) }
                Log.i(TAG, "$slug: KURULDU id=${extension.id} açık=${extension.isEnabled()}")
                assertTrue("$slug açık değil", extension.isEnabled())
                val listed = withContext(Dispatchers.Main) { listInstalled() }
                assertTrue("$slug listede yok", listed.any { it.id == extension.id })
                withContext(Dispatchers.Main) { uninstall(extension) }
            }
            // Adla arama da çalışır.
            val found = withTimeout(120_000) { components.desktopAddons.prepare(AmoRef.Query("tree style tab")) }
            Log.i(TAG, "arama 'tree style tab' → ${found.name} (${found.id})")
            assertEquals("treestyletab@piro.sakura.ne.jp", found.id)
            found.file.delete()
        } finally {
            approver.cancel()
        }
    }

    private suspend fun reachable(): Boolean = runCatching {
        withTimeout(60_000) { components.desktopAddons.prepare(AmoRef.Addon("onetab")).file.delete() }
    }.isSuccess

    private suspend fun install(prepared: DesktopAddonInstaller.Prepared): WebExtension = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            components.desktopAddons.install(prepared) { result ->
                if (continuation.isActive) continuation.resumeWith(result)
            }
        }
    }

    private suspend fun listInstalled(): List<WebExtension> = suspendCancellableCoroutine { continuation ->
        components.engine.listInstalledWebExtensions(
            onSuccess = { if (continuation.isActive) continuation.resume(it) },
            onError = { if (continuation.isActive) continuation.resume(emptyList()) },
        )
    }

    private suspend fun uninstall(extension: WebExtension) = suspendCancellableCoroutine { continuation ->
        components.engine.uninstallWebExtension(
            extension,
            onSuccess = { if (continuation.isActive) continuation.resume(Unit) },
            onError = { _, _ -> if (continuation.isActive) continuation.resume(Unit) },
        )
    }

    private companion object {
        const val TAG = "EklentiTesti"
    }
}
