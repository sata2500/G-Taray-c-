package com.gtarayici.browser.player

import com.gtarayici.browser.Components
import com.gtarayici.browser.diagnostics.Diagnostics
import com.gtarayici.browser.downloads.manager.ProxiedClient
import com.gtarayici.browser.downloads.manager.RequestContext
import com.gtarayici.browser.youtube.YouTubeDownloader
import java.util.concurrent.TimeUnit
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request

/** Seçilen altyazıyı indirir ve okur; alınamazsa boş liste. Videoyla aynı bağlantı (VPN, gizli sekme) kullanılır. */
internal object SubtitleLoader {
    private const val MAX_CHARS = 5_000_000L

    fun load(components: Components, video: WebVideo, subtitle: Subtitle): List<SubtitleCue> = runCatching {
        val youtube = video.youtubeId != null
        val client = if (youtube) ProxiedClient { components.vpn.javaProxy(private = video.private) } else components.downloadQueue.clientFor(video.private)
        val context = RequestContext(referer = subtitle.referer ?: video.pageUrl, private = video.private, contextId = video.sources.firstOrNull()?.context?.contextId)
        val headers = if (youtube) MutableHeaders("User-Agent" to YouTubeDownloader.userAgentFor(subtitle.url)) else context.headersFor(subtitle.url, script = true)
        client.fetch(
            Request(
                subtitle.url,
                headers = headers,
                connectTimeout = 10L to TimeUnit.SECONDS,
                readTimeout = 20L to TimeUnit.SECONDS,
                cookiePolicy = context.cookiePolicy,
                private = video.private,
            ),
        ).use { response ->
            val text = if (response.status == 200) response.body.useBufferedReader { it.readAtMost(MAX_CHARS) } else ""
            SubtitleParser.parse(text).also { if (it.isEmpty()) Diagnostics.log("altyazı boş (HTTP ${response.status}, ${text.length} karakter)", "oynatıcı") }
        }
    }.getOrElse {
        Diagnostics.log("altyazı alınamadı: ${it.javaClass.simpleName}", "oynatıcı")
        emptyList()
    }

    private fun java.io.Reader.readAtMost(limit: Long): String = buildString {
        val buffer = CharArray(8192)
        while (length < limit) {
            val count = read(buffer)
            if (count < 0) break
            append(buffer, 0, count)
        }
    }
}
