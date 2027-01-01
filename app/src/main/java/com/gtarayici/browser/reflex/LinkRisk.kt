package com.gtarayici.browser.reflex

import com.gtarayici.browser.downloads.manager.RequestContext
import java.net.IDN
import java.text.Normalizer

/**
 * Adresin kendisine bakarak sahte siteleri tanır. Hiçbir adres telefondan dışarı gönderilmez.
 *
 * Kurallar bilerek dardır: yanlış alarm, uyarıların okunmadan geçilmesine yol açar. Yalnızca dürüst bir sitenin
 * kullanmayacağı yöntemler aranır.
 */
data class LinkRisk(val reason: Reason, /** Taklit edilen site. */ val brand: String? = null) {
    enum class Reason {
        /** https://banka.com@baska.site: "@" öncesi adres gibi görünür ama açılan site sonrasıdır. */
        HIDDEN_ADDRESS,

        /** Bir sözcükte Latin harfleriyle Kiril/Yunan harfleri karışık. */
        MIXED_LETTERS,

        /** goog1e.com, раypal.com: bilinen bir sitenin benzer harflerle yazılmışı. */
        LOOKALIKE,

        /** turkiye.gov.tr.giris.xyz: bilinen adres başka bir sitenin alt alanı olarak kullanılmış. */
        BORROWED_NAME,

        /** Oltalama ya da zararlı yazılım yaydığı bildirilmiş site (bkz. DangerList). */
        LISTED,
    }

    companion object {
        /** Taklit edilmesi yaygın siteler (kayıtlı alan adları). */
        internal val BRANDS = listOf(
            "google.com", "youtube.com", "facebook.com", "instagram.com", "whatsapp.com", "twitter.com", "tiktok.com",
            "telegram.org", "netflix.com", "spotify.com", "paypal.com", "amazon.com", "apple.com", "icloud.com",
            "microsoft.com", "github.com", "binance.com", "coinbase.com", "steampowered.com", "steamcommunity.com",
            "roblox.com", "discord.com", "linkedin.com",
        )

        /** Türkiye'deki siteler: adın Türkçe harflerle yazılmışı (işbank, türkiye) sahte sayılmaz. */
        internal val TURKISH_BRANDS = listOf(
            "turkiye.gov.tr", "gib.gov.tr", "ptt.gov.tr", "trendyol.com", "hepsiburada.com", "sahibinden.com",
            "yemeksepeti.com", "garantibbva.com.tr", "isbank.com.tr", "akbank.com", "yapikredi.com.tr",
            "ziraatbank.com.tr", "halkbank.com.tr", "vakifbank.com.tr", "denizbank.com", "enpara.com", "papara.com",
            "turkcell.com.tr", "vodafone.com.tr", "turktelekom.com.tr",
        )

        /** Asıl adresi kendi alan adının önüne ekleyen dürüst ara sunucular (kurum ağları, üniversite kütüphaneleri). */
        private val PROXY_SUFFIXES = listOf(".mcas.ms", ".translate.goog", ".cdn.ampproject.org")
        private val ACADEMIC = Regex("""\.(edu|ac)(\.[a-z]{2})?$""")

        fun of(url: String): LinkRisk? {
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
            val authority = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
            val user = authority.substringBeforeLast('@', "").substringBefore(':')
            val raw = authority.substringAfterLast('@').substringBefore(':').lowercase().trimEnd('.')
            if (raw.isEmpty() || raw.startsWith("[")) return null
            if ('.' in user) return LinkRisk(Reason.HIDDEN_ADDRESS)

            val host = raw.split('.').joinToString(".") { label -> runCatching { IDN.toUnicode(label) }.getOrDefault(label) }
            val site = RequestContext.siteOf(host)
            val name = site.substringBefore('.')

            val latin = plainTurkish(name)
            (BRANDS + TURKISH_BRANDS).forEach { brand ->
                val brandName = brand.substringBefore('.')
                if (name != brandName && !(brand in TURKISH_BRANDS && latin == brandName) && brandName.length >= 5 && skeleton(name) == skeleton(brandName)) {
                    return LinkRisk(Reason.LOOKALIKE, brand)
                }
            }
            if (host.split('.').any(::mixedLetters)) return LinkRisk(Reason.MIXED_LETTERS)

            if (PROXY_SUFFIXES.none(host::endsWith) && !ACADEMIC.containsMatchIn(host)) {
                val before = "." + host.removeSuffix(site)
                (BRANDS + TURKISH_BRANDS).forEach { brand ->
                    if (site == brand) return null
                    val dashed = brand.replace('.', '-')
                    if (".$brand." in before || Regex("(^|-)" + Regex.escape(dashed) + "(-|$)").containsMatchIn(name)) {
                        return LinkRisk(Reason.BORROWED_NAME, brand)
                    }
                }
            }
            return null
        }

        /** Aynı sözcükte Latin harfleriyle başka bir alfabenin Latin'e benzeyen harfleri birlikte mi? */
        internal fun mixedLetters(label: String): Boolean {
            var latin = false
            var similar = false
            label.codePoints().forEach { cp ->
                when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.LATIN -> latin = true
                    Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK, Character.UnicodeScript.ARMENIAN,
                    Character.UnicodeScript.CHEROKEE,
                    -> similar = true
                    else -> Unit
                }
            }
            return latin && similar
        }

