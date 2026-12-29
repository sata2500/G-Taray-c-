package com.gtarayici.browser.reflex

/** Parmak izi koruması nerede açık. */
enum class FingerprintGuard { OFF, PRIVATE, ALWAYS }

/** Korumaların seçilebilen hazır düzeyleri; altı temel koruma hepsinde açıktır. */
enum class ReflexPreset(val fingerprint: FingerprintGuard, val localNetwork: Boolean, val shortReferrer: Boolean) {
    /** Siteler bozulmadan: parmak izi koruması yalnız gizli sekmelerde. */
    BALANCED(FingerprintGuard.PRIVATE, false, false),

    /** Yerel ağ ve yönlendiren bilgisi de korunur; çoğu site etkilenmez. */
    STRONG(FingerprintGuard.PRIVATE, true, true),

    /** Parmak izi koruması her yerde; bazı siteler farklı görünebilir ya da daha sık doğrulama ister. */
    MAXIMUM(FingerprintGuard.ALWAYS, true, true),
    ;

    companion object {
        /** Ayarların karşılık geldiği düzey; hiçbirine uymuyorsa (kullanıcı tek tek değiştirdiyse) null. */
        fun of(basics: Boolean, fingerprint: FingerprintGuard, localNetwork: Boolean, shortReferrer: Boolean): ReflexPreset? =
            entries.firstOrNull { basics && it.fingerprint == fingerprint && it.localNetwork == localNetwork && it.shortReferrer == shortReferrer }
    }
}
