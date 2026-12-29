package com.gtarayici.browser.bridge

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Kablosuz hata ayıklamanın eşleştirme kodu denetimi (SPAKE2, BoringSSL'in edwards25519 türü): iki taraf kodu birbirine
 * göstermeden aynı anahtarı üretir, kodu bilmeyen üretemez. Yalnızca telefonun kendi içindeki eşleştirmede kullanılır.
 */
class Spake2(private val client: Boolean, password: ByteArray, private: ByteArray = ByteArray(64).also(SecureRandom()::nextBytes)) {
    private val passwordHash = MessageDigest.getInstance("SHA-512").digest(password)
    private val passwordScalar = little(passwordHash).mod(L).let { s ->
        // BoringSSL ile uyum: alt üç bit sıfır olana dek grubun mertebesi eklenir.
        var v = s
        for (i in 0..2) if (v.testBit(i)) v += L.shiftLeft(i)
        v
    }
    private val privateKey = little(private).mod(L).shiftLeft(3)

    /** Karşı tarafa yollanacak 32 bayt. */
    val message: ByteArray = (BASE * privateKey + (if (client) M else N) * passwordScalar).encode()

    /** Ortak 64 baytlık anahtar; [theirs] geçerli bir nokta değilse hata verir. */
    fun finish(theirs: ByteArray): ByteArray {
        val masked = requireNotNull(Point.decode(theirs)) { "eşleştirme iletisi bozuk" }
        val shared = ((masked + -((if (client) N else M) * passwordScalar)) * privateKey).encode()
        val digest = MessageDigest.getInstance("SHA-512")
        fun add(part: ByteArray) {
            digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(part.size.toLong()).array())
            digest.update(part)
        }
        add(CLIENT_NAME)
        add(SERVER_NAME)
        add(if (client) message else theirs)
        add(if (client) theirs else message)
        add(shared)
        add(passwordHash)
        return digest.digest()
    }

    /** Genişletilmiş koordinatlarda edwards25519 noktası. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = ((y - x) * (o.y - o.x)).mod(P)
            val b = ((y + x) * (o.y + o.x)).mod(P)
            val c = (t * D2 * o.t).mod(P)
            val d = (z * o.z).shiftLeft(1).mod(P)
            val (e, f, g, h) = listOf(b - a, d - c, d + c, b + a)
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        operator fun unaryMinus() = Point(P - x, y, z, P - t)

        operator fun times(n: BigInteger): Point {
            var out = ZERO
            for (i in n.bitLength() - 1 downTo 0) {
                out += out
                if (n.testBit(i)) out += this
            }
            return out
        }

        fun encode(): ByteArray {
            val inverse = z.modInverse(P)
            val out = (y * inverse).mod(P).toLittle()
            if ((x * inverse).mod(P).testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
            return out
        }

        companion object {
            val ZERO = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

            fun decode(bytes: ByteArray): Point? {
                if (bytes.size != 32) return null
                val negative = bytes[31] < 0
                val y = little(bytes.copyOf().also { it[31] = (it[31].toInt() and 0x7f).toByte() })
                if (y >= P) return null
                val y2 = (y * y).mod(P)
                val x2 = ((y2 - BigInteger.ONE) * (D * y2 + BigInteger.ONE).modInverse(P)).mod(P)
                var x = x2.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
                if ((x * x - x2).mod(P).signum() != 0) x = (x * SQRT_MINUS_ONE).mod(P)
                if ((x * x - x2).mod(P).signum() != 0) return null
                if (x.testBit(0) != negative) x = (P - x).mod(P)
                return Point(x, y, BigInteger.ONE, (x * y).mod(P))
            }
        }
    }

    private companion object {
        val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
        val L: BigInteger = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
        val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
        val D2: BigInteger = D.shiftLeft(1).mod(P)
        val SQRT_MINUS_ONE: BigInteger = BigInteger.valueOf(2).modPow((P - BigInteger.ONE).shiftRight(2), P)

        val BASE = point("5866666666666666666666666666666666666666666666666666666666666666")
        val M = point("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
        val N = point("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")

        // Sondaki sıfır baytı adlara dahildir (adb öyle yolluyor).
        val CLIENT_NAME = "adb pair client\u0000".toByteArray()
        val SERVER_NAME = "adb pair server\u0000".toByteArray()

        fun point(hex: String) = Point.decode(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())!!
        fun little(bytes: ByteArray) = BigInteger(1, bytes.reversedArray())
        fun BigInteger.toLittle(): ByteArray = toByteArray().reversedArray().copyOf(32)
    }
}
