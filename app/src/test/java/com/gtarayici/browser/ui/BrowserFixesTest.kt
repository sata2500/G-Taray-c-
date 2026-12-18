package com.gtarayici.browser.ui

import com.gtarayici.browser.downloads.manager.RestoredDownloadsMiddleware
import com.gtarayici.browser.ui.controller.BrowserUiState

import com.gtarayici.browser.ui.controller.isOnlyDownload
import com.gtarayici.browser.ui.screens.siteTitle
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.state.createTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserFixesTest {
    @Test
    fun ipAddressesAreNotShortenedOnHome() {
        assertEquals("127.0.0.1", siteTitle("127.0.0.1"))
        assertEquals("192.168.1.1", siteTitle("192.168.1.1"))
        assertEquals("Hurriyet", siteTitle("www.hurriyet.com.tr"))
        assertEquals("Example", siteTitle("m.example.com"))
    }

    @Test
    fun restoredDownloadsKeepFinishedStateAndStopUnfinishedOnes() {
        val base = DownloadState(url = "https://example.com/a.pdf", id = "1", directoryPath = "/indirilenler")
        listOf(DownloadState.Status.COMPLETED, DownloadState.Status.CANCELLED, DownloadState.Status.FAILED).forEach { status ->
            assertEquals(status, RestoredDownloadsMiddleware.restored(base.copy(status = status)).status)
        }
        listOf(DownloadState.Status.DOWNLOADING, DownloadState.Status.PAUSED, DownloadState.Status.INITIATED).forEach { status ->
            assertEquals(DownloadState.Status.FAILED, RestoredDownloadsMiddleware.restored(base.copy(status = status)).status)
        }
    }

    @Test
    fun pageStackReturnsToPageBelow() {
        val ui = BrowserUiState()
        ui.push(Overlay.SETTINGS)
        ui.push(Overlay.PASSWORDS)
        assertEquals(Overlay.PASSWORDS, ui.overlay)
        assertEquals(listOf(Overlay.NONE, Overlay.SETTINGS), ui.pagesBelow)
        ui.pop()
        assertEquals(Overlay.SETTINGS, ui.overlay)
        // Zaten altta olan sayfaya dönülür, yığın büyümez.
        ui.push(Overlay.PASSWORDS)
        ui.push(Overlay.SETTINGS)
        assertEquals(listOf(Overlay.NONE), ui.pagesBelow)
        ui.pop()
        assertEquals(Overlay.NONE, ui.overlay)
        ui.pop()
        assertEquals(Overlay.NONE, ui.overlay)
    }

    @Test
    fun tabsAndSearchAreSkippedWhenGoingBack() {
        val ui = BrowserUiState()
        ui.push(Overlay.TABS)
        ui.push(Overlay.SETTINGS)
        assertEquals(listOf(Overlay.NONE), ui.pagesBelow)
    }

    @Test
    fun blankTabOpenedOnlyForDownloadIsRecognised() {
        val url = "https://example.com/dosya.zip"
        val parent = createTab("https://example.com/")
        assertTrue(isOnlyDownload(createTab("about:blank", parent = parent), url))
        assertTrue(isOnlyDownload(createTab(url, source = SessionState.Source.External.ActionView(null)), url))
        // Kullanıcının kendi açtığı sekme ya da başka bir sayfa kapatılmaz.
        assertFalse(isOnlyDownload(createTab("about:blank"), url))
        assertFalse(isOnlyDownload(createTab("https://example.com/baska", parent = parent), url))
    }
}
