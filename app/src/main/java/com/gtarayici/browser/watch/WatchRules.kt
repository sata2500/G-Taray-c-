package com.gtarayici.browser.watch

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor

enum class WatchMode { PRICE, PART, PAGE }

/** Bir denetimde okunan içerik. [text] kullanıcıya gösterilecek değer; [lines] yalnızca "bütün sayfa" türünde doludur. */
data class Reading(val text: String, val amount: Double? = null, val lines: List<String> = emptyList())

/** Yeni değer ile eskisinin farkı; bildirimde ve listede gösterilir. */
data class Change(val text: String, val drop: Boolean = false, val rise: Boolean = false)

/** Sayfadan okuma ve karşılaştırma kuralları (saf, test edilebilir; ağ ve Android yok). */
object WatchRules {
    private val SKIP = setOf("script", "style", "noscript", "template", "nav", "header", "footer", "aside", "iframe", "svg", "select", "option", "textarea", "button")
    private const val MAX_TEXT = 4_000
    private const val MAX_LINE = 300
    private const val MAX_DEPTH = 12

    fun read(document: Document, mode: WatchMode, selector: String): Reading? = when (mode) {
        WatchMode.PRICE -> price(document)
        WatchMode.PART -> part(document, selector)
        WatchMode.PAGE -> lines(document).takeIf { it.isNotEmpty() }?.let { Reading(it.first(), lines = it) }
    }

    /** [known] o güne kadar görülmüş satırların özetleri (bkz. [hash]). Değişiklik yoksa null. */
    fun change(mode: WatchMode, oldText: String, oldAmount: Double?, known: Set<Int>, now: Reading): Change? = when (mode) {
        WatchMode.PRICE -> if (oldAmount == null || now.amount == null || oldAmount == now.amount) null
        else Change("$oldText → ${now.text}", drop = now.amount < oldAmount, rise = now.amount > oldAmount)
        WatchMode.PART -> if (oldText == now.text) null else Change(now.text.take(MAX_LINE))
        WatchMode.PAGE -> now.lines.filter { hash(it) !in known }.takeIf { it.isNotEmpty() }?.let { fresh ->
            Change(fresh.first().take(MAX_LINE) + if (fresh.size > 1) " (+${fresh.size - 1})" else "")
        }
    }

    /** Yalnızca sayısı değişen satır ("1.204 görüntülenme", "3 dk önce") yeni sayılmaz. */
    fun hash(line: String): Int = line.lowercase().replace(Regex("\\d+([.,:]\\d+)*"), "#").hashCode()

    // --- Fiyat -----------------------------------------------------------------------------------------------

    /** Mağazaların arama motorları için sayfaya koyduğu fiyat bilgisi. */
    fun price(document: Document): Reading? {
        for (script in document.select("script[type=application/ld+json]")) {
            val root = runCatching { JSONTokener(script.data().trim()).nextValue() }.getOrNull() ?: continue
            jsonPrice(root, 0)?.let { return it }
        }
        val meta = document.selectFirst("meta[property=product:price:amount], meta[property=og:price:amount]")
        amount(meta?.attr("content"))?.let {
            return reading(it, document.selectFirst("meta[property=product:price:currency], meta[property=og:price:currency]")?.attr("content"))
        }
        val item = document.selectFirst("[itemprop=price], [itemprop=lowPrice]") ?: return null
        val value = amount(item.attr("content").ifBlank { item.text() }) ?: return null
        return reading(value, document.selectFirst("[itemprop=priceCurrency]")?.let { it.attr("content").ifBlank { it.text() } })
    }

