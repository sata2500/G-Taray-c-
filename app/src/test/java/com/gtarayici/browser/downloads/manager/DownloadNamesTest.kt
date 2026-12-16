package com.gtarayici.browser.downloads.manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadNamesTest {
    @Test
    fun kindsFromExtensionAndMime() {
        assertEquals(MediaKind.VIDEO, DownloadNames.kind("https://e.org/a/b.MP4?token=1"))
        assertEquals(MediaKind.STREAM, DownloadNames.kind("https://e.org/live/index.m3u8#x"))
        assertEquals(MediaKind.AUDIO, DownloadNames.kind("https://e.org/x", "audio/mpeg"))
        assertEquals(MediaKind.DOCUMENT, DownloadNames.kind("https://e.org/rapor.pdf"))
        assertEquals(MediaKind.ARCHIVE, DownloadNames.kind("https://e.org/a.tar.gz"))
        assertEquals(MediaKind.APP, DownloadNames.kind("https://e.org/app.apk"))
        assertEquals(MediaKind.IMAGE, DownloadNames.kind("https://e.org/p", "image/webp; charset=x"))
        assertEquals(MediaKind.OTHER, DownloadNames.kind("https://e.org/page.html"))
    }

    @Test
    fun bidiControlsAreRemoved() {
        // "resim<U+202E>gpj.exe" ekranda "resimexe.jpg" gibi görünür; denetim karakteri atılınca gerçek uzantı belli olur.
        assertEquals("resimgpj.exe", DownloadNames.sanitize("resim\u202Egpj.exe"))
        assertEquals("ab.pdf", DownloadNames.sanitize("a\u2066b\u200F.pdf"))
        assertEquals("a_b.txt", DownloadNames.sanitize("a\u007Fb.txt"))
    }

    @Test
    fun contentDispositionNames() {
        assertEquals("rapor 2026.pdf", DownloadNames.fromContentDisposition("attachment; filename=\"rapor 2026.pdf\""))
        assertEquals("İstanbul.mp4", DownloadNames.fromContentDisposition("attachment; filename=x.mp4; filename*=UTF-8''%C4%B0stanbul.mp4"))
        assertEquals("a_b.zip", DownloadNames.fromContentDisposition("attachment; filename=a/b.zip"))
        assertNull(DownloadNames.fromContentDisposition("inline"))
    }

    @Test
    fun finalNamesGetExtensions() {
        assertEquals("Güzel video.mp4", DownloadNames.finalName("Güzel video", "https://e.org/v?id=1", "video/mp4", MediaKind.VIDEO))
        assertEquals("Haber.mp4", DownloadNames.finalName("Haber", "https://e.org/x/index.m3u8", null, MediaKind.STREAM))
        assertEquals("belge.pdf", DownloadNames.finalName(null, "https://e.org/dosyalar/belge.pdf?dl=1", null, MediaKind.DOCUMENT))
        assertEquals("e.org", DownloadNames.finalName(null, "https://www.e.org/", null, MediaKind.OTHER))
        assertEquals("a_b_c", DownloadNames.sanitize("a:b?c"))
        assertEquals(120, DownloadNames.sanitize("x".repeat(300) + ".pdf").length)
    }

    @Test
    fun pageScanParsingDedupesAndClassifies() {
        val json = JSONObject(
            """
            {"type":"resources","title":"Sayfa","blob":true,"items":[
              {"url":"https://e.org/v.mp4","type":"video","w":1280,"h":720,"duration":95},
              {"url":"https://e.org/v.mp4","type":"media"},
              {"url":"https://e.org/s/master.m3u8","type":"video"},
              {"url":"https://e.org/kitap.pdf","type":"link","text":"Kitabı indir"},
              {"url":"blob:https://e.org/123","type":"video"},
              {"url":"https://e.org/f.jpg","type":"image","w":800,"h":600}
            ]}
            """.trimIndent(),
        )
        val scan = PageScan.parse(json)
        assertEquals(4, scan.resources.size)
        assertEquals(true, scan.hasStreamingVideo)
        val video = scan.resources.first { it.url.endsWith("v.mp4") }
        assertEquals(MediaKind.VIDEO, video.kind)
        assertEquals(1280, video.width)
        assertEquals(95, video.durationSeconds)
        assertEquals(MediaKind.STREAM, scan.resources.first { it.url.endsWith(".m3u8") }.kind)
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.STREAM, MediaKind.DOCUMENT, MediaKind.IMAGE), scan.groups.keys.toList())
    }

    @Test
    fun generatedNamesAreReplacedWithReadableOnes() {
        val github = "https://release-assets.githubusercontent.com/github-production-release-asset/1/" +
            "6f1c2a4e-1b2c-4d5e-8f90-123456789abc?sp=r&response-content-disposition=attachment%3B%20filename%3Dg-tarayici-0.32.0.apk" +
            "&response-content-type=application%2Fvnd.android.package-archive"
        assertEquals("g-tarayici-0.32.0.apk", DownloadNames.preferReadable("6f1c2a4e-1b2c-4d5e-8f90-123456789abc", null, github))
        assertEquals("g-tarayici-0.32.0.apk", DownloadNames.fromSignedUrl(github))
        // Sunucunun Content-Disposition adı imzalı adresten önce gelir.
        assertEquals("sunucu.apk", DownloadNames.preferReadable("6f1c2a4e-1b2c-4d5e-8f90-123456789abc.bin", "sunucu.apk", github))
        // Anlamlı ad olduğu gibi kalır; daha iyisi yoksa UUID de kalır.
        assertEquals("rapor.pdf", DownloadNames.preferReadable("rapor.pdf", "baska.pdf", github))
        assertEquals("0123456789abcdef0123456789abcdef", DownloadNames.preferReadable("0123456789abcdef0123456789abcdef", null, "https://e.org/x"))
        assertEquals("belge.pdf", DownloadNames.preferReadable(null, "belge.pdf", "https://e.org/x"))
        // Azure imzalı adresi (rscd).
        assertEquals("veri.zip", DownloadNames.fromSignedUrl("https://x.blob.core.windows.net/c/abc?rscd=attachment%3B+filename%3D%22veri.zip%22"))
        assertNull(DownloadNames.fromSignedUrl("https://e.org/a.apk?x=1"))
    }

    @Test
    fun generatedNameDetection() {
        assertEquals(true, DownloadNames.looksGenerated("6f1c2a4e-1b2c-4d5e-8f90-123456789abc"))
        assertEquals(true, DownloadNames.looksGenerated("6F1C2A4E-1B2C-4D5E-8F90-123456789ABC.apk"))
        assertEquals(false, DownloadNames.looksGenerated("g-tarayici-0.32.0.apk"))
        assertEquals(false, DownloadNames.looksGenerated("cafe.png"))
    }
}
