package com.gtarayici.browser.youtube

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gtarayici.browser.Components
import java.net.Proxy
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import java.util.Locale

/** İndirme seçeneği: tek dosya (sesli video veya yalnız ses) ya da birleştirilecek görüntü + ses. */
data class YouTubeOption(
    val label: String,
    val detail: String,
    val videoUrl: String?,
    val audioUrl: String?,
    val extension: String,
    val mimeType: String,
    /** Görüntü yüksekliği (yalnız seste 0). */
    val height: Int = 0,
) {
    val needsMerge: Boolean get() = videoUrl != null && audioUrl != null
    val audioOnly: Boolean get() = videoUrl == null
}

/** Oynatma listesindeki bir öğe. */
data class PlaylistItem(val url: String, val title: String, val uploader: String?, val durationSeconds: Long)

/** Oynatma listesi (YouTube, YouTube Müzik, SoundCloud, Bandcamp, PeerTube…). */
data class Playlist(val name: String, val uploader: String?, val items: List<PlaylistItem>, val complete: Boolean)

/**
 * Toplu indirmede istenen kalite. Her öğe sırası gelince bu tercihe en yakın biçimle çözülür: seçilen yükseklik yoksa
 * altındaki en iyi, o da yoksa en düşük olan.
 */
enum class BatchQuality(val maxHeight: Int, val audio: Boolean) {
    AUDIO(0, true), P360(360, false), P480(480, false), P720(720, false), P1080(1080, false), BEST(Int.MAX_VALUE, false);

    fun pick(options: List<YouTubeOption>): YouTubeOption? {
        if (audio) return options.firstOrNull { it.audioOnly && it.extension == "m4a" } ?: options.firstOrNull { it.audioOnly }
        val videos = options.filterNot { it.audioOnly }
        return videos.filter { it.height <= maxHeight }.maxByOrNull { it.height }
            ?: videos.minByOrNull { it.height }
            ?: options.firstOrNull()
    }
}

data class YouTubeVideo(
    val title: String,
    val uploader: String,
    val options: List<YouTubeOption>,
    /** Canlı yayının adresi (HLS); yalnızca oynatıcı içindir, indirilemez. */
    val liveUrl: String? = null,
    /** YouTube'un verdiği altyazılar; yalnızca oynatıcı için istenir. */
    val subtitles: List<com.gtarayici.browser.player.Subtitle> = emptyList(),
    val chapters: List<com.gtarayici.browser.player.Chapter> = emptyList(),
)

/**
 * YouTube videolarını NewPipe Extractor ile çözümler. Akış adresleri doğrudan YouTube'dan alınır;
 * Google hesabı veya resmi API gerekmez. Ağ istekleri, açıksa tarayıcı VPN'i üzerinden gider.
 */
class YouTubeDownloader(private val context: Context, private val components: Components) {
    private val initialized by lazy {
        init { components.vpn.javaProxy(private = privateRequest) }
        true
    }

    /** Son çözümleme gizli sekmeden mi istendi (VPN yalnızca gizli sekmelerdeyse bağlantıyı belirler). */
    @Volatile private var privateRequest = false

    /** [live]: indirilebilir biçim yoksa canlı yayının adresi de yeterlidir. */
    suspend fun fetch(pageUrl: String, private: Boolean = false, live: Boolean = false): Result<YouTubeVideo> = withContext(Dispatchers.IO) {
        runCatching {
            privateRequest = private
            check(initialized)
            extract(pageUrl, live)
        }
    }

