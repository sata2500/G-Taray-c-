package com.gtarayici.browser.security

/**
 * Hatalı parola denemelerinden sonraki bekleme. Telefonun saati değiştirilerek kısaltılamasın diye süre, telefon yeniden
 * başlatılmadığı sürece açılıştan beri geçen süreyle ([Clock.elapsed]) ölçülür. Yeniden başlatmada o sayaç sıfırlandığından
 * kalan süre baştan sayılır: bekleme uzayabilir ama kısalmaz.
 */
internal data class Lockout(val lengthMs: Long, val startedElapsed: Long, val bootCount: Int) {
    data class Clock(val elapsed: Long, val bootCount: Int)

    fun sameBoot(now: Clock): Boolean = now.bootCount == bootCount && now.elapsed >= startedElapsed

    /** Kalan süre (ms); telefon yeniden başlatıldıysa tamamı. */
    fun remaining(now: Clock): Long =
        if (sameBoot(now)) (lengthMs - (now.elapsed - startedElapsed)).coerceAtLeast(0) else lengthMs

    fun restartedAt(now: Clock) = copy(startedElapsed = now.elapsed, bootCount = now.bootCount)

    companion object {
        private const val FIRST_MS = 30_000L
        private const val MAX_MS = 60 * 60_000L

        /** [round]. beklemenin süresi: 30 sn'den başlar, her seferinde ikiye katlanır, en çok 1 saat. */
        fun length(round: Int): Long = (FIRST_MS shl round.coerceIn(0, 7)).coerceAtMost(MAX_MS)
    }
}
