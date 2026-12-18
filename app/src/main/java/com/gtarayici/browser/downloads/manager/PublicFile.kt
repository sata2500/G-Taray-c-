package com.gtarayici.browser.downloads.manager

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel

/**
 * İndirilen dosyanın doğrudan yazıldığı "İndirilenler" kaydı. Android 10+ dosya, tamamlanana kadar diğer
 * uygulamalara görünmeyen (IS_PENDING) bir MediaStore kaydıdır; parçalar dosyadaki konumlarına doğrudan yazılır,
 * geçici bir kopya oluşmaz. Android 9'da uygulamanın kendi İndirilenler klasörü kullanılır.
 */
class PublicFile private constructor(
    private val context: Context,
    val uri: Uri?,
    private val file: File?,
    private val descriptor: ParcelFileDescriptor?,
    private val channel: FileChannel,
    private val requestedName: String,
    private val local: RandomAccessFile? = null,
    /** İndirilenler içindeki alt klasör (ör. oynatma listesinin adı); yoksa null. */
    private val folder: String? = null,
) {
    val sink: DownloadSink = object : DownloadSink {
        override fun write(position: Long, buffer: ByteArray, length: Int) {
            val data = ByteBuffer.wrap(buffer, 0, length)
            var at = position
            while (data.hasRemaining()) at += channel.write(data, at)
        }
    }

    /** Uygulamanın kendi alanındaki geçici dosya (kasaya gidecek indirmeler); yoksa null. */
    val localFile: File? get() = file

    /** İndirilenler içindeki klasör (ör. "G-Tarayıcı/Videolar"); kökteyse null. Yarım indirmeyi yeniden açmak için saklanır. */
    val relativeFolder: String? get() = folder

    /** Dosyanın oluşturulurken istenen adı. */
    val displayName: String get() = requestedName

    /**
     * Dosya İndirilenler'de MediaStore kaydı (Android 10+) mı? Bu kayda yazmalar sistemin dosya hizmetinden (FUSE)
     * geçer; çok sayıda küçük yazma burada çok yavaşlar. Değilse dosya doğrudan diskte durur.
     */
    val isMediaStore: Boolean get() = uri != null

    /**
     * [source] dosyasının içeriğini bu dosyaya büyük parçalarla yazar (önceki içerik silinir). Uygulamanın kendi alanında
     * hazırlanan dosyayı İndirilenler'e taşımak için.
     */
    fun copyFrom(source: File, onProgress: (Float) -> Unit = {}, isActive: () -> Boolean = { true }): Long {
        channel.truncate(0)
        return FileCopy.copy(source, channel, onProgress, isActive)
    }

    /** Dosyanın kendisi: kendi başına yazan araçlar (ör. görüntü ve sesi birleştiren MediaMuxer) için. */
    val fileDescriptor: java.io.FileDescriptor get() = descriptor?.fileDescriptor ?: local!!.fd

    /** Sırayla yazmak için (HLS). */
    fun outputStream(): OutputStream = Channels.newOutputStream(channel.position(0))

    fun reset() {
        channel.truncate(0)
    }

    /** Dosyayı tamamlar ve görünür yapar; klasör yolu ile sistemin verdiği gerçek adı döndürür. */
    fun commit(): Pair<String, String> {
        channel.force(true)
        channel.close()
        descriptor?.close()
        val target = uri
        if (target != null) {
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            context.contentResolver.update(target, values, null, null)
            val saved = context.contentResolver.query(target, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: requestedName
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
            return (if (folder != null) "$base/$folder" else base) to saved
        }
        return file!!.parentFile!!.absolutePath to file.name
    }

    /** Yarım kalan dosyayı siler. */
    fun discard() {
        runCatching { channel.close() }
        runCatching { descriptor?.close() }
        uri?.let { target -> runCatching { context.contentResolver.delete(target, null, null) } }
        file?.delete()
    }

    companion object {
        /**
         * Android, türle uzantı uyuşmazsa adın sonuna ikinci bir uzantı ekler ("video.ts" + video/mp2t → "video.ts.m2ts").
         * Bu yüzden tür, uzantının telefondaki karşılığından alınır; uzantı yoksa ya da tanınmıyorsa sunucunun dediği kalır.
         */
        private fun storageMime(name: String, mime: String?): String? {
            val served = mime?.substringBefore(';')?.trim()?.takeIf { it.contains('/') }
            val extension = name.substringAfterLast('.', "").lowercase()
            val known = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            return when {
                known != null -> known
                extension == "ts" -> "application/octet-stream"
                else -> served
            }
        }

        /** Uygulamanın kendi alanında, diğer uygulamalara ve galeriye görünmeyen geçici dosya. */
        fun createLocal(context: Context, target: File, name: String): PublicFile =
            RandomAccessFile(target, "rw").let { PublicFile(context, null, target, null, it.channel, name, it) }

        /**
         * [folder]: İndirilenler içinde bir alt klasör (ör. "İndirilenler/Oynatma listesi adı").
         * [base]: alt klasörün de içinde bulunacağı ana klasör yolu (ör. "G-Tarayıcı/Videolar"); her parçası ayrı temizlenir.
         */
        fun create(context: Context, name: String, mime: String?, folder: String? = null, base: String? = null): PublicFile {
            val sub = listOfNotNull(
                base?.split('/')?.map { DownloadNames.sanitize(it) }?.filter { it.isNotBlank() }?.joinToString("/")?.takeIf { it.isNotBlank() },
                folder?.let { DownloadNames.sanitize(it) }?.takeIf { it.isNotBlank() },
            ).joinToString("/").takeIf { it.isNotBlank() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    sub?.let { put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$it") }
                    storageMime(name, mime)?.let { put(MediaStore.Downloads.MIME_TYPE, it) }
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("İndirilenler klasöründe dosya oluşturulamadı")
                val descriptor = context.contentResolver.openFileDescriptor(uri, "rw") ?: error("Dosya açılamadı")
                val channel = FileOutputStream(descriptor.fileDescriptor).channel
                return PublicFile(context, uri, null, descriptor, channel, name, folder = sub)
            }
            val root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val dir = if (sub != null) File(root, sub).apply { mkdirs() } else root
            var target = File(dir, name)
            var n = 1
            while (target.exists()) {
                val base = name.substringBeforeLast('.', name)
                val ext = name.substringAfterLast('.', "").let { if (it.isEmpty() || it == name) "" else ".$it" }
                target = File(dir, "$base (${n++})$ext")
            }
            return RandomAccessFile(target, "rw").let { PublicFile(context, null, target, null, it.channel, target.name, it, folder = sub) }
        }

        /**
         * Yarım kalmış indirmenin dosyasını, uygulama yeniden açıldığında kaldığı yerden yazmak için yeniden açar
         * (içeriği silinmez). Dosya artık yoksa (ör. sistem bekleyen kaydı sildiyse) null.
         */
        fun reopen(context: Context, uri: Uri?, path: String?, name: String, folder: String?): PublicFile? = runCatching {
            if (uri != null) {
                val descriptor = context.contentResolver.openFileDescriptor(uri, "rw") ?: return@runCatching null
                val channel = FileOutputStream(descriptor.fileDescriptor).channel
                PublicFile(context, uri, null, descriptor, channel, name, folder = folder)
            } else {
                val target = path?.let(::File)?.takeIf { it.exists() } ?: return@runCatching null
                RandomAccessFile(target, "rw").let { PublicFile(context, null, target, null, it.channel, target.name, it, folder = folder) }
            }
        }.getOrNull()
    }
}
