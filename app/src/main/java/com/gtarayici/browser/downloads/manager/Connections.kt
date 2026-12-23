package com.gtarayici.browser.downloads.manager

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import mozilla.components.concept.fetch.Response

/** Bir indirmenin bağlantı sorunlarının sayımı; tanılama kaydına adres içermeyen tek satır olarak yazılır. */
class TransferStats {
    /** Yarıda kopan, yanıt vermeyen (susan) ve ötekilerden çok yavaş kalan bağlantılar. */
    val cuts = AtomicInteger()
    val silent = AtomicInteger()
    val slow = AtomicInteger()
    /** Sunucunun geri çevirdiği istekler ve bu yüzden bağlantı sayısının indiği en küçük değer. */
    val refused = AtomicInteger()
    val fewest = AtomicInteger(Int.MAX_VALUE)

    val clean: Boolean get() = cuts.get() + silent.get() + slow.get() + refused.get() == 0

    fun summary(connections: Int, bytes: Long, millis: Long): String {
        val speed = bytes * 10 / 1_000 / millis.coerceAtLeast(1)
        val fewer = fewest.get().takeIf { it < connections }?.let { "→$it" }.orEmpty()
        return "${bytes / 1_000_000} MB, ${millis / 1000} sn, ${speed / 10}.${speed % 10} MB/sn · bağlantı $connections$fewer" +
            if (clean) "" else " · kopan ${cuts.get()}, susan ${silent.get()}, yavaş ${slow.get()}, geri çevrilen ${refused.get()}"
    }
}

/**
 * Aynı indirmede çalışan bağlantılar. Sunucu bu kadar bağlantıya izin vermiyorsa fazla olan işini ötekilere bırakıp
 * çekilir; indirme durmaz, yalnızca daha az bağlantıyla sürer. Son bağlantı çekilemez: o da ilerleyemiyorsa hata gerçektir.
 */
internal class Crew(size: Int, private val stats: TransferStats) {
    val lock = Any()
    private var active = size
    val alone: Boolean get() = synchronized(lock) { active <= 1 }

    /** [next] iş vermezse bağlantı işini bitirmiş sayılır. */
    fun <T : Any> take(next: () -> T?): T? = synchronized(lock) { next().also { if (it == null) active-- } }

    fun leave(giveBack: () -> Unit): Boolean = synchronized(lock) {
        if (active <= 1) return false
        active--
        stats.fewest.accumulateAndGet(active, ::minOf)
        giveBack()
        true
    }

    /** Çekilen bağlantı bir süre sonra yeniden denenir (sınır geçici olabilir). İş bittiyse false. */
    suspend fun rest(times: Int): Boolean {
        repeat((if (times <= 1) FIRST_REST_MS else REST_MS) / REST_STEP_MS) {
            if (synchronized(lock) { active == 0 }) return false
            delay(REST_STEP_MS.toLong())
        }
        return synchronized(lock) { (active > 0).also { if (it) active++ } }
    }

    companion object {
        private const val FIRST_REST_MS = 20_000
        private const val REST_MS = 60_000
        private const val REST_STEP_MS = 200

        /** Daha az bağlantıyla geçebilecek hata mı? (404 gibi kalıcı hatalar değil.) */
        fun mayBeLimit(error: Throwable): Boolean = when (error) {
            is SegmentedDownloader.HttpStatusException -> refusal(error.status)
            is SegmentedDownloader.RangeNotHonoredException, is PageInsteadOfFileException -> false
            else -> error is IOException
        }

        fun refusal(status: Int) = status == 403 || status == 408 || status == 429 || status >= 500
    }
}

/** Bağlantı bekçi tarafından bırakıldı. [received]: bu bağlantıdan veri gelmiş miydi? */
internal class DroppedException(val received: Boolean) : IOException("Bağlantı bırakıldı")

/** Açık tek bir bağlantı. Bırakıldıktan sonra gelen veri [write] ile yazılamaz. */
internal class Line(private val lock: Any, val droppable: Boolean) {
    private val opened = System.nanoTime()
    private val bytes = AtomicLong()
    @Volatile private var last = opened
    @Volatile private var first = 0L
    @Volatile private var response: Response? = null
    @Volatile private var dropped = false
    @Volatile internal var onDrop: () -> Unit = {}
    /** Son saniyelerin hızı (bayt/sn); bekçi günceller. */
    @Volatile internal var rate = 0.0
    private var seen = 0L

    val received: Long get() = bytes.get()
    /** İlk bayttan beri geçen süre (sunucunun sırasında beklenen süre hıza katılmaz). */
    val flowMs: Long get() = if (first == 0L) 0 else (System.nanoTime() - first) / 1_000_000
    val silentMs: Long get() = (System.nanoTime() - last) / 1_000_000