    /**
     * Oynatma listesini okur. [onPage] her yeni sayfada o ana kadarki listeyle çağrılır (uzun listeler parça parça gelir).
     * En fazla [limit] öğe alınır.
     */
    suspend fun fetchPlaylist(url: String, private: Boolean = false, limit: Int = MAX_PLAYLIST_ITEMS, onPage: (Playlist) -> Unit = {}): Result<Playlist> =
        withContext(Dispatchers.IO) {
            runCatching {
                privateRequest = private
                check(initialized)
                val extractor = NewPipe.getServiceByUrl(url).getPlaylistExtractor(url)
                extractor.fetchPage()
                val name = extractor.name.orEmpty()
                val uploader = runCatching { extractor.uploaderName }.getOrNull()?.takeIf { it.isNotBlank() }
                val items = mutableListOf<PlaylistItem>()
                var page = extractor.initialPage
                while (true) {
                    page.items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>().forEach { item ->
                        if (items.size < limit && items.none { it.url == item.url }) {
                            items += PlaylistItem(item.url, item.name, item.uploaderName?.takeIf { it.isNotBlank() }, item.duration)
                        }
                    }
                    val more = page.hasNextPage() && items.size < limit
                    onPage(Playlist(name, uploader, items.toList(), complete = !more))
                    if (!more) break
                    page = extractor.getPage(page.nextPage)
                }
                Playlist(name, uploader, items, complete = true)
            }
        }

    /**
     * Listedeki öğeleri sıraya alır. Öğelerin indirme adresleri sırası gelince çözülür (yüzlerce öğe anında sıraya girer;
     * akış adreslerinin süresi beklerken dolmaz). [folder] verilirse dosyalar İndirilenler/[folder] içine kaydedilir.
     */
    fun startBatch(items: List<PlaylistItem>, quality: BatchQuality, folder: String?, batch: String, private: Boolean) {
        val jobs = items.map { item ->
            YouTubeJob(
                id = YouTubeDownloads.PREFIX + java.util.UUID.randomUUID(),
                private = private,
                pageUrl = item.url,
                title = item.title,
                videoUrl = null,
                audioUrl = null,
                extension = if (quality.audio) "m4a" else "mp4",
                mime = if (quality.audio) "audio/mp4" else "video/mp4",
                notificationId = 0,
                quality = quality.name,
                folder = folder,
                batch = batch,
            )
        }
        YouTubeDownloads.enqueue(jobs)
        ContextCompat.startForegroundService(
            context,
            Intent(context, YouTubeDownloadService::class.java).setAction(YouTubeDownloadService.ACTION_ENQUEUE),
        )
    }

    /** [private]: gizli sekmeden indirilen dosya yalnızca gizli indirmelerde listelenir. */
    fun start(video: YouTubeVideo, option: YouTubeOption, pageUrl: String? = null, private: Boolean = false) {
        val intent = Intent(context, YouTubeDownloadService::class.java)
            .putExtra(YouTubeDownloadService.EXTRA_PRIVATE, private)
            .putExtra(YouTubeDownloadService.EXTRA_PAGE_URL, pageUrl)
            .putExtra(YouTubeDownloadService.EXTRA_TITLE, video.title)
            .putExtra(YouTubeDownloadService.EXTRA_VIDEO_URL, option.videoUrl)
            .putExtra(YouTubeDownloadService.EXTRA_AUDIO_URL, option.audioUrl)
            .putExtra(YouTubeDownloadService.EXTRA_EXTENSION, option.extension)
            .putExtra(YouTubeDownloadService.EXTRA_MIME, option.mimeType)
        ContextCompat.startForegroundService(context, intent)
    }

