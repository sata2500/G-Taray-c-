package com.gtarayici.browser.player

import com.gtarayici.browser.downloads.manager.MediaKind
import com.gtarayici.browser.downloads.manager.NowPlaying
import com.gtarayici.browser.downloads.manager.PageResource
import com.gtarayici.browser.downloads.manager.RequestContext
import kotlin.math.abs

/** Uygulamanın oynatıcısında açılacak video. */
data class WebVideo(
    val title: String,
    val tabId: String,
    val pageUrl: String,
    val private: Boolean,
    /** Denenecek kaynaklar, en uygunu önce; biri açılmazsa sıradaki denenir. */
    val sources: List<Source>,
    /** Sayfada kalınan yer (ms). */
    val startMs: Long,
    /** Açılışı tanıtan ad: aynı videonun "açılıyor" ve "hazır" hâlleri aynı adı taşır. */
    val key: String = "",
    /** Sayfada durdurulmuş bekleyen video (kendiliğinden açıldıysa). */
    val hold: PageHold? = null,
    /** Adresler aranıyor; oynatıcı "açılıyor" gösterir. */
    val loading: Boolean = false,
    /** Açık oynatıcıda sıradaki videoya geçildi. */
    val follow: Boolean = false,
    val youtubeId: String? = null,
    /** Oynatma listesinden: bitince sıradakine geçilir. */
    val list: Boolean = false,
    /** Dışarıdan yüklenen altyazılar. */
    val subtitles: List<Subtitle> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
) {
    /** Sayfanın "sonraki/önceki" düğmeleri kullanılabilir. */
    val skippable: Boolean get() = youtubeId != null && hold != null

    data class Source(
        val url: String,
        val mime: String?,
        val context: RequestContext,
        /** Parça parça gelen yayın (HLS/DASH). */
        val stream: Boolean = false,
        val live: Boolean = false,
        /** Sesi ayrı gelen görüntünün ses adresi (YouTube). */
        val audioUrl: String? = null,
        val height: Int = 0,
        /** YouTube gibi, sitenin tarayıcıdan bağımsız çözümlenen videosu. */
        val extracted: Boolean = false,
        val kind: MediaKind = MediaKind.VIDEO,
    )
}

/** Sayfada bulunanlardan oynayan videoyu seçer (saf, sınanabilir). */
object WebVideoPicker {
    /** Akışın listesinden öğrenilenler. */
    data class StreamInfo(val seconds: Double, val variants: Int, val live: Boolean, val protected: Boolean, val children: Set<String> = emptySet())

    /**
     * Denenecek kaynaklar, en olası olan önce. Video öğesinin kendi adresi varsa o kesindir. Oynatıcı akışı kendisi
     * veriyorsa süresi oynayan videoya uyan yayın listesi seçilir; okunamayan ya da korumalı yayınlar elenir.
     */
    fun order(resources: List<PageResource>, now: NowPlaying?, infos: Map<String, StreamInfo>): List<PageResource> {
        if (now?.protected == true) return emptyList()
        val own = now?.src?.let { src -> resources.firstOrNull { it.url == src } ?: PageResource(src, MediaKind.VIDEO) }
        val children = infos.values.flatMap { it.children }.toSet()
        val streams = resources
            .filter { it.kind == MediaKind.STREAM && it.url != own?.url }
            .mapNotNull { r -> infos[r.url]?.takeIf { !it.protected && r.url !in children }?.let { r to it } }
            .sortedWith(
                compareBy<Pair<PageResource, StreamInfo>>({ (_, info) -> !matches(info, now) }, { (_, info) -> -info.variants }),
            )
            .map { it.first }
        // Sayfadaki bağlantılar değil, yalnızca oynatıcının yüklediği videolar.
        val files = resources
            .filter { it.kind == MediaKind.VIDEO && it.url != own?.url && (it.headers.isNotEmpty() || it.durationSeconds > 0) }
            .sortedWith(compareBy({ !closeTo(it.durationSeconds.toDouble(), now?.duration ?: 0.0) }, { -it.size }))
        return listOfNotNull(own) + if (own != null && own.kind != MediaKind.STREAM) emptyList() else streams + files
    }

    private fun matches(info: StreamInfo, now: NowPlaying?): Boolean =
        now == null || (now.live && info.live) || closeTo(info.seconds, now.duration)

    private fun closeTo(a: Double, b: Double): Boolean = a > 0 && b > 0 && abs(a - b) <= maxOf(5.0, b * 0.05)
}
