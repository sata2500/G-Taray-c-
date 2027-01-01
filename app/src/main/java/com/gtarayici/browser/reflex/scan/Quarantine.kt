package com.gtarayici.browser.reflex.scan

import android.content.Context
import android.net.Uri
import com.gtarayici.browser.reflex.ApkVerdict
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Karantinadaki dosyanın kaydı. */
data class Caged(
    val id: String,
    val name: String,
    val type: String,
    val source: String,
    val at: Long,
    val size: Long,
    val sha256: String,
    val threat: String,
    val inside: String,
    val appName: String,
    val packageName: String,
    val behaviours: List<Behaviour>,
    val findings: List<ApkVerdict.Finding>,
    val addresses: List<String>,
)

/**
 * Zararlı dosyaların kilitli tutulduğu yer: uygulamanın kendi alanında, baytları çevrilmiş olarak durur. Başka uygulama
 * göremez, yanlışlıkla açılamaz ve kurulamaz; yalnızca kullanıcı isterse eski hâline döner.
 */
class Quarantine(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "karantina")
    private val _entries = MutableStateFlow<List<Caged>>(emptyList())
    val entries: StateFlow<List<Caged>> = _entries.asStateFlow()

    /** Arka planda çağrılır. */
    fun load() {
        _entries.value = dir.listFiles { file -> file.extension == "json" }.orEmpty().mapNotNull { runCatching { read(it) }.getOrNull() }.sortedByDescending { it.at }
    }

    fun get(id: String): Caged? = File(dir, "$id.json").takeIf { ID.matches(id) && it.exists() }?.let { runCatching { read(it) }.getOrNull() }

    fun put(uri: Uri, report: ScanReport, type: String?, source: String): String? {
        dir.mkdirs()
        val id = UUID.randomUUID().toString()
        val body = File(dir, "$id.kilitli")
        val size = app.contentResolver.openInputStream(uri)?.use { input -> body.outputStream().use { flip(input, it) } } ?: return null
        val json = JSONObject()
            .put("name", report.name).put("type", type.orEmpty()).put("source", source).put("at", System.currentTimeMillis()).put("size", size)
            .put("sha256", report.sha256).put("threat", report.threat.orEmpty()).put("inside", report.inside.orEmpty())
            .put("app", report.app?.name.orEmpty()).put("package", report.app?.packageName.orEmpty())
            .put("behaviours", JSONArray(report.deep.behaviours.map { it.name }))
            .put("findings", JSONArray(report.verdict?.findings.orEmpty().map { it.name }))
            .put("addresses", JSONArray(report.addresses))
        File(dir, "$id.json").writeText(json.toString())
        load()
        return id
    }

    fun delete(id: String) {
        if (!ID.matches(id)) return
        listOf("kilitli", "json", "apk").forEach { File(dir, "$id.$it").delete() }
        load()
    }

    /** Kullanıcı "yine de" dedi: dosya kurulabilsin ya da dışarı alınabilsin diye eski hâline çevrilir. */
    fun open(id: String, target: File): File {
        require(ID.matches(id))
        target.parentFile?.mkdirs()
        File(dir, "$id.kilitli").inputStream().use { input -> target.outputStream().use { flip(input, it) } }
        return target
    }

    /** Kurulum için çözülmüş kopya; Android yükleyicisi okurken durur, sonraki açılışta silinir. */
    fun forInstall(id: String): File = open(id, File(File(app.cacheDir, "reports/kur").apply { deleteRecursively(); mkdirs() }, "uygulama.apk"))

    fun clearInstall() {
        File(app.cacheDir, "reports/kur").deleteRecursively()
    }

    private fun flip(input: InputStream, output: OutputStream): Long {
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            for (i in 0 until count) buffer[i] = (buffer[i].toInt() xor MASK).toByte()
            output.write(buffer, 0, count)
            total += count
        }
    }

    private fun read(file: File): Caged = JSONObject(file.readText()).let { json ->
        fun words(key: String) = json.optJSONArray(key).let { array -> (0 until (array?.length() ?: 0)).map { array!!.getString(it) } }
        Caged(
            file.nameWithoutExtension, json.optString("name"), json.optString("type"), json.optString("source"), json.optLong("at"), json.optLong("size"),
            json.optString("sha256"), json.optString("threat"), json.optString("inside"), json.optString("app"), json.optString("package"),
            words("behaviours").mapNotNull { name -> Behaviour.entries.firstOrNull { it.name == name } },
            words("findings").mapNotNull { name -> ApkVerdict.Finding.entries.firstOrNull { it.name == name } },
            words("addresses"),
        )
    }

    private companion object {
        const val MASK = 0x5A
        val ID = Regex("[0-9a-f-]{36}")
    }
}