    companion object {
        const val MAX_PLAYLIST_ITEMS = 500

        /** Adres bir oynatma listesi mi (YouTube listesi ya da karışımı, YouTube Müzik, SoundCloud seti, Bandcamp albümü…)? */
        fun isPlaylistPage(url: String): Boolean = runCatching {
            if (!url.startsWith("http")) return false
            NewPipe.getServiceByUrl(url).playlistLHFactory?.acceptUrl(url) == true
        }.getOrDefault(false)

        /** Liste kimliği taşıyan video adresinden listenin adresi ("watch?v=…&list=…" → "playlist?list=…"). */
        fun playlistUrl(url: String): String? {
            val list = runCatching { URI(url).rawQuery }.getOrNull().orEmpty().split('&')
                .firstOrNull { it.startsWith("list=") }?.substringAfter('=')?.takeIf { it.isNotBlank() } ?: return null
            val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            return if (host.contains("music.youtube.com")) "https://music.youtube.com/playlist?list=$list" else "https://www.youtube.com/playlist?list=$list"
        }

        const val USER_AGENT = "Mozilla/5.0 (Android 15; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0"

        /**
         * Akışın isteneceği tarayıcı kimliği. NewPipe'ın visionOS istemcisinden gelen adresler o istemcinin kimliğiyle
         * istenmeli (NewPipe uygulaması da böyle yapar); kimlik uyuşmazsa YouTube bağlantıyı yavaşlatabilir ya da reddedebilir.
         */
        fun userAgentFor(url: String): String = runCatching {
            if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(Localization("tr", "TR")) else null
        }.getOrNull() ?: USER_AGENT

        /** NewPipe'ı başlatır. [proxy] null dönerse sistemin varsayılan ağ ayarı kullanılır. */
        fun init(proxy: () -> Proxy?) {
            NewPipe.init(HttpDownloader(proxy), Localization("tr", "TR"), ContentCountry("TR"))
        }

        private fun subtitles(extractor: org.schabi.newpipe.extractor.stream.StreamExtractor): List<com.gtarayici.browser.player.Subtitle> =
            runCatching { extractor.getSubtitles(MediaFormat.VTT) }.getOrDefault(emptyList()).map {
                com.gtarayici.browser.player.Subtitle(
                    // json3 satırları tekrarsız verir; VTT'de otomatik altyazının satırları üst üste biner.
                    url = it.content.replace("fmt=vtt", "fmt=json3"),
                    name = it.displayLanguageName,
                    language = it.languageTag,
                    automatic = it.isAutoGenerated,
                )
            }

        /** Videonun bölümleri; tek bölüm bölüm sayılmaz. */
        private fun chapters(extractor: org.schabi.newpipe.extractor.stream.StreamExtractor) =
            runCatching { extractor.streamSegments }.getOrNull().orEmpty()
                .map { com.gtarayici.browser.player.Chapter(it.startTimeSeconds * 1000L, it.title) }
                .takeIf { it.size > 1 }.orEmpty()

        /** Video sayfasını çözümler ve indirme seçeneklerini üretir (ağ isteği yapar). */
        fun extract(pageUrl: String, live: Boolean = false): YouTubeVideo {
            val extractor = serviceFor(pageUrl).getStreamExtractor(canonicalUrl(pageUrl))
            extractor.fetchPage()

            val progressive = extractor.videoStreams
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == MediaFormat.MPEG_4 && it.isUrl }
                .sortedByDescending { it.height }
            val videoOnly = extractor.videoOnlyStreams
                .filter {
                    it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == MediaFormat.MPEG_4 &&
                        it.isUrl && it.codec.orEmpty().startsWith("avc1")
                }
                .sortedWith(compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }.thenByDescending { it.fps })
                .distinctBy { it.height }
            val audio = extractor.audioStreams
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            val bestM4a = audio.filter { it.format == MediaFormat.M4A }
                .filter { it.audioTrackType == null || it.audioTrackType?.name == "ORIGINAL" }
                .ifEmpty { audio.filter { it.format == MediaFormat.M4A } }
                .maxByOrNull { it.averageBitrate }
            val bestOpus = audio.filter { it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.WEBMA }
                .maxByOrNull { it.averageBitrate }