    private fun jsonPrice(node: Any?, depth: Int): Reading? {
        if (depth > MAX_DEPTH) return null
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) jsonPrice(node.opt(i), depth + 1)?.let { return it }
            is JSONObject -> {
                node.opt("offers")?.let { offers -> offerPrice(offers)?.let { return it } }
                for (key in listOf("@graph", "mainEntity", "mainEntityOfPage", "hasVariant", "itemOffered")) jsonPrice(node.opt(key), depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun offerPrice(offers: Any): Reading? {
        if (offers is JSONArray) return (0 until offers.length()).firstNotNullOfOrNull { i -> offers.opt(i)?.let(::offerPrice) }
        if (offers !is JSONObject) return null
        val spec = offers.opt("priceSpecification").let { if (it is JSONArray) it.opt(0) else it } as? JSONObject
        val value = listOf(offers.opt("price"), offers.opt("lowPrice"), spec?.opt("price")).firstNotNullOfOrNull { amount(it?.toString()) }
            ?: return offers.opt("offers")?.let(::offerPrice)
        return reading(value, offers.optString("priceCurrency").ifBlank { spec?.optString("priceCurrency").orEmpty() })
    }

    private fun reading(value: Double, currency: String?): Reading {
        val unit = when (currency?.trim()?.uppercase()) {
            null, "" -> ""
            "TRY", "TL" -> " TL"
            "USD" -> " $"
            "EUR" -> " €"
            "GBP" -> " £"
            else -> " ${currency.trim().uppercase().take(4)}"
        }
        val whole = value % 1.0 == 0.0
        return Reading(String.format(java.util.Locale.forLanguageTag("tr"), if (whole) "%,.0f" else "%,.2f", value) + unit, value)
    }

    /** "1.299,90 TL", "1,299.90", "1299.9", "1.299" → sayı. */
    fun amount(text: String?): Double? {
        val digits = Regex("\\d[\\d.,\\s\\u00a0]*").find(text.orEmpty())?.value?.filterNot { it.isWhitespace() || it == '\u00a0' }?.trimEnd('.', ',') ?: return null
        val last = digits.indexOfLast { it == '.' || it == ',' }
        if (last < 0) return digits.toDoubleOrNull()?.takeIf { it > 0 }
        val separator = digits[last]
        val other = if (separator == '.') ',' else '.'
        val decimals = digits.length - last - 1
        // Tek tür ayraç ve ardından tam üç hane: binlik ayracıdır. Aynı ayraç birden çoksa da öyle.
        val thousands = other !in digits && (decimals == 3 || digits.count { it == separator } > 1)
        val plain = digits.filter { it.isDigit() || (it == separator && !thousands) }.replace(separator, '.')
        return plain.toDoubleOrNull()?.takeIf { it > 0 }
    }

    // --- Metin -----------------------------------------------------------------------------------------------

    private fun part(document: Document, selector: String): Reading? {
        val found = runCatching { document.select(selector) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val text = found.joinToString("\n") { it.text().trim() }.trim()
        return text.takeIf { it.isNotEmpty() }?.let { Reading(it.take(MAX_TEXT)) }
    }

    /** Sayfanın ana metni, blok blok; menü, üst ve alt bölümler sayılmaz. */
    fun lines(document: Document): List<String> {
        val body = document.body()
        val lines = LinkedHashSet<String>()
        val current = StringBuilder()
        fun flush() {
            val line = current.toString().replace(Regex("\\s+"), " ").trim()
            current.clear()
            if (line.count { it.isLetter() } >= 4) lines += line.take(MAX_LINE)
        }
        NodeTraversor.filter(object : org.jsoup.select.NodeFilter {
            override fun head(node: org.jsoup.nodes.Node, depth: Int): org.jsoup.select.NodeFilter.FilterResult {
                if (node is TextNode) current.append(node.wholeText)
                if (node is Element) {
                    if (node.normalName() in SKIP) return org.jsoup.select.NodeFilter.FilterResult.SKIP_ENTIRELY
                    if (node.isBlock || node.normalName() == "br") flush()
                }
                return org.jsoup.select.NodeFilter.FilterResult.CONTINUE
            }

            override fun tail(node: org.jsoup.nodes.Node, depth: Int): org.jsoup.select.NodeFilter.FilterResult {
                if (node is Element && node.isBlock) flush()
                return org.jsoup.select.NodeFilter.FilterResult.CONTINUE
            }
        }, body)
        flush()
        return lines.toList()
    }
}
