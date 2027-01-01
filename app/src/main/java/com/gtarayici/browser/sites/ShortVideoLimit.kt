package com.gtarayici.browser.sites

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Bir günün kısa video süresi (saf, test edilebilir). [extra]: o gün için "biraz daha" diye eklenen dakikalar. */
data class ShortVideoDay(val day: Long, val seconds: Int = 0, val extra: Int = 0) {
    fun on(today: Long) = if (today == day) this else ShortVideoDay(today)

    fun over(limitMinutes: Int) = limitMinutes > 0 && seconds >= (limitMinutes + extra) * 60

    /** Ekranda geçen bir saniye; süre dolduysa sayaç ilerlemez. */
    fun tick(limitMinutes: Int) = if (limitMinutes == 0 || over(limitMinutes)) this else copy(seconds = seconds + 1)

    /** Şu andan başlayarak [minutes] dakika daha. */
    fun more(limitMinutes: Int, minutes: Int) = copy(extra = maxOf(0, seconds / 60 - limitMinutes) + minutes)
}

/**
 * Shorts, Reels, TikTok gibi durmadan akan kısa videolar için isteğe bağlı günlük sınır. Yalnızca geçen süre (saniye) tutulur;
 * hangi sitede, hangi videoda geçtiği yazılmaz. Gece yarısı sıfırlanır.
 */
class ShortVideoLimit(context: Context, private val limit: StateFlow<Int>, private val today: () -> Long = { LocalDate.now().toEpochDay() }) {
    private val prefs = context.getSharedPreferences("gtarayici_short_video", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(ShortVideoDay(prefs.getLong("day", 0), prefs.getInt("seconds", 0), prefs.getInt("extra", 0)))

    /** Bugünkü süre doldu mu. */
    val over: Flow<Boolean> = combine(state, limit) { day, minutes -> day.on(today()).over(minutes) }.distinctUntilChanged()

    /** Kısa video akışı ekrandayken her saniye çağrılır. */
    fun tick() {
        val next = state.value.on(today()).tick(limit.value)
        if (next == state.value) return
        state.value = next
        if (next.seconds % SAVE_EVERY == 0 || next.over(limit.value)) save(next)
    }

    fun more() {
        val next = state.value.on(today()).more(limit.value, MORE)
        state.value = next
        save(next)
    }

    private fun save(day: ShortVideoDay) = prefs.edit {
        putLong("day", day.day)
        putInt("seconds", day.seconds)
        putInt("extra", day.extra)
    }

    companion object {
        /** "Biraz daha" düğmesinin eklediği dakika. */
        const val MORE = 5
        val CHOICES = listOf(0, 10, 20, 30, 45, 60)
        private const val SAVE_EVERY = 10
    }
}
