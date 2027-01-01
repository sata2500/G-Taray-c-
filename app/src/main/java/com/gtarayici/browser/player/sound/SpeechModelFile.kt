package com.gtarayici.browser.player.sound

import com.gtarayici.browser.update.Apks
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Konuşmayı müzikten ayıran ağın dosyası. Az kullanılan bu 9 MB uygulamanın içinde durmaz; özellik ilk açıldığında bir kez
 * iner. Adres, deponun değişmeyen bir kaydını gösterir; içerik özetiyle denetlenir, tutmayan dosya kullanılmaz.
 */
internal class SpeechModelFile(
    filesDir: File,
    private val sha256: String = SHA256,
    private val download: (File, (Float) -> Unit) -> Unit = { file, progress -> Apks.download(URL, file, SIZE, progress) },
) {
    private val file = File(filesDir, "modeller/konusma-$VERSION.tflite")

    /** Dosya ancak özeti tuttuktan sonra yerine konduğu için varlığı yeter. */
    val ready: Boolean get() = file.exists()

    /** Hazır dosya; yoksa indirilir. Arka planda çağrılır. */
    @Throws(IOException::class)
    fun get(progress: (Float) -> Unit): File = synchronized(LOCK) {
        if (ready) return file
        val folder = file.parentFile ?: throw IOException("klasör yok")
        folder.mkdirs()
        // Önceki sürümün dosyası ve yarıda kalan indirme.
        folder.listFiles()?.forEach { it.delete() }
        val part = File(folder, "${file.name}.parca")
        try {
            download(part, progress)
            if (digest(part) != sha256) throw IOException("dosya özeti tutmuyor")
            if (!part.renameTo(file)) throw IOException("dosya yerine konamadı")
        } finally {
            part.delete()
        }
        return file
    }

    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val LOCK = Any()
        private const val VERSION = 1
        private const val SIZE = 8_938_252L
        private const val SHA256 = "cc92c5e51781e3916ca8666e4cbdf031bffea4c095e7a4a474bf27283125b53a"
        private const val URL =
            "https://raw.githubusercontent.com/sata2500/G-Taray-c-/1e0e7d532af786c38974118ed19220d5d69cdb22/app/src/main/assets/ses/konusma.tflite"
    }
}
