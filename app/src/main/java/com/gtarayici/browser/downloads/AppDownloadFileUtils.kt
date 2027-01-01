package com.gtarayici.browser.downloads

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.gtarayici.browser.vault.Vault
import mozilla.components.support.utils.DownloadFileUtils

/**
 * Mozilla'nın dosya yardımcıları yalnızca "İndirilenler" klasörünün kendisini (ya da kullanıcının seçtiği bir SAF
 * klasörünü) tanır. Uygulama dosyaları alt klasörlere (Download/G-Tarayıcı/…) ve gizli kasaya kaydettiği için bütün
 * dosyalar "yok" görünüyor, açılışta indirme kayıtları siliniyor ve dosyalar başka uygulamayla açılamıyordu.
 */
class AppDownloadFileUtils(private val context: Context, private val base: DownloadFileUtils) : DownloadFileUtils by base {

    override fun fileExists(directoryPath: String, fileName: String?): Boolean =
        // Kasadaki dosyanın varlığını kasa kendisi izler; kaydı burada silinmez.
        directoryPath.startsWith(Vault.DOWNLOAD_PREFIX) || findDownloadFileUri(fileName, directoryPath) != null

    override fun findDownloadFileUri(fileName: String?, directoryPath: String): Uri? =
        DownloadedFiles.uri(context, fileName, directoryPath) ?: base.findDownloadFileUri(fileName, directoryPath)

    override fun findShareableDownloadFileUri(fileName: String?, directoryPath: String): Uri? {
        val uri = DownloadedFiles.uri(context, fileName, directoryPath)
            ?: return base.findShareableDownloadFileUri(fileName, directoryPath)
        if (uri.scheme != "file") return uri
        val path = uri.path ?: return null
        return runCatching {
            FileProvider.getUriForFile(context, context.packageName + PROVIDER_SUFFIX, java.io.File(path))
        }.getOrNull()
    }

    override fun createOpenFileIntent(fileName: String?, directoryPath: String, downloadContentType: String?): Intent? {
        val uri = findShareableDownloadFileUri(fileName, directoryPath) ?: return null
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, getSafeContentType(fileName, downloadContentType, uri))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Dosya bulunamazsa ya da onu açabilen uygulama yoksa false: çağıran kullanıcıya bunu söyler. */
    override fun openFile(fileName: String?, directoryPath: String, contentType: String?): Boolean {
        val intent = createOpenFileIntent(fileName, directoryPath, contentType) ?: return false
        return try {
            val apk = intent.type == "application/vnd.android.package-archive" || fileName.orEmpty().endsWith(".apk", ignoreCase = true)
            context.startActivity(if (apk) com.gtarayici.browser.reflex.scan.FileReportActivity.install(context, intent) else intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private companion object {
        /** Mozilla'nın indirme bileşeninin dosya sağlayıcısı (bildirimi manifestinde o ekler). */
        const val PROVIDER_SUFFIX = ".feature.downloads.fileprovider"
    }
}
