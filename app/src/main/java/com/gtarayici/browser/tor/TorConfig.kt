package com.gtarayici.browser.tor

/** Tor ağına nasıl ulaşılacağı. */
enum class TorPath {
    /** Önce doğrudan; ağ engelliyorsa Snowflake köprüsü. */
    AUTO,

    /** Her zaman Snowflake köprüsü (gönüllülerin tarayıcıları üzerinden). */
    SNOWFLAKE,

    /** Kullanıcının kendi köprü satırları. */
    CUSTOM,
}

/** Tek bir bağlanma denemesi. */
sealed interface TorRoad {
    data object Direct : TorRoad
    data object Snowflake : TorRoad
    data class Bridges(val lines: List<String>) : TorRoad
}

/** Tor'un yapılandırması ve durum satırları; Android'e bağımlı değildir. */
object TorConfig {
    private val TRANSPORTS = setOf("obfs4", "webtunnel", "meek_lite", "snowflake")
    private val VANILLA = Regex("""^(\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:]+])(:\d{1,5})(\s+[0-9A-Fa-f]{40})?$""")
    private val ADDRESS = Regex("""^(\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:]+]):\d{1,5}$""")

    /** Tor Projesi'nin yayımladığı yerleşik Snowflake köprüsü (bridges.torproject.org/moat/circumvention/builtin). */
    const val SNOWFLAKE =
        "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 " +
            "fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://1098762253.rsc.cdn77.org/ " +
            "fronts=app.datapacket.com,cdn.kde.org,www.phpmyadmin.net " +
            "ice=stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478," +
            "stun:stun.telnyx.com:3478,stun:stun.hot-chilli.net:3478,stun:stun.fitauto.ru:3478,stun:stun.m-online.net:3478 " +
            "utls-imitate=hellorandomizedalpn"

    /** Kullanıcının yapıştırdığı metindeki geçerli köprü satırları ("Bridge" sözcüğüyle başlayanlar dahil). */
    fun bridges(text: String): List<String> = text.lines()
        .map { it.trim().replace(Regex("""\s+"""), " ").removePrefix("Bridge ").trim() }
        .filter { line ->
            val parts = line.split(' ')
            VANILLA.matches(line) || (parts[0] in TRANSPORTS && parts.size > 2 && ADDRESS.matches(parts[1]))
        }
        .distinct()

    /** Satırın kullandığı taşıma eklentisi; olağan köprüde null. */
    fun transport(line: String): String? = line.substringBefore(' ').takeIf { it in TRANSPORTS }

    /** Denenecek yollar, sırasıyla. VPN açıkken Tor VPN'in içinden doğrudan bağlanır; köprüye gerek kalmaz. */
    fun roads(path: TorPath, custom: String, overVpn: Boolean, lastGood: String?): List<TorRoad> = when {
        overVpn -> listOf(TorRoad.Direct)
        path == TorPath.SNOWFLAKE -> listOf(TorRoad.Snowflake)
        path == TorPath.CUSTOM -> bridges(custom).takeIf { it.isNotEmpty() }?.let { listOf(TorRoad.Bridges(it)) }.orEmpty()
        lastGood == TorRoad.Snowflake.toString() -> listOf(TorRoad.Snowflake, TorRoad.Direct)
        else -> listOf(TorRoad.Direct, TorRoad.Snowflake)
    }

    /** [ports]: çalışan taşıma eklentilerinin yerel kapıları. */
    fun torrc(bridges: List<String>, ports: Map<String, Int>, upstream: Int?): String = buildString {
        appendLine("SocksPort auto IsolateSOCKSAuth")
        // Varsayılan yapılandırma ayrıca bir HTTP kapısı açıyor; kullanılmıyor.
        appendLine("HTTPTunnelPort 0")
        appendLine("ClientOnly 1")
        appendLine("AvoidDiskWrites 1")
        appendLine("DormantCanceledByStartup 1")
        if (upstream != null) appendLine("Socks5Proxy 127.0.0.1:$upstream")
        if (bridges.isNotEmpty()) {
            appendLine("UseBridges 1")
            ports.forEach { (name, port) -> appendLine("ClientTransportPlugin $name socks5 127.0.0.1:$port") }
            bridges.forEach { appendLine("Bridge $it") }
        }
    }

    /** "… BOOTSTRAP PROGRESS=45 TAG=… SUMMARY=…" satırındaki yüzde. */
    fun progress(phase: String?): Int? = phase?.let { Regex("""PROGRESS=(\d+)""").find(it) }?.groupValues?.get(1)?.toIntOrNull()

    /** "127.0.0.1:9150" (tırnaklı, birden çok olabilir) yanıtındaki ilk kapı. */
    fun port(listeners: String?): Int? = listeners?.let { Regex("""127\.0\.0\.1:(\d+)""").find(it) }?.groupValues?.get(1)?.toIntOrNull()
}
