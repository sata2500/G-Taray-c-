package com.gtarayici.browser.thumbnails

import android.graphics.Bitmap
import android.util.LruCache
import androidx.core.graphics.scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.thumbnails.storage.ThumbnailStorage
import mozilla.components.concept.base.images.ImageLoadRequest
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

/**
 * Sekme önizlemelerini küçültülmüş hâlde bellekte tutar; bellekte yoksa diskten yükler.
 * Her yeni ekran görüntüsünde [version] artar, böylece sekme ekranı kendini yeniler.
 */
class TabThumbnails(private val storage: ThumbnailStorage, private val scope: CoroutineScope) {
    // Bayt sınırı: sekme sayısı arttıkça ızgara kaydırılırken önizlemeler sürekli diskten yeniden okunmasın
    // (eskiden 30 adetle sınırlıydı; 32 sekmede ızgara takılıyordu).
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _stamps = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Sekme başına önizleme sürümü: yalnız önizlemesi değişen kart yeniden yüklenir. */
    val stamps: StateFlow<Map<String, Int>> = _stamps.asStateFlow()

    /**
     * Tema değişince eski temadaki önizlemeler silinir; kartlar sitenin simgesini gösterir, sekme açılınca yeni
     * önizleme alınır.
     */
    fun clearAll(tabs: List<Pair<String, Boolean>>) {
        cache.evictAll()
        tabs.forEach { (id, private) -> storage.deleteThumbnail(id, private) }
        _stamps.value = tabs.associate { (id, _) -> id to (_stamps.value[id] ?: 0) + 1 }
        _version.value++
    }

    fun cached(tabId: String): Bitmap? = cache.get(tabId)

    suspend fun load(tabId: String, private: Boolean): Bitmap? {
        cache.get(tabId)?.let { return it }
        // Diskten okuma ve küçültme ana iş parçacığında yapılmaz (sekme ızgarası kaydırılırken takılma olmasın).
        return withContext(Dispatchers.Default) {
            val bitmap = storage.loadThumbnail(ImageLoadRequest(tabId, TARGET_WIDTH, private)).await() ?: return@withContext null
            downscale(bitmap).also { cache.put(tabId, it) }
        }
    }

    /** Sekmeler ekranı açık mı. Kapalıyken önizlemeler yalnızca diske yazılır; bellekte en yenisi kalır. */
    @Volatile var showing = false

    private fun put(tabId: String, bitmap: Bitmap) {
        scope.launch(Dispatchers.Default) {
            cache.put(tabId, downscale(bitmap))
            // Her açılan sayfa 2 MB ekliyordu; çok sekmede ana süreç onlarca MB büyüyordu.
            if (!showing) cache.trimToSize(KEPT_WHILE_BROWSING * CARD_BYTES)
            _stamps.value = _stamps.value + (tabId to (_stamps.value[tabId] ?: 0) + 1)
            _version.value++
        }
    }

    /** Sekmeler ekranı kapanınca yalnızca son bakılan kartlar bellekte kalır; ötekiler gerekince diskten okunur. */
    fun trim(leaving: Boolean = false) {
        val before = cache.size()
        cache.trimToSize((if (leaving) KEPT_WHEN_LEAVING else KEPT_WHEN_CLOSED) * CARD_BYTES)
        if (before - cache.size() < WORTH_COLLECTING) return
        // Resimlerin belleği ancak çöp toplanınca sisteme döner; gezinirken bu dakikalarca sürebiliyordu. Kapanış
        // canlandırması bitince, arka planda bir kez istenir.
        scope.launch(Dispatchers.Default) {
            delay(COLLECT_DELAY_MS)
            if (!showing) Runtime.getRuntime().gc()
        }
    }

    private fun remove(tabId: String) {
        cache.remove(tabId)
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        if (bitmap.width <= TARGET_WIDTH) return bitmap
        val height = (bitmap.height * TARGET_WIDTH.toFloat() / bitmap.width).toInt().coerceAtLeast(1)
        return bitmap.scale(TARGET_WIDTH, height)
    }

    /** Mozilla'nın ThumbnailsMiddleware'inden ÖNCE çalışmalıdır; o eylemi tüketir. */
    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(
            store: Store<BrowserState, BrowserAction>,
            next: (BrowserAction) -> Unit,
            action: BrowserAction,
        ) {
            when (action) {
                is ContentAction.UpdateThumbnailAction -> put(action.sessionId, action.thumbnail)
                is TabListAction.RemoveTabAction -> remove(action.tabId)
                is TabListAction.RemoveTabsAction -> action.tabIds.forEach(::remove)
                is TabListAction.RemoveAllTabsAction -> cache.evictAll()
                else -> Unit
            }
            next(action)
        }
    }

    internal companion object {
        private val MAX_BYTES = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(96L * 1024 * 1024).toInt()
        const val TARGET_WIDTH = 480

        /** 20:9 ekranda bir kart: 480 × 1067 × 4 bayt. */
        private const val CARD_BYTES = 2_100_000
        private const val KEPT_WHEN_CLOSED = 2
        private const val KEPT_WHEN_LEAVING = 1
        private const val KEPT_WHILE_BROWSING = 1
        private const val WORTH_COLLECTING = 8 * 1024 * 1024
        private const val COLLECT_DELAY_MS = 1_500L
    }
}
