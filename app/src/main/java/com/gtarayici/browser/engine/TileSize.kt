package com.gtarayici.browser.engine

/** WebRender'ın sayfayı böldüğü karoların boyu (piksel). */
data class TileSize(val width: Int, val height: Int) {
    companion object {
        private const val STEP = 64
        private const val DEFAULT_WIDTH = 1024
        private const val HEIGHT = 384

        /**
         * Dik tutulan ekranın genişliğini en az israfla kaplayan karo. Geniş ekranda (tablet) sütun sayısı aynı kalır,
         * yalnızca sütunlar daralır; karo motorun varsayılan genişliğinin iki katını hiçbir zaman geçmez.
         */
        fun forScreen(widthPx: Int, heightPx: Int): TileSize {
            val side = minOf(widthPx, heightPx).coerceAtLeast(1)
            val columns = (side / (DEFAULT_WIDTH + DEFAULT_WIDTH / 2) + 1)
            val width = (side + columns - 1) / columns
            return TileSize((width + STEP - 1) / STEP * STEP, HEIGHT)
        }
    }
}
