package com.gtarayici.browser.reflex.scan

/** Zararlının türü: kullanıcıya ne yaptığı bununla anlatılır. */
enum class ThreatKind { SPYWARE, STALKER, BANKER, RANSOM, DROPPER, ADWARE, EXPLOIT, MINER, TROJAN, TEST, OTHER }

/** Antivirüs adlarından ("Andr.Trojan.Hiddad", "Win.Ransomware") türün çıkarılması (saf, test edilebilir). */
object ThreatNames {
    fun kind(name: String): ThreatKind {
        val plain = name.lowercase(java.util.Locale.ROOT)
        fun has(vararg words: String) = words.any { it in plain }
        return when {
            plain.startsWith("test.") -> ThreatKind.TEST
            has("stalkerware") -> ThreatKind.STALKER
            has("ransom", "locker", "koler") -> ThreatKind.RANSOM
            has("bank", "anubis", "cerberus", "hydra", "flubot", "sharkbot", "marcher", "svpeng", "zeus", "zbot", "emotet", "qakbot") -> ThreatKind.BANKER
            has("spy", "rat.", "keylog", "stealer", "infostealer") -> ThreatKind.SPYWARE
            has("miner") -> ThreatKind.MINER
            has("adware", "hiddad", "airpush", "pua") -> ThreatKind.ADWARE
            has("dropper", "downloader") -> ThreatKind.DROPPER
            has("exploit") -> ThreatKind.EXPLOIT
            has("trojan", "worm", "virus", "backdoor") -> ThreatKind.TROJAN
            else -> ThreatKind.OTHER
        }
    }

    /** Telefonda çalışmayan, bilgisayar zararlısı mı? */
    fun forComputer(name: String): Boolean = listOf("Win.", "Osx.", "Unix.", "Doc.", "Xls.").any(name::startsWith)
}
