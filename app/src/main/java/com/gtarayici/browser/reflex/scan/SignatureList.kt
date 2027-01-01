package com.gtarayici.browser.reflex.scan

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONObject

/**
 * Bilinen zararlı dosyaların imza listesi (bkz. scripts/zararli-listesi.py). Yüz binlerce kayıt belleğe alınmaz: dosyada
 * ikili aramayla bulunur.
 */
class SignatureList private constructor(
    private val file: RandomAccessFile,
    val date: Long,
    private val families: List<String>,
    private val certificates: Map<String, String>,
    private val packages: Map<String, String>,
    private val md5: Table,
    private val sha256: Table,
) : Closeable {
    private class Table(val start: Long, val count: Int)

    val size: Int get() = md5.count + sha256.count

    /** Dosya özetleri (onaltılık) listedeyse zararlının adı. */
    fun file(md5Hex: String, sha256Hex: String): String? = find(sha256, sha256Hex) ?: find(md5, md5Hex)

    /** Takip ve casus yazılımlarının imzaları: yeni sürümleri listede olmasa da aynı geliştiriciden geldikleri anlaşılır. */
    fun certificate(sha1Hex: String): String? = certificates[sha1Hex.lowercase(java.util.Locale.ROOT)]

    fun packageName(name: String): String? = packages[name]

    private fun find(table: Table, hex: String): String? {
        val key = hex.take(KEY * 2).toLongOrNull(16) ?: return null
        var low = 0
        var high = table.count - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            file.seek(table.start + middle.toLong() * ROW)
            val row = file.readLong()
            val here = row ushr 16
            when {
                here < key -> low = middle + 1
                here > key -> high = middle - 1
                else -> return families.getOrNull((row and 0xFFFF).toInt())
            }
        }
        return null
    }

    override fun close() = file.close()

    companion object {
        /** Yalnızca "zararlı" diye bildirilmiş, türü belli olmayan kayıtların adı. */
        const val REPORTED = "Reported"

        private const val KEY = 6
        private const val ROW = 8
        private const val MAGIC = 0x47545A31
        private const val MAX_HEADER = 4 * 1024 * 1024

        /** Bozuk ya da yarım dosyada istisna atar. */
        fun open(source: File): SignatureList {
            val file = RandomAccessFile(source, "r")
            try {
                require(file.readInt() == MAGIC) { "imza listesi değil" }
                val length = file.readInt()
                require(length in 2..MAX_HEADER) { "üstbilgi" }
                val bytes = ByteArray(length)
                file.readFully(bytes)
                val header = JSONObject(String(bytes, Charsets.UTF_8))
                val first = table(file, 8L + length)
                val second = table(file, first.start + first.count.toLong() * ROW)
                require(second.start + second.count.toLong() * ROW == file.length()) { "uzunluk" }
                val names = header.getJSONArray("families")
                return SignatureList(
                    file, header.getLong("date") * 1000, (0 until names.length()).map(names::getString),
                    map(header.getJSONObject("certs")), map(header.getJSONObject("packages")), first, second,
                )
            } catch (e: Exception) {
                file.close()
                throw java.io.IOException(e)
            }
        }

        private fun table(file: RandomAccessFile, at: Long): Table {
            file.seek(at)
            val count = file.readInt()
            require(count in 0..20_000_000) { "adet" }
            return Table(at + 4, count)
        }

        private fun map(json: JSONObject): Map<String, String> = json.keys().asSequence().associateWith(json::getString)
    }
}
