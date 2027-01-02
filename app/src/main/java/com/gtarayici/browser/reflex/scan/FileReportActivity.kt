package com.gtarayici.browser.reflex.scan

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.components.QuarantineSheet
import com.gtarayici.browser.ui.components.ScanFindings
import com.gtarayici.browser.ui.components.ScanSheet
import com.gtarayici.browser.ui.components.ScanningSheet
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dosya taramasının sonucu. Uygulama dosyası yükleyiciye verilmeden önce burada taranır; karantinaya alınan dosyanın neden
 * alındığı da burada anlatılır. Son karar kullanıcınındır.
 */
class FileReportActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val install = IntentCompat.getParcelableExtra(intent, INSTALL, Intent::class.java)
        val guard = components.fileGuard
        if (install?.data == null && !intent.hasExtra(LIST) && intent.getStringExtra(CAGED) == null) return finish()
        setContent {
            val theme by components.settings.theme.collectAsState()
            GTarayiciTheme(mode = theme) {
                if (install != null) {
                    Scan(install)
                } else {
                    val entries by guard.quarantine.entries.collectAsState()
                    var id by rememberSaveable { mutableStateOf(intent.getStringExtra(CAGED)) }
                    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { guard.quarantine.load() } }
                    val caged = id?.let { wanted -> entries.firstOrNull { it.id == wanted } ?: guard.quarantine.get(wanted) }
                    when {
                        caged != null -> Caged(caged, back = { if (intent.hasExtra(LIST)) id = null else finish() })
                        intent.hasExtra(LIST) -> QuarantineSheet(entries, onPick = { id = it.id }, onDismiss = ::finish)
                        else -> LaunchedEffect(Unit) { finish() }
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Scan(install: Intent) {
        var done by androidx.compose.runtime.remember { mutableStateOf(false) }
        var report by androidx.compose.runtime.remember { mutableStateOf<ScanReport?>(null) }
        LaunchedEffect(Unit) {
            val uri = install.data!!
            report = runCatching { components.fileGuard.scan(uri, name(uri)) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
            done = true
        }
        if (!done) return ScanningSheet(onDismiss = ::finish)
        ScanSheet(
            ScanFindings.of(report),
            quarantined = false,
            onPrimary = ::finish,
            onAnyway = { start(install) },
            onLookup = ::lookup,
            onDismiss = ::finish,
        )
    }

    @androidx.compose.runtime.Composable
    private fun Caged(caged: Caged, back: () -> Unit) {
        ScanSheet(
            ScanFindings.of(caged),
            quarantined = true,
            onPrimary = {
                components.applicationScope.launch(Dispatchers.IO) { components.fileGuard.quarantine.delete(caged.id) }
                components.messenger.success(UiText.res(R.string.scan_deleted))
                back()
            },
            onAnyway = { if (caged.packageName.isNotEmpty() || caged.name.endsWith(".apk", true)) installCaged(caged) else takeOut(caged) },
            onLookup = ::lookup,
            onDismiss = back,
        )
    }

    private fun installCaged(caged: Caged) {
        components.applicationScope.launch {
            val uri = runCatching {
                withContext(Dispatchers.IO) { FileProvider.getUriForFile(this@FileReportActivity, "$packageName.reports", components.fileGuard.quarantine.forInstall(caged.id)) }
            }.getOrNull() ?: return@launch components.messenger.error(UiText.res(R.string.download_open_failed))
            start(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    private fun start(install: Intent) {
        runCatching { startActivity(install) }.onFailure { components.messenger.warning(UiText.res(R.string.download_open_failed)) }
        finish()
    }

    /** Dosya "İndirilenler"e geri konur ve karantinadan çıkar. */
    private fun takeOut(caged: Caged) {
        val app = applicationContext
        components.applicationScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { copyOut(app, caged) }.isSuccess }
            if (ok) components.messenger.info(UiText.res(R.string.scan_taken_out)) else components.messenger.error(UiText.res(R.string.download_open_failed))
        }
        finish()
    }

    private fun copyOut(app: Context, caged: Caged) {
        val quarantine = app.components.fileGuard.quarantine
        val plain = quarantine.open(caged.id, File(app.cacheDir, "tarama.cikan"))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, caged.name)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = requireNotNull(app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
                requireNotNull(app.contentResolver.openOutputStream(uri)).use { out -> plain.inputStream().use { it.copyTo(out) } }
            } else {
                @Suppress("DEPRECATION")
                val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                plain.copyTo(File(folder, File(caged.name).name), overwrite = false)
            }
            quarantine.delete(caged.id)
        } finally {
            plain.delete()
        }
    }

    /** Dosya gönderilmez: yalnızca özeti, kullanıcının açtığı sekmede VirusTotal'a sorulur. */
    private fun lookup(sha256: String) {
        startActivity(lookup(this, sha256))
        finish()
    }

    private fun name(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.endsWith(".apk", true) } ?: "uygulama.apk"

    companion object {
        private const val INSTALL = "kur"
        private const val CAGED = "karantina"
        private const val LIST = "liste"

        fun install(context: Context, install: Intent): Intent =
            Intent(context, FileReportActivity::class.java).putExtra(INSTALL, install).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun quarantined(context: Context, id: String): Intent =
            Intent(context, FileReportActivity::class.java).putExtra(CAGED, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun lookup(context: Context, sha256: String): Intent =
            Intent(context, BrowserActivity::class.java).setAction(Intent.ACTION_VIEW).setData("https://www.virustotal.com/gui/file/$sha256".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

        fun list(context: Context): Intent = Intent(context, FileReportActivity::class.java).putExtra(LIST, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
