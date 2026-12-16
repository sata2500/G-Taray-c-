package com.gtarayici.browser.sync

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Eşitleme anahtarı: 120 bit rastgele değer ve 20 bitlik yazım denetimi, 28 karakter (Crockford base32, 4'lü gruplar:
 * "ABCD-EFGH-…"). Bütün cihazlar aynı anahtarı kullanır; sunucu anahtarı hiç görmez. Anahtardan HKDF-SHA256 ile
 * dört ayrı değer türetilir: sunucudaki hesap kimliği, sunucuya kendini tanıtan jeton, kayıtları şifreleyen anahtar
 * ve kayıt kimliklerini üreten anahtar. Yanlış yazılmış bir anahtar denetim karakterleri sayesinde reddedilir;
 * böylece yazım hatası yanlışlıkla yeni, boş bir hesap açmaz.
 */
class SyncKey private constructor(private val bytes: ByteArray) {
    /** Gösterilecek biçim: "ABCD-EFGH-JKMN-PQRS-TVWX-YZ01-2345". */
    val text: String = (encode(bytes) + checksum(bytes)).chunked(4).joinToString("-")

    fun derive(): SyncKeys {
        val prk = hmac(SALT, bytes)
        fun expand(info: String) = hmac(prk, info.toByteArray() + byteArrayOf(1))
        return SyncKeys(
            account = hex(expand("account").copyOf(16)),
            token = hex(expand("auth")),
            encryption = expand("encryption"),
            ids = expand("ids"),
        )
    }

    override fun equals(other: Any?) = other is SyncKey && other.bytes.contentEquals(bytes)

    override fun hashCode() = bytes.contentHashCode()

    override fun toString() = "SyncKey(***)"

    companion object {
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val KEY_BYTES = 15
        private const val KEY_CHARS = 24
        private const val CHECK_CHARS = 4
        private val SALT = "g-tarayici-sync-v1".toByteArray()

        fun generate(random: SecureRandom = SecureRandom()): SyncKey = SyncKey(ByteArray(KEY_BYTES).also(random::nextBytes))

        /** Elle yazılmış ya da QR'dan okunmuş anahtar. Boşluk, tire ve küçük harf önemsizdir; I/L→1, O→0 sayılır. */
        fun parse(input: String): SyncKey? {
            val clean = input.uppercase().filter { !it.isWhitespace() && it != '-' }
                .map { when (it) { 'I', 'L' -> '1'; 'O' -> '0'; else -> it } }
                .joinToString("")
            if (clean.length != KEY_CHARS + CHECK_CHARS || clean.any { it !in ALPHABET }) return null
            val bytes = decode(clean.substring(0, KEY_CHARS)) ?: return null
            return if (checksum(bytes) == clean.substring(KEY_CHARS)) SyncKey(bytes) else null
        }

        private fun encode(bytes: ByteArray): String {
            val out = StringBuilder()
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bits += 8
                while (bits >= 5) {
                    out.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                    bits -= 5
                }
            }
            if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
            return out.toString()
        }

        private fun decode(text: String): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (c in text) {
                val v = ALPHABET.indexOf(c).takeIf { it >= 0 } ?: return null
                buffer = (buffer shl 5) or v
                bits += 5
                if (bits >= 8) {
                    out.write((buffer shr (bits - 8)) and 0xFF)
                    bits -= 8
                }
            }
            return out.toByteArray().takeIf { it.size == KEY_BYTES }
        }

        private fun checksum(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val v = ((digest[0].toInt() and 0xFF) shl 12) or ((digest[1].toInt() and 0xFF) shl 4) or ((digest[2].toInt() and 0xFF) shr 4)
            return (0 until CHECK_CHARS).map { ALPHABET[(v shr (5 * (CHECK_CHARS - 1 - it))) and 31] }.joinToString("")
        }

        internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

        internal fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}

/** Anahtardan türetilen değerler. [account] ve [token] sunucuya gider; diğer ikisi cihazdan çıkmaz. */
class SyncKeys(val account: String, val token: String, val encryption: ByteArray, val ids: ByteArray)

/**
 * Başka cihaza QR ile aktarılan bağlantı: sunucu adresi ve anahtar. Biçim: "gtarayici-sync:?u=<adres>&k=<anahtar>".
 */
data class SyncLink(val server: String, val key: SyncKey) {
    fun encode(): String = "$SCHEME?u=${URLEncoder.encode(server, "UTF-8")}&k=${key.text}"

    companion object {
        private const val SCHEME = "gtarayici-sync:"

        fun parse(text: String): SyncLink? {
            val trimmed = text.trim()
            if (!trimmed.startsWith(SCHEME)) return null
            val params = trimmed.removePrefix(SCHEME).removePrefix("?").split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to runCatching { URLDecoder.decode(part.substring(i + 1), "UTF-8") }.getOrNull()
            }.toMap()
            val server = normalizeServer(params["u"].orEmpty()) ?: return null
            val key = SyncKey.parse(params["k"].orEmpty()) ?: return null
            return SyncLink(server, key)
        }

        /** Sunucu adresi: yalnızca https; sondaki "/" atılır, şema yazılmamışsa https eklenir. */
        fun normalizeServer(input: String): String? {
            var s = input.trim().trimEnd('/')
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "https://$s"
            val uri = runCatching { java.net.URI(s) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase() != "https" || uri.host.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null) return null
            return s
        }
    }
}
