package com.gtarayici.browser.reflex.scan

/** Uygulama dosyasının kodunda görülenler (saf bilgi; kod çalıştırılmaz). */
data class CodeFacts(
    /** [DeepRules.MARKERS] içinden kodda geçenler. */
    val markers: Set<String> = emptySet(),
    /** Koda gömülü, alan adı yerine çıplak IP'li adresler. */
    val addresses: List<String> = emptyList(),
    /** Dosyanın içine saklanmış başka uygulama ya da kod dosyaları. */
    val hidden: List<String> = emptyList(),
    /** Kodu gizleyen paketleyicinin adı. */
    val packer: String? = null,
    /** Herkesin elindeki deneme anahtarıyla imzalanmış. */
    val testKey: Boolean = false,
    /** İç dosyaları parolalı gibi gösterip inceleme araçlarını şaşırtıyor. */
    val tampered: Boolean = false,
)

/** Davranış bulgusu: zararlı uygulamaların bilinen çalışma biçimleri. */
enum class Behaviour(val weight: Int) {
    /** Erişilebilirlik + üstte pencere/SMS: banka ekranının üstüne sahte ekran koyan türün yapısı. */
    BANK_OVERLAY(60),
    /** Gelen SMS'i Telegram botuna ya da çıplak IP'ye gönderen "kargo, icra, e-Devlet" sahteleri. */
    SMS_FORWARD(60),
    /** İçinde başka bir uygulama taşıyıp onu kuruyor. */
    DROPPER(45),
    /** Asıl kodunu sonradan indirip çalıştırıyor. */
    LOADS_CODE(20),
    PACKED(25),
    TAMPERED(35),
    HIDES_ICON(25),
    RECORDS_SCREEN(15),
    RAW_ADDRESS(15),
    TELEGRAM_BOT(15),
    TEST_KEY(15),
    MINER(60),
    ROOT(10),
    LOCKS_PHONE(20),
}

data class DeepVerdict(val score: Int, val behaviours: List<Behaviour>) {
    /** Tek başına masum sayılabilecek özellikler birlikte zararlı yapısını oluşturuyor mu? */
    val malicious: Boolean get() = score >= 60
    val suspicious: Boolean get() = score >= 30
}

/**
 * Listede olmayan, yeni zararlıları yapısından tanıma kuralları (saf, test edilebilir). Kesin hüküm değildir: puan, izinlerin
 * ve koddaki izlerin birlikte ne anlama geldiğini söyler; kullanıcıya da böyle anlatılır.
 */
object DeepRules {
    /**
     * Koda bakılırken aranan yazılar. Her biri tek başına sıradan uygulamalarda da bulunabilir.
     * Ters yazılırlar: düz dursalar başka virüs tarayıcıları (ve bu tarama) aynı izleri G-Tarayıcı'nın kendisinde bulurdu.
     */
    val MARKERS = mapOf(
        "tob/gro.margelet.ipa" to "telegram",
        "//:pct+mutarts" to "miner", "//:lss+mutarts" to "miner",
        ";redaoLssalCxeD/metsys/kivladL" to "loader", ";redaoLssalCxeDyromeMnI/metsys/kivladL" to "memory-loader",
        "gnitteSdelbanEtnenopmoCtes" to "component",
        "yalpsiDlautriVetaerc" to "screen",
        "noitcAlabolGmrofrep" to "gestures", "erutseGhctapsid" to "gestures",
        ";egasseMsmS/ynohpelet/diordnaL" to "sms",
        "us/nibx/metsys/" to "root", "usrepus.erifniahc.ue" to "root",
        "woNkcol" to "lock", "drowssaPteser" to "lock",
        ";noisseS\$rellatsnIegakcaP/mp/tnetnoc/diordnaL" to "installer",
        "evihcra-egakcap.diordna.dnv/noitacilppa" to "installer",
    ).mapKeys { it.key.reversed() }