            val options = mutableListOf<YouTubeOption>()
            if (bestM4a != null) {
                videoOnly.filter { it.height > (progressive.firstOrNull()?.height ?: 0) }.forEach { video ->
                    options += YouTubeOption(
                        label = "Video ${video.height}p${if (video.fps > 30) " ${video.fps}fps" else ""}",
                        detail = withSize("MP4 · görüntü ve ses birleştirilir", video, bestM4a),
                        videoUrl = video.content,
                        audioUrl = bestM4a.content,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        height = video.height,
                    )
                }
            }
            progressive.forEach { video ->
                options += YouTubeOption("Video ${video.height}p", withSize("MP4 · hızlı", video), video.content, null, "mp4", "video/mp4", video.height)
            }
            bestM4a?.let {
                options += YouTubeOption("Yalnız ses", withSize("M4A · ${it.averageBitrate.coerceAtLeast(0)} kbps", it), null, it.content, "m4a", "audio/mp4")
            }
            bestOpus?.let {
                options += YouTubeOption("Yalnız ses", withSize("Opus (WebM) · ${it.averageBitrate.coerceAtLeast(0)} kbps", it), null, it.content, "webm", "audio/webm")
            }
            // SoundCloud, Bandcamp gibi servislerde ses çoğu zaman MP3'tür.
            audio.filter { it.format == MediaFormat.MP3 }.maxByOrNull { it.averageBitrate }?.let {
                options += YouTubeOption("Yalnız ses", withSize("MP3 · ${it.averageBitrate.coerceAtLeast(0)} kbps", it), null, it.content, "mp3", "audio/mpeg")
            }
            val liveUrl = if (live) runCatching { extractor.hlsUrl }.getOrNull()?.takeIf { it.isNotBlank() } else null
            check(options.isNotEmpty() || liveUrl != null) { "Bu video için indirilebilir bir biçim bulunamadı" }
            return YouTubeVideo(extractor.name, extractor.uploaderName.orEmpty(), options, liveUrl, if (live) subtitles(extractor) else emptyList(), if (live) chapters(extractor) else emptyList())
        }

        /**
         * Aynı kalitenin (itag) güncel akış adreslerini alır. YouTube adresleri birkaç saat sonra geçersizleşir; uzun süren
         * ya da yeniden denenen indirmeler kaldığı yerden bu adreslerle sürer.
         */
        fun freshUrls(pageUrl: String, videoItag: Int?, audioItag: Int?): Pair<String?, String?> {
            val extractor = serviceFor(pageUrl).getStreamExtractor(canonicalUrl(pageUrl))
            extractor.fetchPage()
            val videos = extractor.videoOnlyStreams + extractor.videoStreams
            val video = videoItag?.let { itag ->
                videos.firstOrNull { it.itag == itag && it.isUrl }?.content ?: error("Bu kalite artık sunulmuyor")
            }
            val audio = audioItag?.let { itag ->
                extractor.audioStreams.firstOrNull { it.itag == itag && it.isUrl }?.content ?: error("Bu ses biçimi artık sunulmuyor")
            }
            return video to audio
        }

        /** Seçeneğin yanına yaklaşık dosya boyutu eklenir (bilinmiyorsa eklenmez); büyük indirmeler önceden görünsün. */
        private fun withSize(detail: String, vararg streams: Stream): String {
            val lengths = streams.map { runCatching { it.itagItem?.contentLength ?: -1L }.getOrDefault(-1L) }
            if (lengths.any { it <= 0 }) return detail
            return sizeLabel(lengths.sum())?.let { "$detail · $it" } ?: detail
        }

        /** 24_944_676 → "~25 MB", 3_400_000 → "~3,4 MB", 1_250_000_000 → "~1,3 GB" */
        internal fun sizeLabel(bytes: Long): String? {
            if (bytes <= 0) return null
            val tr = Locale.forLanguageTag("tr-TR")
            val mb = bytes / 1_000_000.0
            return when {
                mb >= 1000 -> String.format(tr, "~%.1f GB", mb / 1000)
                mb >= 10 -> String.format(tr, "~%.0f MB", mb)
                else -> String.format(tr, "~%.1f MB", mb.coerceAtLeast(0.1))
            }
        }

        fun isVideoPage(url: String): Boolean = videoId(url) != null

        fun videoId(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = uri.host?.removePrefix("www.")?.removePrefix("m.") ?: return null
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            val query = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            return when {
                host == "youtu.be" -> segments.firstOrNull()
                host == "youtube.com" || host == "music.youtube.com" -> when {
                    uri.path == "/watch" -> query["v"]
                    segments.firstOrNull() in setOf("shorts", "live", "embed") -> segments.getOrNull(1)
                    else -> null
                }
                else -> null
            }?.takeIf { it.length in 8..16 }
        }

        /** Adresin ait olduğu servis (YouTube, SoundCloud, Bandcamp, PeerTube…); tanınmazsa YouTube. */
        private fun serviceFor(url: String) = runCatching { NewPipe.getServiceByUrl(url) }.getOrNull() ?: ServiceList.YouTube

        private fun canonicalUrl(url: String) = videoId(url)?.let { "https://www.youtube.com/watch?v=$it" } ?: url
    }
}
