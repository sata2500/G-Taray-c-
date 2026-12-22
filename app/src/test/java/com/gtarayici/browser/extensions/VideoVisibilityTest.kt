package com.gtarayici.browser.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoVisibilityTest {
    private val audio = "https://site.example/ses.html"
    private val video = "https://site.example/video.html"

    @Test
    fun `arka plandaki video ondeki sesin bilgisini silmez`() {
        val state = VideoVisibility().with(audio, hidden = true).with(video, hidden = false)
        assertTrue(state.hidden(audio))
        assertFalse(state.hidden(video))
    }

    @Test
    fun `adres degisince ayni sitenin son bildirimi gecerli`() {
        val state = VideoVisibility().with("https://music.youtube.com/watch?v=1", hidden = true)
        assertTrue(state.hidden("https://music.youtube.com/watch?v=2"))
        assertFalse(state.hidden("https://www.youtube.com/watch?v=2"))
    }

    @Test
    fun `goruntu gelince yeniden gorunur`() {
        assertFalse(VideoVisibility().with(audio, hidden = true).with(audio, hidden = false).hidden(audio))
        assertFalse(VideoVisibility().hidden(audio))
    }
}