    fun attach(value: Response) {
        response = value
        if (dropped) throw IOException("Bağlantı bırakıldı")
    }

    /** [block] yazdığı bayt sayısını döndürür. */
    fun write(block: () -> Int): Int = synchronized(lock) {
        if (dropped) throw IOException("Bağlantı bırakıldı")
        block()
    }.also {
        bytes.addAndGet(it.toLong())
        last = System.nanoTime()
        if (first == 0L && it > 0) first = last
    }

    internal fun measure(seconds: Double) {
        val now = bytes.get()
        val speed = (now - seen) / seconds
        rate = if (seen == 0L) speed else rate * 0.6 + speed * 0.4
        seen = now
    }

    /** Döndükten sonra bu bağlantı dosyaya bir şey yazamaz; kapatma ağ işi olduğundan arka planda yapılır. */
    internal fun abandon() {
        synchronized(lock) { dropped = true }
        Dispatchers.IO.dispatch(EmptyCoroutineContext) { runCatching { response?.close() } }
    }
}

/**
 * Açık bağlantıları her saniye denetler: ötekiler ilerlerken susan ya da onlardan çok yavaş kalan bağlantı bırakılır ve
 * iş kaldığı bayttan yeni bir bağlantıyla sürer. Böylece tek kötü bağlantı bütün indirmeyi bekletmez.
 */
internal class ConnectionWatch(
    private val stats: TransferStats,
    /** Kullanılabilecek bağlantı sayısı; açık olan bundan azsa ötekiler yavaş kalanı bekliyor demektir. */
    private val workers: Int,
    private val silentMs: Long = SILENT_MS,
    private val tickMs: Long = 500,
) {
    private val lines: MutableSet<Line> = ConcurrentHashMap.newKeySet()
    /** Biten bağlantıların ortalama hızları (son birkaçı). */
    private val finished = java.util.concurrent.ConcurrentLinkedDeque<Double>()

    suspend fun run() {
        while (true) {
            delay(tickMs)
            check()
        }
    }

    private fun check() {
        lines.forEach { it.measure(tickMs / 1_000.0) }
        // Boşta bağlantı varken indirmenin süresini yavaş kalan belirler; o zaman daha erken davranılır.
        val waiting = lines.size < minOf(workers, stats.fewest.get())
        val factor = if (waiting) WAITING_SLOW_FACTOR else SLOW_FACTOR
        val patience = if (waiting) silentMs / 5 else silentMs / 3
        lines.filter { it.droppable }.forEach { line ->
            val others = lines.filter { it !== line && it.rate > 0 && it.silentMs < 3_000 }.map { it.rate }
            val known = (others + finished).sorted()
            val typical = if (known.size >= 2) known[known.size / 2] else null
            val counter = when {
                line.silentMs > silentMs && (others.isNotEmpty() || lines.size == 1 && typical != null) -> stats.silent
                line.received > 0 && line.flowMs > patience && typical != null && line.rate * factor < typical -> stats.slow
                else -> null
            }
            if (counter != null) {
                counter.incrementAndGet()
                line.onDrop()
            }
        }
    }

    /**
     * [block] engelleyen ağ işidir ve ayrı bir iş parçacığında yürür: motor bekleyen bir okumayı yarıda kesemediğinden
     * bırakılan bağlantı beklenmez, sonucu yok sayılır.
     */
    suspend fun <T> connect(lock: Any, droppable: Boolean, block: (Line) -> T): T {
        val line = Line(lock, droppable)
        try {
            return suspendCancellableCoroutine { continuation ->
                val settled = AtomicBoolean()
                line.onDrop = {
                    if (settled.compareAndSet(false, true)) {
                        line.abandon()
                        continuation.resumeWithException(DroppedException(line.received > 0))
                    }
                }
                continuation.invokeOnCancellation {
                    settled.set(true)
                    line.abandon()
                }
                lines += line
                Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                    val result = runCatching { block(line) }
                    if (settled.compareAndSet(false, true)) continuation.resumeWith(result)
                }
            }
        } finally {
            lines -= line
            if (line.received > MIN_SAMPLE) {
                finished.addLast(line.received * 1_000.0 / line.flowMs.coerceAtLeast(1))
                while (finished.size > 8) finished.pollFirst()
            }
        }
    }

    companion object {
        const val SILENT_MS = 10_000L
        /** Bir parça en çok bu kadar kez bırakılır; ötesinde bağlantının kendi zaman aşımı geçerlidir. */
        const val MAX_DROPS = 4
        private const val SLOW_FACTOR = 3
        private const val WAITING_SLOW_FACTOR = 2
        private const val MIN_SAMPLE = 64 * 1024
    }
}
