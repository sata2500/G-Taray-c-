package com.gtarayici.browser.reflex

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.core.content.IntentCompat
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.components.ApkCheckSheet
import com.gtarayici.browser.ui.feedback.UiText
import com.gtarayici.browser.ui.theme.GTarayiciTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** İndirilen uygulama dosyası yükleyiciye verilmeden önce incelenir ve ne isteyeceği söylenir. */
class ApkCheckActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val install = IntentCompat.getParcelableExtra(intent, INSTALL, Intent::class.java)
        val uri = install?.data
        if (uri == null) return finish()
        setContent {
            val theme by components.settings.theme.collectAsState()
            val result by produceState<Pair<ApkFacts?, ApkVerdict>?>(null) {
                value = withContext(Dispatchers.IO) { inspect(uri) }.let { it to ApkVerdict.of(it) }
            }
            GTarayiciTheme(mode = theme) {
                result?.let { (facts, verdict) ->
                    ApkCheckSheet(facts, verdict, onInstall = {
                        runCatching { startActivity(install) }.onFailure { components.messenger.warning(UiText.res(R.string.download_open_failed)) }
                        finish()
                    }, onDismiss = ::finish)
                }
            }
        }
    }

    /** Android okuyucusu dosya yolu ister: indirilen dosya geçici olarak uygulamanın önbelleğine kopyalanır. */
    private fun inspect(uri: Uri): ApkFacts? {
        val copy = File(cacheDir, "denetim.apk")
        return try {
            contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } } ?: return null
            ApkInspector.read(this, copy)
        } catch (e: java.io.IOException) {
            null
        } catch (e: SecurityException) {
            null
        } finally {
            copy.delete()
        }
    }

    companion object {
        private const val INSTALL = "kur"

        fun intent(context: Context, install: Intent): Intent =
            Intent(context, ApkCheckActivity::class.java).putExtra(INSTALL, install).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
