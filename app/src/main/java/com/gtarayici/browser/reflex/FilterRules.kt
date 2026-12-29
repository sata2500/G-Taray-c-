package com.gtarayici.browser.reflex

import java.net.IDN
import org.json.JSONArray
import org.json.JSONObject

/** Kullanıcının yazdığı tek satırlık filtre; uBlock Origin'in yazımının küçük ve anlaşılır bir bölümü. */
sealed interface FilterRule {
    /**
     * `site##seçici` bölümü gizler, `site#@#seçici` aynı seçiciyi o sitede geçersiz kılar. [sites] boşsa bütün siteler.
     * [unlock]: gizlemek yerine kaydırmayı açar (`:style(overflow: auto !important)`); ekranı kaplayan pencereler için.
     */
    data class Hide(
        val sites: List<String>,
        val not: List<String>,
        val selector: String,
        val exception: Boolean = false,
        val unlock: Boolean = false,
    ) : FilterRule

    /** `||alan^` o adrese giden istekleri engeller, `@@||alan^` izin verir (yalnız bu listedeki engellere karşı). */
    data class Request(val pattern: String, val allow: Boolean = false) : FilterRule
}

/** Satır neden kullanılamadı; kullanıcıya bu söylenir, satır sessizce yutulmaz. */
enum class FilterProblem { SYNTAX, SITE, SELECTOR, TOO_BROAD, SCRIPT, ADVANCED, OPTIONS }

sealed interface ParsedFilter {
    data class Valid(val rule: FilterRule) : ParsedFilter
    data class Invalid(val problem: FilterProblem) : ParsedFilter

    /** Boş satır ya da açıklama. */
    data object Nothing : ParsedFilter
}

object FilterRules {
    const val MAX_LENGTH = 2_000

    private val HOST = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*")
    private val REQUEST = Regex("\\|\\|([a-z0-9.-]+)([/^][a-z0-9.\\-_~/*^?=&%:+,]*\\|?)?")
    private val SCROLL = Regex("^(.*):style\\(\\s*overflow\\s*:\\s*auto\\s*!important\\s*;?\\s*\\)$")
    private val PROCEDURAL = Regex(
        ":(has-text|contains|upward|nth-ancestor|xpath|matches-[a-z-]+|remove(-[a-z]+)?|style|watch-attrs?|min-text-length|others|if|if-not|-abp-[a-z-]+)\\b",
    )
    private val WHOLE_PAGE = setOf("*", "html", "body", ":root", "html body", "html > body")

    fun parse(line: String): ParsedFilter {
        val text = line.trim()
        return when {
            text.isEmpty() || text.startsWith("!") || text.startsWith("[Adblock") || text.startsWith("# ") -> ParsedFilter.Nothing
            text.length > MAX_LENGTH -> ParsedFilter.Invalid(FilterProblem.SYNTAX)
            else -> cosmetic(text) ?: request(text)
        }
    }

    private fun cosmetic(text: String): ParsedFilter? {
        // Site adlarında # olmaz: ilk # ayraçtır.
        val at = text.indexOf('#').takeIf { it >= 0 } ?: return null
        val rest = text.substring(at)
        val (mark, exception) = when {
            rest.startsWith("##") -> "##" to false
            rest.startsWith("#@#") -> "#@#" to true
            rest.startsWith("#?#") || rest.startsWith("#$") || rest.startsWith("#@") -> return ParsedFilter.Invalid(FilterProblem.ADVANCED)
            rest.startsWith("#%#") -> return ParsedFilter.Invalid(FilterProblem.SCRIPT)
            else -> return null
        }
        val sites = mutableListOf<String>()
        val not = mutableListOf<String>()
        for (part in text.substring(0, at).split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val site = site(part.removePrefix("~")) ?: return ParsedFilter.Invalid(FilterProblem.SITE)
            if (part.startsWith("~")) not += site else sites += site
        }
        var selector = rest.substring(mark.length).trim()
        if (selector.startsWith("+js") || selector.startsWith("^") || selector.startsWith("script:")) return ParsedFilter.Invalid(FilterProblem.SCRIPT)
        val unlock = SCROLL.find(selector)?.let { selector = it.groupValues[1].trim() } != null
        return when {
            PROCEDURAL.containsMatchIn(selector) -> ParsedFilter.Invalid(FilterProblem.ADVANCED)
            !balanced(selector) -> ParsedFilter.Invalid(FilterProblem.SELECTOR)
            !unlock && parts(selector).any { it.lowercase() in WHOLE_PAGE } -> ParsedFilter.Invalid(FilterProblem.TOO_BROAD)
            else -> ParsedFilter.Valid(FilterRule.Hide(sites, not, selector, exception, unlock))
        }
    }

