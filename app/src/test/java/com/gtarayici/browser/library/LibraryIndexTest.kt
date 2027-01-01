package com.gtarayici.browser.library

import com.gtarayici.browser.viewer.FileKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryIndexTest {
    @get:Rule val folder = TemporaryFolder()

    private val books = listOf(
        Book("1", "content://a/1", "kitap.epub", "application/epub+zip", "Kürk Mantolu Madonna", "Sabahattin Ali", FileKind.EPUB, 12, 100, 200),
        Book("2", "content://a/2", "uzun.pdf", null, "uzun", null, FileKind.PDF, 300, 50, 0),
    )
    private val file get() = File(folder.root, "index.json")

    @Test
    fun `yazilan liste aynen okunur`() {
        LibraryIndex.save(file, books)
        assertEquals(books, LibraryIndex.load(file))
        assertEquals(listOf("index.json"), folder.root.list()?.toList())
    }

    @Test
    fun `bozuk tek kayit otekileri goturmez`() {
        file.writeText(LibraryIndex.encode(books).replaceFirst("\"id\":\"1\"", "\"kimlik\":\"1\""))
        assertEquals(books.drop(1), LibraryIndex.load(file))
    }

    @Test
    fun `okunamayan dosyanin kopyasi saklanir`() {
        file.writeText("[{\"id\":")
        assertEquals(emptyList<Book>(), LibraryIndex.load(file))
        assertTrue(File(folder.root, "index.json.bozuk").exists())
    }

    @Test
    fun `yeni surumun bilinmeyen turu bile kitabi dusurmez`() {
        assertEquals(FileKind.OTHER, LibraryIndex.decode(LibraryIndex.encode(books).replace("\"EPUB\"", "\"YENI_TUR\"")).first().kind)
    }
}
