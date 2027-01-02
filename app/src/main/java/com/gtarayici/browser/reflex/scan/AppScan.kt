package com.gtarayici.browser.reflex.scan

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.LruCache
import com.gtarayici.browser.reflex.ApkInspector
import java.io.File

/** Yüklü bir uygulamanın tarama sonucu. */
data class AppResult(val label: String, val packageName: String, val fromStore: Boolean, val report: ScanReport)

/** Taramanın özeti. [deep]: mağaza dışından kurulduğu için dosyası da incelenen uygulama sayısı. */
data class AppScanResult(val total: Int, val deep: Int, val risky: List<AppResult>, val signatures: Int)

/**
 * Telefondaki uygulamaların taranması. Hepsinin adı ve geliştirici imzası takip yazılımı listesiyle karşılaştırılır; mağaza
 * dışından kurulanların dosyası da inen bir dosya gibi incelenir. Mağazadan gelenlerin dosyası okunmaz: gigabaytlarca okuma
 * gerekir ve onları zaten mağaza denetler. Uygulama listesi telefondan çıkmaz ve saklanmaz.
 */
class AppScan(private val context: Context) {
    private val packages get() = context.packageManager

    /** Değişmeyen uygulama aynı açılışta yeniden okunmaz. */
    private val seen = LruCache<String, ScanReport>(64)

    fun run(list: SignatureList?, inspect: (File, String) -> ScanReport, progress: (Int, Int) -> Unit, cancelled: () -> Boolean): AppScanResult {
        val apps = installed()
        val risky = ArrayList<AppResult>()
        var deep = 0
        apps.forEachIndexed { index, app ->
            if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException()
            progress(index, apps.size)
            val store = fromStore(app.packageName)
            if (!store) deep++
            val report = runCatching { if (store) known(app, list) else full(app, inspect) }.getOrElse {
                if (it is kotlin.coroutines.cancellation.CancellationException) throw it
                null
            } ?: return@forEachIndexed
            if (report.level == ScanReport.Level.MALWARE || report.level == ScanReport.Level.SUSPICIOUS || (!store && report.level == ScanReport.Level.CAREFUL)) {
                risky += AppResult(packages.getApplicationLabel(app).toString(), app.packageName, store, report)
            }
        }
        return AppScanResult(apps.size, deep, risky.sortedByDescending { it.report.level }, list?.size ?: 0)
    }

    /** Telefonla gelenler ve bizim kurduklarımız dışındaki uygulamalar. */
    private fun installed(): List<ApplicationInfo> {
        val all = if (Build.VERSION.SDK_INT >= 33) packages.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0)) else packages.getInstalledApplications(0)
        return all.filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && !it.packageName.startsWith("com.gtarayici.") }
    }

    /** Yalnızca adı ve imzası listede mi; değilse null. */
    private fun known(app: ApplicationInfo, list: SignatureList?): ScanReport? {
        list ?: return null
        val name = list.packageName(app.packageName) ?: ApkInspector.certificates(packages, app.packageName).firstNotNullOfOrNull(list::certificate) ?: return null
        return ScanReport(app.packageName, "", "Stalkerware.$name", null, null, null, DeepVerdict(0, emptyList()), emptyList(), null, false, list.size)
    }

    private fun full(app: ApplicationInfo, inspect: (File, String) -> ScanReport): ScanReport {
        val file = File(app.sourceDir)
        val key = "${app.packageName}|${file.lastModified()}|${file.length()}"
        return seen.get(key) ?: inspect(file, "${app.packageName}.apk").also { seen.put(key, it) }
    }

    private fun fromStore(name: String): Boolean = runCatching {
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            packages.getInstallSourceInfo(name).installingPackageName
        } else {
            @Suppress("DEPRECATION") packages.getInstallerPackageName(name)
        }
        installer in STORES
    }.getOrDefault(false)

    private companion object {
        val STORES = setOf(
            "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.xiaomi.mipicks", "com.vivo.appstore",
            "com.bbk.appstore", "com.heytap.market", "com.oppo.market", "com.amazon.venezia", "org.fdroid.fdroid",
        )
    }
}
