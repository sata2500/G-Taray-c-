package com.gtarayici.browser.passwords

/** Chrome, Firefox, Bitwarden ve benzerlerinin parola dosyası (CSV). Saf, test edilebilir. */
object PasswordCsv {
    data class Entry(val origin: String, val username: String, val password: String)

    private val URL = setOf("url", "origin", "login_uri", "website", "web site", "hostname", "site", "adres")
    private val USER = setOf("username", "login_username", "user", "email", "login", "kullanıcı adı", "user name")
    private val PASSWORD = setOf("password", "login_password", "parola", "şifre")

    /** Tanınan satırlar; başlık satırı anlaşılmazsa null. */
    fun parse(text: String): List<Entry>? {
        val rows = rows(text.removePrefix("\uFEFF"))
        val header = rows.firstOrNull()?.map { it.trim().lowercase(java.util.Locale.ROOT) } ?: return null
        val url = header.indexOfFirst { it in URL }
        val user = header.indexOfFirst { it in USER }
        val password = header.indexOfFirst { it in PASSWORD }
        if (url < 0 || password < 0) return null
        return rows.drop(1).mapNotNull { row ->
            val address = row.getOrNull(url)?.trim().orEmpty()
            val secret = row.getOrNull(password).orEmpty()
            val origin = origin(address)
            if (origin == null || secret.isEmpty()) null else Entry(origin, row.getOrNull(user.coerceAtLeast(-1))?.trim().orEmpty(), secret)
        }
    }

    /** "https://giris.ornek.com/login" → köken; "android://imza@com.ornek/" → "android://com.ornek". */
    private fun origin(address: String): String? {
        if (address.startsWith("android://")) {
            return address.removePrefix("android://").substringAfterLast('@').trim('/').takeIf { it.isNotEmpty() }?.let { "android://$it" }
        }
        val full = if ("://" in address) address else "https://$address"
        return full.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && '.' in LoginMatching.hostOf(it) }?.let(LoginMatching::normalizeOrigin)
    }

    fun write(logins: List<SavedLogin>): String = buildString {
        append("name,url,username,password\r\n")
        logins.forEach { append(listOf(it.host, it.origin, it.username, it.password).joinToString(",", transform = ::quote)).append("\r\n") }
    }

    private fun quote(value: String) = if (value.any { it in ",\"\r\n" }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun rows(text: String): List<List<String>> {
        val separator = text.lineSequence().firstOrNull().orEmpty().let { if (it.count { c -> c == ';' } > it.count { c -> c == ',' }) ';' else ',' }
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() { row.add(cell.toString()); cell.clear() }
        fun endRow() { endCell(); if (row.any { it.isNotEmpty() }) rows.add(row); row = ArrayList() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                quoted -> cell.append(c)
                c == separator -> endCell()
                c == '\n' -> endRow()
                c != '\r' -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
