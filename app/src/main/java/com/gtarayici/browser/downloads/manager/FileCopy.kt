package com.gtarayici.browser.downloads.manager

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlinx.coroutines.CancellationException

/**
 * Bir dosyayı büyük parçalar halinde başka bir dosyaya kopyalar.
 *
 * İndirilenler klasörüne (Android 10+ MediaStore, FUSE üzerinden) yapılan her yazma, sistemin dosya hizmetine ayrı bir
 * istek demektir. Küçük ve çok sayıda yazma orada çok yavaşlar; aynı veri birkaç MB'lık parçalarla yazılınca birkaç
 * saniyede biter. Görüntü ve ses bu yüzden önce uygulamanın kendi alanında birleştirilir, sonra bununla taşınır.
 */
object FileCopy {
    /** Bir seferde okunup yazılan parça. */
    const val CHUNK_BYTES = 8 * 1024 * 1024

    /**
     * [source] dosyasını [target] kanalının başından itibaren yazar; kopyalanan bayt sayısını döndürür.
     * [onProgress] 0..1 arası oranı (yalnızca değiştiğinde, yüzde adımlarıyla) bildirir; [isActive] false dönerse durur.
     */
    fun copy(
        source: File,
        target: FileChannel,
        onProgress: (Float) -> Unit = {},
        isActive: () -> Boolean = { true },
        chunkBytes: Int = CHUNK_BYTES,
    ): Long {
        val total = source.length()
        val buffer = ByteBuffer.allocateDirect(chunkBytes)
        var position = 0L
        var reported = -1
        FileInputStream(source).channel.use { input ->
            while (true) {
                if (!isActive()) throw CancellationException("Kopyalama durduruldu")
                buffer.clear()
                val read = input.read(buffer)
                if (read < 0) break
                buffer.flip()
                while (buffer.hasRemaining()) position += target.write(buffer, position)
                val percent = if (total > 0) (position * 100 / total).toInt().coerceIn(0, 100) else 100
                if (percent != reported) {
                    reported = percent
                    onProgress(percent / 100f)
                }
            }
        }
        if (reported != 100) onProgress(1f)
        return position
    }
}