    /** Kitaplık adından tanınan paketleyiciler (APKiD'nin yayımladığı adlar). */
    private val PACKERS = mapOf(
        "libjiagu" to "Qihoo 360", "libsecexe" to "Bangcle", "libsecmain" to "Bangcle", "libdexhelper" to "Bangcle", "libbaiduprotect" to "Baidu",
        "libshella" to "Tencent Legu", "libshellx" to "Tencent Legu", "liblegudb" to "Tencent Legu", "libtup.so" to "Tencent", "libexec.so" to "ijiami",
        "libexecmain" to "ijiami", "libapkprotect" to "APKProtect", "libnqshield" to "NQ Shield", "libapssec" to "AppSealing", "libcovault" to "AppSealing",
    )

    fun packer(entry: String): String? = entry.substringAfterLast('/').lowercase(java.util.Locale.ROOT).let { name ->
        if (!name.endsWith(".so")) null else PACKERS.entries.firstOrNull { name.startsWith(it.key) }?.value
    }

    /** Alan adı olmayan, internete açık bir IP adresine giden bağlantı mı? Yerel ağ ve sürüm numaraları sayılmaz. */
    fun rawAddress(text: String): String? {
        val match = ADDRESS.find(text) ?: return null
        val parts = match.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
        if (parts.any { it > 255 } || parts[0] in setOf(0, 10, 127, 255) || parts[0] >= 224) return null
        if ((parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 169 && parts[1] == 254)) return null
        // Herkesin bildiği DNS sunucuları.
        if (match.groupValues[1] in setOf("8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "114.114.114.114")) return null
        return match.groupValues[1]
    }

    private val ADDRESS = Regex("(?:https?|wss?|tcp)://(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})(?![\\d.])")

    /** [known]: aynı imzayla telefonda zaten yüklü ya da mağazadan bilinen geliştirici; davranış puanı verilmez. */
    fun verdict(code: CodeFacts, permissions: Set<String>, powers: Set<String>, known: Boolean): DeepVerdict {
        if (known) return DeepVerdict(0, emptyList())
        val kinds = code.markers.mapNotNull { MARKERS[it] }.toSet()
        fun asks(vararg names: String) = names.any { "android.permission.$it" in permissions }
        val sms = asks("RECEIVE_SMS", "READ_SMS")
        val control = "android.permission.BIND_ACCESSIBILITY_SERVICE" in powers
        val overlay = asks("SYSTEM_ALERT_WINDOW")
        val installs = asks("REQUEST_INSTALL_PACKAGES")
        val found = buildList {
            if (control && (sms || overlay && ("gestures" in kinds || installs))) add(Behaviour.BANK_OVERLAY)
            if (sms && ("telegram" in kinds || code.addresses.isNotEmpty())) add(Behaviour.SMS_FORWARD)
            if (installs && code.hidden.isNotEmpty()) add(Behaviour.DROPPER)
            if ("memory-loader" in kinds || ("loader" in kinds && code.hidden.isNotEmpty())) add(Behaviour.LOADS_CODE)
            if (code.packer != null) add(Behaviour.PACKED)
            if (code.tampered) add(Behaviour.TAMPERED)
            if ("component" in kinds && (control || sms || installs) && (code.packer != null || code.hidden.isNotEmpty() || sms)) add(Behaviour.HIDES_ICON)
            if ("screen" in kinds && control) add(Behaviour.RECORDS_SCREEN)
            if (code.addresses.isNotEmpty() && Behaviour.SMS_FORWARD !in this) add(Behaviour.RAW_ADDRESS)
            if ("telegram" in kinds && Behaviour.SMS_FORWARD !in this) add(Behaviour.TELEGRAM_BOT)
            if (code.testKey) add(Behaviour.TEST_KEY)
            if ("miner" in kinds) add(Behaviour.MINER)
            if ("root" in kinds && (sms || control || installs)) add(Behaviour.ROOT)
            if ("lock" in kinds && "android.permission.BIND_DEVICE_ADMIN" in powers) add(Behaviour.LOCKS_PHONE)
        }
        return DeepVerdict(found.sumOf { it.weight }, found)
    }
}