        private fun plainTurkish(text: String): String = text.map { TURKISH[it] ?: it }.joinToString("")
        private val TURKISH = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u')

        /** Göze aynı görünen yazılışları tek biçime indirger. */
        internal fun skeleton(text: String): String {
            val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            val mapped = buildString { plain.forEach { append(CONFUSABLE[it] ?: it) } }
            return mapped.replace("rn", "m").replace("vv", "w")
        }

        private val CONFUSABLE: Map<Char, Char> = mapOf(
            '0' to 'o', '1' to 'l', '5' to 's', '3' to 'e', 'i' to 'l', 'ı' to 'l', '|' to 'l',
            // Kiril
            'а' to 'a', 'в' to 'b', 'е' to 'e', 'к' to 'k', 'м' to 'm', 'н' to 'h', 'о' to 'o', 'р' to 'p', 'с' to 'c',
            'т' to 't', 'у' to 'y', 'х' to 'x', 'ѕ' to 's', 'і' to 'l', 'ј' to 'j', 'ԁ' to 'd', 'ԛ' to 'q', 'ԝ' to 'w',
            'һ' to 'h', 'ӏ' to 'l', 'г' to 'r', 'п' to 'n',
            // Yunan
            'α' to 'a', 'β' to 'b', 'ε' to 'e', 'ι' to 'l', 'κ' to 'k', 'ν' to 'v', 'ο' to 'o', 'ρ' to 'p', 'τ' to 't',
            'υ' to 'u', 'χ' to 'x', 'γ' to 'y',
        )
    }
}

/** İndirilecek dosyanın telefona ya da bilgisayara zarar verebilecek türden olup olmadığı. */
data class FileRisk(val kind: Kind, val severe: Boolean) {
    enum class Kind {
        /** Android uygulaması (APK). */
        APP,

        /** "fatura.pdf.apk" gibi belge süsü verilmiş program. */
        DISGUISED,

        /** Şifresiz bağlantıdan ya da çıplak IP adresinden gelen uygulama. */
        UNSAFE_SOURCE,

        /** Zararlı yazılım yaydığı bildirilmiş siteden gelen dosya. */
        LISTED_SOURCE,

        /** Bilgisayarda çalışan program. */
        PROGRAM,
    }

    companion object {
        private val APPS = setOf("apk", "apks", "xapk", "apkm")
        private val PROGRAMS = setOf("exe", "msi", "scr", "bat", "cmd", "ps1", "vbs", "wsf", "hta", "jar", "lnk", "pif")
        private val HARMLESS_LOOKING = setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "jpg", "jpeg", "png", "gif", "webp", "mp4", "mkv", "mp3", "zip", "rar",
        )
        private const val APK_MIME = "application/vnd.android.package-archive"

        /** [listed]: dosyanın geldiği site zararlı siteler listesindeyse dosyanın türüne bakılmaz. */
        fun of(fileName: String, mime: String?, url: String, listed: Boolean = false): FileRisk? {
            if (listed) return FileRisk(Kind.LISTED_SOURCE, true)
            val parts = fileName.trim().lowercase().split('.').map(String::trim)
            val ext = parts.last().takeIf { parts.size > 1 }.orEmpty()
            val before = parts.getOrNull(parts.size - 2).orEmpty()
            val app = ext in APPS
            val program = ext in PROGRAMS
            val apkMime = mime?.substringBefore(';')?.trim().equals(APK_MIME, ignoreCase = true)
            return when {
                (app || program) && parts.size > 2 && before in HARMLESS_LOOKING -> FileRisk(Kind.DISGUISED, true)
                apkMime && ext in HARMLESS_LOOKING -> FileRisk(Kind.DISGUISED, true)
                app || apkMime -> if (unsafeSource(url)) FileRisk(Kind.UNSAFE_SOURCE, true) else FileRisk(Kind.APP, false)
                program -> FileRisk(Kind.PROGRAM, false)
                else -> null
            }
        }

        private fun unsafeSource(url: String): Boolean {
            if (url.startsWith("http://", ignoreCase = true)) return true
            if (!url.startsWith("https://", ignoreCase = true)) return false
            val host = com.gtarayici.browser.search.LocalHosts.hostOf(url)
            return host.startsWith("[") || (host.isNotEmpty() && host.all { it.isDigit() || it == '.' }) || LinkRisk.of(url) != null
        }
    }
}
