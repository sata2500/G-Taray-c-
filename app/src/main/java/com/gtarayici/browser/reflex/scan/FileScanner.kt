package com.gtarayici.browser.reflex.scan

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Dosyanın içinden okunanlar. */
data class FileFacts(
    val md5: String,
    val sha256: String,
    /** Listede bulunan zararlının adı ve (arşiv içindeyse) bulunduğu iç dosya. */
    val threat: String?,
    val inside: String?,
    val code: CodeFacts?,
    /** Arşiv sınırları aşıldığı için bütünüyle bakılamadı. */
    val partial: Boolean,
)

/**
 * Dosyayı çalıştırmadan okur: özetini imza listesiyle karşılaştırır, arşivse içindekilere de bakar, uygulamaysa kodunda
 * zararlıların izlerini arar. Her okuma sınırlıdır: şişirilmiş arşiv ("zip bombası") belleği ya da pili bitiremez.
 */
class FileScanner(private val list: SignatureList?) {
    private val buffer = ByteArray(256 * 1024)
    private var budget = MAX_TOTAL

    fun scan(file: File, cancelled: () -> Boolean = { false }): FileFacts {
        budget = MAX_TOTAL
        val (md5, sha256) = digest(file.inputStream(), cancelled)
        list?.file(md5, sha256)?.let { return FileFacts(md5, sha256, it, null, null, partial = false) }
        if (!isZip(file)) return FileFacts(md5, sha256, null, null, null, partial = false)
        return runCatching { archive(file, md5, sha256, cancelled) }.getOrElse {
            if (it is kotlin.coroutines.cancellation.CancellationException) throw it
            // Android'in açabildiği ama ölçüne uymayan arşiv: inceleme araçlarını şaşırtmak için bozulmuş olabilir.
            FileFacts(md5, sha256, null, null, CodeFacts(tampered = file.name.endsWith(".apk", true)), partial = true)
        }
    }

    private fun archive(file: File, md5: String, sha256: String, cancelled: () -> Boolean): FileFacts = ZipFile(file).use { zip ->
        val entries = zip.entries().asSequence().take(MAX_ENTRIES + 1).toList()
        val app = entries.any { it.name == "AndroidManifest.xml" }
        var partial = entries.size > MAX_ENTRIES
        val markers = HashSet<String>()
        val addresses = LinkedHashSet<String>()
        val hidden = ArrayList<String>()
        val packer = entries.firstNotNullOfOrNull { DeepRules.packer(it.name) }
        for (entry in entries) {
            if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException()
            if (entry.isDirectory) continue
            if (budget <= 0) { partial = true; break }
            val name = entry.name
            val code = app && CODE.matches(name)
            val worth = code || !app || name.startsWith("assets/") || name.startsWith("res/raw/") || name.startsWith("lib/")
            if (!worth) continue
            val search = if (code) CodeSearch(markers, addresses) else null
            var head = ByteArray(0)
            val (innerMd5, innerSha) = zip.getInputStream(entry).use { input ->
                digest(input, cancelled) { bytes, count ->
                    if (head.isEmpty()) head = bytes.copyOf(count.coerceAtMost(8))
                    search?.feed(bytes, count)
                }
            }
            // Yalnızca bildirilmiş özetlerin arasında zararlılarla gelen masum parçalar da olabilir: içeride adı konmuş ya da çalıştırılabilir olan sayılır.
            if (entry.size > MIN_INNER) list?.file(innerMd5, innerSha)?.takeIf { it != SignatureList.REPORTED || !app || isCode(head, name) }
                ?.let { return FileFacts(md5, sha256, it, name, null, partial) }
            // Arşiv içindeki arşive de bakılır (bir kat; zararlı e-posta ekleri çoğunlukla böyle gelir).
            if (!app && isArchive(head)) zip.getInputStream(entry).use { nested(it, name, cancelled) }?.let { (threat, where) -> return FileFacts(md5, sha256, threat, where, null, partial) }
            // Kod ya da uygulama, olması gereken yerin dışında: sonradan açılmak üzere saklanmış.
            if (app && !code && isCode(head, name)) hidden += name
        }
        FileFacts(md5, sha256, null, null, if (app) CodeFacts(markers, addresses.take(5), hidden.take(5), packer) else null, partial)
    }

    /** İç arşiv diske yazılmadan akarken okunur. */
    private fun nested(input: InputStream, outer: String, cancelled: () -> Boolean): Pair<String, String>? = runCatching {
        val zip = java.util.zip.ZipInputStream(input)
        var count = 0
        while (budget > 0 && count++ < MAX_ENTRIES) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val (md5, sha256) = digest(Open(zip), cancelled)
            list?.file(md5, sha256)?.let { return it to "$outer/${entry.name}" }
        }
        null
    }.getOrElse { if (it is kotlin.coroutines.cancellation.CancellationException) throw it else null }

    /** [digest] okuduğunu kapatır; iç arşivin akışı sonraki dosya için açık kalmalıdır. */
    private class Open(input: InputStream) : java.io.FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = `in`.read(b, off, len)
        override fun close() = Unit
    }

    private fun digest(input: InputStream, cancelled: () -> Boolean, each: (ByteArray, Int) -> Unit = { _, _ -> }): Pair<String, String> {
        val md5 = MessageDigest.getInstance("MD5")
        val sha = MessageDigest.getInstance("SHA-256")
        input.use {
            while (budget > 0) {
                if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException()
                val count = it.read(buffer)
                if (count < 0) break
                md5.update(buffer, 0, count)
                sha.update(buffer, 0, count)
                each(buffer, count)
                budget -= count
            }
        }
        return hex(md5.digest()) to hex(sha.digest())
    }

    /** Dex içindeki yazılar düz durur: aranan izler ve çıplak adresler parça sınırına denk gelse de bulunur. */
    private class CodeSearch(private val markers: MutableSet<String>, private val addresses: MutableSet<String>) {
        private var tail = ""

        fun feed(bytes: ByteArray, count: Int) {
            val text = tail + String(bytes, 0, count, Charsets.ISO_8859_1)
            DeepRules.MARKERS.keys.forEach { if (it !in markers && it in text) markers += it }
            var at = text.indexOf("://")
            while (at >= 0 && addresses.size < 20) {
                DeepRules.rawAddress(text.substring((at - 5).coerceAtLeast(0), (at + 24).coerceAtMost(text.length)))?.let(addresses::add)
                at = text.indexOf("://", at + 3)
            }
            tail = text.takeLast(OVERLAP)
        }
    }

    companion object {
        private const val MAX_TOTAL = 1_500_000_000L
        private const val MAX_ENTRIES = 40_000
        private const val OVERLAP = 64
        private const val MIN_INNER = 64L
        private val CODE = Regex("classes\\d*\\.dex")

        fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) { bytes.forEach { append("%02x".format(java.util.Locale.ROOT, it)) } }

        private fun isZip(file: File): Boolean = file.inputStream().use { input ->
            val head = ByteArray(4)
            input.read(head) == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3
        }

        private fun isArchive(head: ByteArray) = String(head, Charsets.ISO_8859_1).startsWith("PK\u0003\u0004")

        private fun isCode(head: ByteArray, name: String): Boolean {
            val text = String(head, Charsets.ISO_8859_1)
            return text.startsWith("dex\n") || (text.startsWith("PK\u0003\u0004") && (name.endsWith(".apk", true) || name.endsWith(".jar", true) || name.endsWith(".dex", true)))
        }
    }
}
