package com.gtarayici.browser.bridge

import android.annotation.SuppressLint
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import org.xmlpull.v1.XmlSerializer
import java.io.ByteArrayOutputStream

/**
 * Bir ekrandaki öğeleri `uiautomator dump` biçiminde yazar, yazı alanlarını doldurur. Yalnızca [VirtualScreen] işleminde, kabuk yetkisiyle çalışır;
 * hazır araç hep ana ekranı okuduğu için gereklidir.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
@RequiresApi(Build.VERSION_CODES.S)
internal object ScreenTree {
    /** Kullanıcının erişilebilirlik hizmetleri (ekran okuyucu gibi) bu sırada kapanmasın. */
    private const val KEEP_SERVICES = 1
    private const val ALL_WINDOWS_AND_IDS = 0x40 or 0x10
    private const val MAX_NODES = 5000
    private const val MAX_DEPTH = 100
    private const val OWN = "com.gtarayici.browser"
    private const val PAGE_WAIT = 400L
    private const val PAGE_TRIES = 6
    private const val PAGE_DEPTH = 24

    fun dump(display: Int): ByteArray? = connected { ui ->
        runCatching { ui.waitForIdle(300, 2_000) }
        var found = roots(ui, display) ?: return@connected null
        // Tarayıcımız sayfa ağacını ancak biri sorunca kurar: ilk soruşta sayfa boşsa dolması kısa süre beklenir.
        var left = PAGE_TRIES
        while (left-- > 0 && found.any { it.packageName?.startsWith(OWN) == true && !it.hasPage(0) }) {
            Thread.sleep(PAGE_WAIT)
            found = roots(ui, display) ?: break
        }
        write(found)
    }

    private fun AccessibilityNodeInfo.hasPage(depth: Int): Boolean =
        className == "android.webkit.WebView" ||
            depth < PAGE_DEPTH && (0 until childCount).any { getChild(it)?.hasPage(depth + 1) == true }

    /** Odaktaki yazı alanının sonuna ekler; boş yanıt başarı, yoksa nedeni. */
    fun type(display: Int, text: String): String = connected { ui ->
        val field = roots(ui, display)?.firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
        if (field == null || !field.isEditable) return@connected "odakta bir yazı alanı yok; önce alana dokunun"
        // İpucu yazısı, alan boşken metin gibi döner.
        val old = field.text?.toString().orEmpty().takeUnless { field.isShowingHintText || field.isPassword }.orEmpty()
        val value = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old + text) }
        if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value)) "" else "bu alana böyle yazılamıyor; harf harf yazmak için: input text"
    } ?: "yazılamadı"

    private fun roots(ui: UiAutomation, display: Int): List<AccessibilityNodeInfo>? {
        repeat(10) {
            val roots = ui.windowsOnAllDisplays[display].orEmpty().mapNotNull { it.root }
            if (roots.isNotEmpty()) return roots
            Thread.sleep(200)
        }
        return null
    }

    // Bağlantı her seferinde kapanır: telefonda aynı anda tek bir böyle bağlantı olabilir, `uiautomator` da çalışabilsin.
    private fun <T> connected(block: (UiAutomation) -> T?): T? {
        val loop = HandlerThread("ekran-agaci").apply { start() }
        val connection = Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().newInstance()
        val ui = UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, Class.forName("android.app.IUiAutomationConnection"))
            .apply { isAccessible = true }.newInstance(loop.looper, connection)
        try {
            UiAutomation::class.java.getMethod("connect", Int::class.java).invoke(ui, KEEP_SERVICES)
            ui.serviceInfo = ui.serviceInfo.apply { flags = flags or ALL_WINDOWS_AND_IDS }
            return block(ui)
        } finally {
            runCatching { UiAutomation::class.java.getMethod("disconnect").invoke(ui) }
            loop.quit()
        }
    }

    private fun write(roots: List<AccessibilityNodeInfo>): ByteArray {
        val out = ByteArrayOutputStream()
        val xml = Xml.newSerializer().apply { setOutput(out, "UTF-8") }
        xml.startDocument("UTF-8", true)
        xml.startTag("", "hierarchy")
        val count = intArrayOf(0)
        roots.forEachIndexed { i, root -> xml.node(root, i, 0, count) }
        xml.endTag("", "hierarchy")
        xml.endDocument()
        return out.toByteArray()
    }

    private fun XmlSerializer.node(n: AccessibilityNodeInfo, index: Int, depth: Int, count: IntArray) {
        if (depth > MAX_DEPTH || ++count[0] > MAX_NODES) return
        if (!n.isVisibleToUser) {
            // Compose, içine konan görünümü (ör. web sayfası) görünmez bildirir; içindekiler yine ekrandadır.
            if (n.className?.endsWith(".AndroidViewHolder") == true) {
                for (i in 0 until n.childCount) n.getChild(i)?.let { node(it, i, depth + 1, count) }
            }
            return
        }
        val r = Rect().also(n::getBoundsInScreen)
        startTag("", "node")
        put("index", index)
        put("text", n.text)
        put("resource-id", n.viewIdResourceName)
        put("class", n.className)
        put("package", n.packageName)
        put("content-desc", n.contentDescription)
        put("checkable", n.isCheckable)
        @Suppress("DEPRECATION")
        put("checked", n.isChecked)
        put("clickable", n.isClickable)
        put("enabled", n.isEnabled)
        put("focusable", n.isFocusable)
        put("focused", n.isFocused)
        put("scrollable", n.isScrollable)
        put("long-clickable", n.isLongClickable)
        put("password", n.isPassword)
        put("selected", n.isSelected)
        put("bounds", "[${r.left},${r.top}][${r.right},${r.bottom}]")
        for (i in 0 until n.childCount) n.getChild(i)?.let { node(it, i, depth + 1, count) }
        endTag("", "node")
    }

    private fun XmlSerializer.put(name: String, value: Any?) {
        attribute("", name, printable(value?.toString().orEmpty()))
    }

    /** XML'de yeri olmayan karakterler yazılırken hata verir: denetim karakterleri ve emojinin tek kalmış yarısı boşluk olur. */
    internal fun printable(text: String): String = buildString(text.length) {
        text.codePoints().forEach { if (it < ' '.code || it in 0xD800..0xDFFF || it in 0xFFFE..0xFFFF) append(' ') else appendCodePoint(it) }
    }
}
