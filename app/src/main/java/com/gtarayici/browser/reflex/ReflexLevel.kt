package com.gtarayici.browser.reflex

/** Reflex'in genel durumu: açık koruma katmanlarının sayısından. */
enum class ReflexLevel {
    FULL,
    PARTIAL,
    LOW,
    ;

    companion object {
        fun of(layers: List<Boolean>): ReflexLevel {
            val on = layers.count { it }
            return when {
                on == layers.size -> FULL
                on * 2 >= layers.size -> PARTIAL
                else -> LOW
            }
        }
    }
}
