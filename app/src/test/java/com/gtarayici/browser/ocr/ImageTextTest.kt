package com.gtarayici.browser.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageTextTest {
    @Test
    fun wrappedLinesBecomeOneSentence() = assertEquals(
        "Bu uzun cümle iki satıra bölünmüş ve sonunda bitiyor.",
        ImageText.joinLines(listOf(listOf("Bu uzun cümle iki satıra", "bölünmüş ve sonunda bitiyor."))),
    )

    @Test
    fun hyphenatedWordIsJoined() = assertEquals("karşılaştırma yapıldı", ImageText.joinLines(listOf(listOf("karşılaş-", "tırma yapıldı"))))

    @Test
    fun listsAndBlocksStaySeparate() = assertEquals(
        "Malzemeler:\n• un\n• su\n\n2 kişilik",
        ImageText.joinLines(listOf(listOf("Malzemeler:", "• un", "• su"), listOf("2 kişilik"))),
    )

    @Test
    fun pageEscapesTextAndLeavesLanguageOpen() {
        val html = ImageText.html("a < b\nc\n\n<script>", "Yazı")
        assertTrue("<p>a &lt; b<br>c</p><p>&lt;script&gt;</p>" in html)
        assertFalse("lang=" in html)
    }
}
