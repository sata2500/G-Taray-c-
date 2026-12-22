package com.gtarayici.browser.downloads.manager

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** İndirilebilir öğenin türü; sayfa taramasında gruplama ve simge için kullanılır. */
enum class MediaKind { VIDEO, AUDIO, STREAM, DOCUMENT, ARCHIVE, APP, IMAGE, OTHER }

/** Dosya adı, uzantı ve tür çıkarımı (Android'e bağlı değildir; birim testleriyle denetlenir). */
object DownloadNames {
    private val VIDEO = setOf("mp4", "m4v", "webm", "mkv", "mov", "avi", "3gp", "flv", "ts", "mpg", "mpeg", "wmv", "ogv")
    private val AUDIO = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "wma", "weba", "mid", "midi", "amr")
    private val STREAM = setOf("m3u8", "mpd")
    private val DOCUMENT = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "txt", "csv", "tsv", "md", "epub", "mobi", "azw3", "fb2", "djvu", "cbz", "cbr", "odg", "srt", "vtt", "ass", "ssa")
    private val ARCHIVE = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "lz", "lzma", "cab", "iso", "img")
    private val APP = setOf("apk", "apks", "xapk", "aab", "obb", "exe", "msi", "dmg", "pkg", "deb", "rpm", "appimage", "jar", "ipa")
    private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "svg", "heic", "heif", "tif", "tiff")

    private val MIME_EXTENSIONS = mapOf(
        "video/mp4" to "mp4", "video/webm" to "webm", "video/x-matroska" to "mkv", "video/quicktime" to "mov",
        "video/mp2t" to "ts", "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/aac" to "aac", "audio/ogg" to "ogg",
        "audio/opus" to "opus", "audio/wav" to "wav", "audio/flac" to "flac", "audio/webm" to "weba",
        "application/pdf" to "pdf", "application/zip" to "zip", "application/vnd.android.package-archive" to "apk",
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/avif" to "avif",
        "image/svg+xml" to "svg", "text/plain" to "txt", "application/epub+zip" to "epub",
        "application/vnd.apple.mpegurl" to "m3u8", "application/x-mpegurl" to "m3u8", "application/dash+xml" to "mpd",
        "application/x-rar-compressed" to "rar", "application/vnd.rar" to "rar", "application/x-7z-compressed" to "7z",
        "application/gzip" to "gz", "application/x-tar" to "tar", "application/json" to "json", "text/csv" to "csv",
        "application/msword" to "doc", "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.ms-excel" to "xls", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.ms-powerpoint" to "ppt", "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "application/x-bittorrent" to "torrent", "application/java-archive" to "jar", "text/vtt" to "vtt",
        "application/x-subrip" to "srt", "font/ttf" to "ttf", "font/otf" to "otf", "font/woff2" to "woff2",
        "audio/x-wav" to "wav", "audio/x-flac" to "flac", "video/x-msvideo" to "avi", "video/3gpp" to "3gp",
    )

    /** Adresin yolundaki uzantı (sorgu ve parça olmadan, küçük harf); yoksa boş. */
    fun extension(url: String): String {
        val path = runCatching { URI(url.replace(" ", "%20")).rawPath }.getOrNull() ?: url.substringBefore('?').substringBefore('#')
        val last = path.substringAfterLast('/')
        return if ('.' in last) last.substringAfterLast('.').lowercase(Locale.ROOT).take(8) else ""
    }

    fun extensionForMime(mime: String?): String? = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.let { MIME_EXTENSIONS[it] }

    fun kind(url: String, mime: String? = null): MediaKind {
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val ext = extension(url).ifEmpty { extensionForMime(type).orEmpty() }
        return when {
            ext in STREAM || type.contains("mpegurl") || type == "application/dash+xml" -> MediaKind.STREAM
            ext in VIDEO || type.startsWith("video/") -> MediaKind.VIDEO
            ext in AUDIO || type.startsWith("audio/") -> MediaKind.AUDIO
            ext in IMAGE || type.startsWith("image/") -> MediaKind.IMAGE
            ext in DOCUMENT || type == "application/pdf" -> MediaKind.DOCUMENT
            ext in ARCHIVE -> MediaKind.ARCHIVE
            ext in APP || type == "application/vnd.android.package-archive" -> MediaKind.APP
            else -> MediaKind.OTHER
        }
    }

    /**
     * Dosya adından (adres değil) tür: kayıtlı indirmelerin kategorisi için. Ad "?" veya "#" içerebildiğinden
     * adres gibi çözümlenmez; yalnızca son noktadan sonrası uzantı sayılır.
     */
    fun kindOfName(name: String?, mime: String? = null): MediaKind {
        val ext = name.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() && it.length <= 8 && it != name?.lowercase(Locale.ROOT) }
        return kind("https://x/a" + (ext?.let { ".$it" } ?: ""), mime)
    }

    /** Sunucunun Content-Disposition başlığındaki dosya adı (RFC 6266, filename* öncelikli). */
    fun fromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        Regex("""filename\*\s*=\s*([^']*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let { match ->
            val charset = match.groupValues[1].ifBlank { "UTF-8" }
            return runCatching { URLDecoder.decode(match.groupValues[2].trim().trim('"'), charset) }.getOrNull()?.let(::sanitize)
        }
        Regex("""filename\s*=\s*("([^"]*)"|[^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let { match ->
            val raw = match.groupValues[2].ifEmpty { match.groupValues[1] }.trim()
            return sanitize(raw).takeIf { it.isNotBlank() }
        }
        return null
    }

    /** Adresten dosya adı: yolun son parçası (çözülmüş); yoksa alan adı. */
    fun fromUrl(url: String): String {
        val path = runCatching { URI(url.replace(" ", "%20")).rawPath }.getOrNull().orEmpty()
        val last = path.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        val host = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")
        return sanitize(last ?: host ?: "indirme")
    }

    /**
     * İmzalı indirme adreslerinin (GitHub sürüm dosyaları, S3, Azure) sorgusunda sunucunun vereceği ad yazılıdır:
     * `response-content-disposition=attachment; filename=uygulama.apk` veya Azure'da `rscd=...`. Yoksa null.
     */
    fun fromSignedUrl(url: String): String? {
        val query = runCatching { URI(url.replace(" ", "%20")).rawQuery }.getOrNull() ?: return null
        for (pair in query.split('&')) {
            val key = pair.substringBefore('=').lowercase(Locale.ROOT)
            if (key != "response-content-disposition" && key != "rscd") continue
            val value = runCatching { URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrNull() ?: continue
            fromContentDisposition(value)?.let { return it }
        }
        return null
    }

    /**
     * Ad gerçek bir dosya adı mı, yoksa sunucunun depolama anahtarı mı ("6f1c…-…-…uuid", uzun onaltılık dizi)?
     * Böyle adlar kullanıcıya bir şey söylemez; daha iyisi bulunursa onunla değiştirilir.
     */
    fun looksGenerated(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val base = name.substringBeforeLast('.').takeIf { '.' in name && name.substringAfterLast('.').length in 1..5 } ?: name
        return GENERATED_UUID.matches(base) || GENERATED_HEX.matches(base)
    }

    /**
     * Gecko'nun ya da sayfanın önerdiği ad bir depolama anahtarıysa sırasıyla sunucunun Content-Disposition adı
     * ve imzalı adresteki ad denenir. Hiçbiri yoksa önerilen ad olduğu gibi kalır.
     */
    fun preferReadable(suggested: String?, server: String?, url: String): String? {
        if (!looksGenerated(suggested)) return suggested
        return server?.takeUnless { looksGenerated(it) } ?: fromSignedUrl(url) ?: suggested ?: server
    }

    private val GENERATED_UUID = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")
    private val GENERATED_HEX = Regex("""[0-9a-fA-F]{24,}""")

    /**
     * İndirilecek dosyanın son adı: önerilen ad (sayfa başlığı, sunucu) yoksa adresten alınır; uzantısı yoksa
     * içerik türünden eklenir.
     */
    fun finalName(suggested: String?, url: String, mime: String?, kind: MediaKind): String {
        var name = suggested?.let(::sanitize)?.takeIf { it.isNotBlank() } ?: fromUrl(url)
        val hasExtension = name.substringAfterLast('.', "").let { it.isNotEmpty() && it.length <= 5 && it != name }
        if (!hasExtension) {
            val ext = extensionForMime(mime)?.takeUnless { it in STREAM }
                ?: extension(url).takeIf { it.isNotEmpty() && it !in STREAM }
                ?: when (kind) {
                    MediaKind.STREAM, MediaKind.VIDEO -> "mp4"
                    MediaKind.AUDIO -> "m4a"
                    else -> null
                }
            if (ext != null) name = "$name.$ext"
        }
        return name
    }

    /** Dosya sistemlerinde sorun çıkaran karakterleri ayıklar, uzunluğu sınırlar. */
    fun sanitize(name: String): String {
        // Yön denetim karakterleri (ör. U+202E) "resim<U+202E>gpj.exe" gibi adların gerçek uzantıyı gizlemesine yol açar;
        // görünmez biçim karakterleriyle birlikte tamamen atılır.
        val clean = name
            .replace(Regex("""[\u061C\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]"""), "")
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]"""), "_")
            .trim()
            .trim('.', ' ')
        if (clean.length <= 120) return clean
        val ext = clean.substringAfterLast('.', "").takeIf { it.length in 1..5 }
        return if (ext != null) clean.take(120 - ext.length - 1) + "." + ext else clean.take(120)
    }
}

/** Bir dosyanın eşzamanlı indirilecek parçaları (bayt aralıkları, uçlar dahil). */
data class Segment(val index: Int, val start: Long, val end: Long) {
    val length: Long get() = end - start + 1
}

object SegmentPlanner {
    /** Bu boyutun altındaki dosyalar tek bağlantıyla indirilir (bölmek kazandırmaz). */
    const val MIN_SPLIT_BYTES = 2L * 1024 * 1024
    private const val MIN_SEGMENT_BYTES = 1L * 1024 * 1024

    /**
     * [total] baytı en fazla [connections] × [piecesPerConnection] parçaya böler; parçalar en az 1 MB'dir. Boyut bilinmiyorsa veya
     * sunucu aralık isteklerini desteklemiyorsa tek parça döner (boyut bilinmiyorsa uç -1).
     */
    fun plan(total: Long, connections: Int, rangesSupported: Boolean, piecesPerConnection: Int = 1): List<Segment> {
        if (total <= 0) return listOf(Segment(0, 0, -1))
        if (!rangesSupported || total < MIN_SPLIT_BYTES || connections <= 1) return listOf(Segment(0, 0, total - 1))
        val count = minOf(connections.toLong() * piecesPerConnection.coerceAtLeast(1), total / MIN_SEGMENT_BYTES).toInt().coerceAtLeast(1)
        val size = total / count
        return (0 until count).map { i ->
            val start = i * size
            val end = if (i == count - 1) total - 1 else start + size - 1
            Segment(i, start, end)
        }
    }

    /**
     * [total] baytı [pieceBytes] boyutunda ardışık parçalara böler. YouTube gibi her isteği bir süre sonra yavaşlatan
     * sunucularda kısa istekler hızlı kalır; bağlantılar bitirdikleri parçanın yerine sıradakini alır.
     */
    fun bySize(total: Long, pieceBytes: Long): List<Segment> {
        if (total <= 0) return listOf(Segment(0, 0, -1))
        val piece = pieceBytes.coerceAtLeast(MIN_SEGMENT_BYTES)
        val count = ((total + piece - 1) / piece).toInt()
        return (0 until count).map { i ->
            val start = i * piece
            Segment(i, start, minOf(total, start + piece) - 1)
        }
    }
}
