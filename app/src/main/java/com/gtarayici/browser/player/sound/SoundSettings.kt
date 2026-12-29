package com.gtarayici.browser.player.sound

/** Konuşmayı öne çıkarma: müzik ve gürültü kısılır ya da tümüyle ayıklanır. */
enum class VoiceMode(
    /** Konuşma dışında kalan seslerin kalan oranı. */
    val rest: Float,
) { OFF(1f), SOFTEN(0.2f), ONLY(0f) }

enum class Equalizer { FLAT, SPEECH, BASS, TREBLE }

data class SoundSettings(
    val voice: VoiceMode = VoiceMode.OFF,
    /** Ses yüksekliği çarpanı (1–3); telefonun en yüksek sesinin üstü. */
    val boost: Float = 1f,
    /** Gece modu: kısık sahneler duyulur, gürültülü sahneler bağırmaz. */
    val night: Boolean = false,
    val equalizer: Equalizer = Equalizer.FLAT,
) {
    /** Sesin hiç değiştirilmediği durum. */
    val plain get() = voice == VoiceMode.OFF && boost == 1f && !night && equalizer == Equalizer.FLAT
}
