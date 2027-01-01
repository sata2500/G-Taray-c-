package com.gtarayici.browser.library

import com.gtarayici.browser.viewer.FileKind
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Kitaplık listesinin dosyası. Okunamayan tek bir kayıt ötekileri götürmez; bozuk dosyanın üstüne yazılmadan kopyası saklanır. */
internal object LibraryIndex {
    fun load(file: File): List<Book> {
        if (!file.exists()) return emptyList()
        return runCatching { decode(file.readText()) }.getOrElse {
            runCatching { file.copyTo(File(file.parentFile, "${file.name}.bozuk"), overwrite = true) }
            emptyList()
        }
    }

    fun save(file: File, books: List<Book>) {
        // Yarıda kesilen yazma listeyi bozmasın: önce geçici dosyaya, sonra yerine.
        val part = File(file.parentFile, "${file.name}.tmp")
        part.writeText(encode(books))
        part.renameTo(file)
    }

    fun encode(books: List<Book>): String = JSONArray().apply {
        books.forEach {
            put(
                JSONObject().put("id", it.id).put("uri", it.uri).put("file", it.fileName).put("mime", it.mime ?: "")
                    .put("title", it.title).put("author", it.author ?: "").put("kind", it.kind.name).put("pages", it.pages)
                    .put("added", it.added).put("opened", it.opened),
            )
        }
    }.toString()

    fun decode(text: String): List<Book> {
        val array = JSONArray(text)
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                Book(
                    id = o.getString("id"),
                    uri = o.getString("uri"),
                    fileName = o.getString("file"),
                    mime = o.optString("mime").ifEmpty { null },
                    title = o.getString("title"),
                    author = o.optString("author").ifEmpty { null },
                    kind = runCatching { FileKind.valueOf(o.getString("kind")) }.getOrDefault(FileKind.OTHER),
                    pages = o.optInt("pages"),
                    added = o.optLong("added"),
                    opened = o.optLong("opened"),
                )
            }.getOrNull()
        }
    }
}