    private fun request(text: String): ParsedFilter {
        val allow = text.startsWith("@@")
        val body = text.removePrefix("@@")
        if (!body.startsWith("||")) return ParsedFilter.Invalid(FilterProblem.SYNTAX)
        if ('$' in body) return ParsedFilter.Invalid(FilterProblem.OPTIONS)
        // Alan adı ve yol tek biçimde (küçük harf, yalnız ASCII) motora verilir.
        val end = body.drop(2).indexOfFirst { it == '/' || it == '^' }.let { if (it < 0) body.length else it + 2 }
        val host = site(body.substring(2, end)) ?: return ParsedFilter.Invalid(FilterProblem.SITE)
        if ('.' !in host) return ParsedFilter.Invalid(FilterProblem.SITE)
        val pattern = "||" + host + body.substring(end).lowercase().ifEmpty { "^" }
        if (!REQUEST.matches(pattern)) return ParsedFilter.Invalid(FilterProblem.SYNTAX)
        return ParsedFilter.Valid(FilterRule.Request(pattern, allow))
    }

    private fun site(text: String): String? {
        val ascii = runCatching { IDN.toASCII(text.trim().trimEnd('.')) }.getOrNull()?.lowercase() ?: return null
        return ascii.takeIf { it.length <= 253 && HOST.matches(it) }
    }

    /**
     * Seçici kendi içinde kapanıyor mu? Açık kalan bir tırnak ya da ayraç, ardından gelen filtreleri de bozar;
     * süslü ayraç ise stile başka kurallar sokar.
     */
    private fun balanced(selector: String): Boolean {
        if (selector.isEmpty() || selector.startsWith("@") || selector.any { it < ' ' }) return false
        val open = ArrayDeque<Char>()
        var quote: Char? = null
        var i = 0
        while (i < selector.length) {
            val c = selector[i]
            when {
                c == '\\' -> if (++i >= selector.length) return false
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '(' || c == '[' -> open.addLast(c)
                c == ')' -> if (open.removeLastOrNull() != '(') return false
                c == ']' -> if (open.removeLastOrNull() != '[') return false
                c == '{' || c == '}' || c == ';' -> return false
                c == '/' && selector.getOrNull(i + 1) == '*' -> return false
            }
            i++
        }
        return quote == null && open.isEmpty() && parts(selector).none { it.isEmpty() }
    }

    /** Virgülle ayrılmış seçiciler (ayraç ve tırnak içindeki virgüller sayılmaz). */
    private fun parts(selector: String): List<String> {
        val result = mutableListOf(StringBuilder())
        var depth = 0
        var quote: Char? = null
        for (c in selector) {
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '(' || c == '[' -> depth++
                c == ')' || c == ']' -> depth--
                c == ',' && depth == 0 -> { result += StringBuilder(); continue }
            }
            result.last().append(c)
        }
        return result.map { it.toString().trim() }
    }

    /** Seçilen bölüm için kaydedilecek satırlar. */
    fun linesFor(host: String, selector: String, unlock: Boolean): List<String> = buildList {
        add("$host##$selector")
        if (unlock) add("$host##:is(html, body):style(overflow: auto !important)")
    }

    /**
     * Açık filtreler yardımcı eklentinin beklediği biçimde (bkz. filters-background.js). [session] filtreleri yalnız
     * gizli sekmelerde geçerlidir.
     */
    fun compile(lines: List<String>, session: List<String> = emptyList()): JSONObject {
        val saved = lines.mapNotNull { (parse(it) as? ParsedFilter.Valid)?.rule }
        val private = session.mapNotNull { (parse(it) as? ParsedFilter.Valid)?.rule }
        val exceptions = saved.filterIsInstance<FilterRule.Hide>().filter { it.exception }.groupBy { it.selector }
        val hide = JSONArray()
        fun add(rule: FilterRule, isPrivate: Boolean) {
            if (rule !is FilterRule.Hide || rule.exception) return
            val against = exceptions[rule.selector].orEmpty()
            if (against.any { it.sites.isEmpty() }) return
            hide.put(
                JSONObject()
                    .put("sites", JSONArray(rule.sites))
                    .put("not", JSONArray(rule.not + against.flatMap { it.sites }))
                    .put("selector", rule.selector)
                    .put("unlock", rule.unlock)
                    .put("private", isPrivate),
            )
        }
        saved.forEach { add(it, false) }
        private.forEach { add(it, true) }
        val net = JSONArray()
        saved.filterIsInstance<FilterRule.Request>().forEach { net.put(JSONObject().put("pattern", it.pattern).put("allow", it.allow)) }
        return JSONObject().put("hide", hide).put("net", net)
    }
}
