package com.gtarayici.browser.youtube

import java.net.URI

/** İndirmenin içinde bulunduğu aşama (İndirilenler ekranı ve bildirim bunu gösterir). */
enum class YouTubePhase { QUEUED, DOWNLOADING, WAITING_NETWORK, REFRESHING, MERGING, SAVING }

/** Süren bir YouTube indirmesinin anlık durumu. */
data class YouTubeLive(
    val phase: YouTubePhase,
    /** 0..1 */
    val fraction: Float = 0f,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    /** Bayt/sn */
    val speed: Long = 0,
    val remainingMs: Long? = null,
    val connections: Int = 0,
    /**
     * Birleştirme ve kaydetme gibi ayrı adımların kendi ilerlemesi (0..1); yoksa null. Bu adımlarda çubuk ve yüzde bunu
     * gösterir, böylece indirme bittikten sonra çubuk sondaki birkaç yüzdede takılı görünmez.
     */
    val stepFraction: Float? = null,
) {
    /** Ekranda ve bildirimde gösterilecek oran: ayrı bir adım sürüyorsa onun ilerlemesi, yoksa genel ilerleme. */
    val shownFraction: Float get() = (stepFraction ?: fraction).coerceIn(0f, 1f)
}

/** YouTube akış adreslerinden okunan bilgiler ve ilerleme hesapları (Android'e bağlı değil; birim testleri var). */
object YouTubeTransfer {
    /** Bir istekte indirilen en büyük parça: YouTube uzun istekleri bir süre sonra yavaşlatır, kısa istekler hızlı kalır. */
    const val PIECE_BYTES = 4L * 1024 * 1024

    /**
     * Ayarda seçilen [chosen] bağlantının akışlara dağılımı (görüntü, ses). Toplam seçilen sayıyı aşmaz; tek bağlantı
     * seçiliyse akışlar sırayla iner (bkz. [oneByOne]).
     */
    fun share(chosen: Int, streams: Int): List<Int> {
        val total = chosen.coerceAtLeast(1)
        if (streams <= 1) return listOf(total)
        val audio = (total / 4).coerceAtLeast(1)
        return listOf((total - audio).coerceAtLeast(1), audio)
    }

    fun oneByOne(chosen: Int): Boolean = chosen <= 1

    /** Aynı anda süren en fazla indirme; fazlası sırada bekler. */
    const val MAX_PARALLEL_JOBS = 3

    /** Birleştirilecek indirmelerde indirme bu orana kadar ilerletilir, kalan birleştirme ve kaydetmeye aittir. */
    private const val DOWNLOAD_SHARE_MERGED = 0.94f
    private const val DOWNLOAD_SHARE_SINGLE = 0.99f

    private fun query(url: String): Map<String, String> = runCatching {
        URI(url).rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
    }.getOrDefault(emptyMap())

    /** Akışın biçim numarası (itag): süresi dolan adres yenilenince aynı kalite bununla bulunur. */
    fun itagOf(url: String?): Int? = url?.let { query(it)["itag"]?.toIntOrNull() }

    /** Akışın bayt cinsinden boyutu (clen); yoksa null (sunucuya sorulur). */
    fun lengthOf(url: String?): Long? = url?.let { query(it)["clen"]?.toLongOrNull()?.takeIf { len -> len > 0 } }

    /** Toplam ilerleme: indirilen bayt oranı, ardından birleştirme ([mergeFraction], yalnızca birleştirilen indirmelerde). */
    fun overall(done: Long, total: Long, merged: Boolean, mergeFraction: Float = 0f): Float {
        val share = if (merged) DOWNLOAD_SHARE_MERGED else DOWNLOAD_SHARE_SINGLE
        val download = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
        return (download * share + if (merged) mergeFraction.coerceIn(0f, 1f) * (1f - share - 0.01f) else 0f).coerceIn(0f, 1f)
    }

    /** Uygulamanın kendi alanında birleştirmek için girdilerin üstüne ayrılan en az boş yer. */
    const val MERGE_SPARE_BYTES = 64L * 1024 * 1024

    /**
     * Görüntü ve ses uygulamanın kendi alanında birleştirilebilir mi? Birleşen dosya yaklaşık girdilerin toplamı kadar
     * tutar; biraz pay bırakılır. Yer yetmezse doğrudan İndirilenler'deki dosyaya (yavaş ama ek yer istemeden) yazılır.
     */
    fun canMergeLocally(inputBytes: Long, freeBytes: Long): Boolean {
        if (inputBytes <= 0 || freeBytes <= 0) return false
        val spare = maxOf(MERGE_SPARE_BYTES, inputBytes / 50)
        return freeBytes - inputBytes >= spare
    }

    /** Hız ölçer: son birkaç saniyenin ağırlıklı ortalaması (anlık dalgalanmalar kalan süreyi zıplatmasın). */
    class SpeedMeter(private val smoothing: Double = 0.3) {
        private var lastBytes = -1L
        private var lastAt = 0L
        private var rate = 0.0

        /** [bytes] şimdiye kadar indirilen toplam, [now] ms. Güncel hızı (bayt/sn) döndürür. */
        fun update(bytes: Long, now: Long): Long {
            if (lastBytes < 0 || bytes < lastBytes) {
                lastBytes = bytes
                lastAt = now
                return rate.toLong()
            }
            val elapsed = now - lastAt
            if (elapsed < 250) return rate.toLong()
            val instant = (bytes - lastBytes) * 1000.0 / elapsed
            rate = if (rate == 0.0) instant else rate + smoothing * (instant - rate)
            lastBytes = bytes
            lastAt = now
            return rate.toLong()
        }

        fun reset() {
            lastBytes = -1
            rate = 0.0
        }
    }

    /** Kalan süre (ms); hız bilinmiyorsa null. */
    fun remainingMs(done: Long, total: Long, speed: Long): Long? =
        if (speed > 0 && total > done) (total - done) * 1000 / speed else null
}
