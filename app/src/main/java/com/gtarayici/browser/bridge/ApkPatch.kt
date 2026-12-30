package com.gtarayici.browser.bridge

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

/**
 * Yeni sürümün yalnızca değişen kısmıyla kurulum. Araç kurulu APK'nın içindekiler listesini ([index]) alır; sıkıştırılmış
 * hâli aynı olan dosyaları "eskiden kopyala" diye yazar, gerisini olduğu gibi yollar. Sonuç yeni APK'nın aynısı olur
 * (imzası bozulmaz), bu yüzden doğruluğunu telefonun kendi imza denetimi gösterir.
 */
internal object ApkPatch {
    private const val END = 0x06054b50
    private const val ENTRY = 0x02014b50
    private const val LOCAL = 0x04034b50
    private const val COPY = 'C'.code
    private const val LITERAL = 'L'.code

    /** Her dosya için bir satır: crc boy sıkışık-boy yöntem verinin-yeri; gzip'li. */
    fun index(apk: File): ByteArray = RandomAccessFile(apk, "r").use { file ->
        val tail = file.part(maxOf(0, file.length() - 66_000), minOf(66_000, file.length()).toInt())
        val end = (tail.limit() - 22 downTo 0).first { tail.getInt(it) == END }
        val directory = file.part(tail.getInt(end + 16).toLong() and 0xffffffffL, tail.getInt(end + 12))
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).bufferedWriter().use { lines ->
            var at = 0
            while (at + 46 <= directory.limit() && directory.getInt(at) == ENTRY) {
                val method = directory.getShort(at + 10)
                val crc = directory.getInt(at + 16).toUInt()
                val packed = directory.getInt(at + 20).toUInt()
                val size = directory.getInt(at + 24).toUInt()
                val header = directory.getInt(at + 42).toLong() and 0xffffffffL
                val local = file.part(header, 30)
                check(local.getInt(0) == LOCAL) { "zip bozuk" }
                val data = header + 30 + local.getShort(26).toUShort().toInt() + local.getShort(28).toUShort().toInt()
                lines.write("$crc $size $packed $method $data\n")
                at += 46 + directory.getShort(at + 28).toUShort().toInt() + directory.getShort(at + 30).toUShort().toInt() + directory.getShort(at + 32).toUShort().toInt()
            }
        }
        out.toByteArray()
    }

    private fun RandomAccessFile.part(from: Long, size: Int): ByteBuffer {
        val bytes = ByteArray(size)
        seek(from)
        readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    /** Fark akışı: 'C' yer(8) boy(8) eskiden kopya, 'L' boy(8) veri. Parçalar istenen yerden bölünmüş gelebilir. */
    class Applier(old: File, private val write: (ByteArray) -> Unit) : Closeable {
        private val source = RandomAccessFile(old, "r")
        private val head = ByteBuffer.allocate(17)
        private var literal = 0L
        private var total = 0L

        fun feed(data: ByteArray) {
            var at = 0
            while (at < data.size) {
                if (literal > 0) {
                    val n = minOf(literal, (data.size - at).toLong()).toInt()
                    write(data.copyOfRange(at, at + n))
                    at += n
                    literal -= n
                    continue
                }
                head.put(data[at++])
                val kind = head.get(0).toInt()
                check(kind == COPY || kind == LITERAL) { "fark bozuk" }
                if (head.position() == (if (kind == COPY) 17 else 9)) {
                    head.flip().position(1)
                    total += head.getLong(head.limit() - 8)
                    check(total in 0..BridgePolicy.MAX_APK) { "fark çok büyük" }
                    if (kind == COPY) copy(head.getLong(), head.getLong()) else literal = head.getLong()
                    head.clear()
                }
            }
        }

        private fun copy(from: Long, size: Long) {
            require(from >= 0 && size >= 0 && from + size <= source.length()) { "fark bu APK'ya uymuyor" }
            source.seek(from)
            var left = size
            while (left > 0) {
                val part = ByteArray(minOf(left, 256L * 1024).toInt())
                source.readFully(part)
                write(part)
                left -= part.size
            }
        }

        fun finish() {
            if (literal != 0L || head.position() != 0) throw EOFException("fark eksik")
        }

        override fun close() = source.close()
    }
}
