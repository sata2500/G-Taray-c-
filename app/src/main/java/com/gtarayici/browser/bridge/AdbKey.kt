package com.gtarayici.browser.bridge

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher

/**
 * Tarayıcının telefonun hata ayıklama hizmetine kendini tanıttığı anahtar. İlk eşleştirmede üretilir, uygulamanın özel
 * alanında durur; Geliştirici seçenekleri'ndeki "Eşlenen cihazlar" listesinde [NAME] adıyla görünür ve oradan silinebilir.
 */
class AdbKey private constructor(val private: PrivateKey, val public: RSAPublicKey) {
    /** TLS'te sunulan, kendi kendini imzalayan sertifika (adbd yalnızca içindeki açık anahtara bakar). */
    val certificate: X509Certificate by lazy { selfSigned() }

    /** adb'nin açık anahtar biçimi: base64(RSAPublicKey yapısı) + boşluk + ad. */
    val adbPublicKey: String get() = Base64.getEncoder().encodeToString(androidFormat()) + " " + NAME

    private fun androidFormat(): ByteArray {
        val n = public.modulus
        val word = BigInteger.ONE.shiftLeft(32)
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        fun little(v: BigInteger) = v.toByteArray().reversedArray().copyOf(256)
        return ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(64)
            .putInt((word - n.mod(word).modInverse(word)).toInt())
            .put(little(n)).put(little(rr))
            .putInt(public.publicExponent.toInt())
            .array()
    }

    /** Eski (TLS'siz) kimlik denetimi: adbd'nin 20 baytlık sorusu SHA-1 özeti sayılıp imzalanır. */
    fun signToken(token: ByteArray): ByteArray = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, private)
        doFinal(SHA1_PREFIX + token)
    }

    private fun selfSigned(): X509Certificate {
        val algorithm = der(0x30, oid(0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x0b), der(0x05))
        val name = der(0x30, der(0x31, der(0x30, oid(0x55, 0x04, 0x03), der(0x0c, "G-Tarayici".toByteArray()))))
        val format = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val validity = der(0x30, der(0x18, "20200101000000Z".toByteArray()), der(0x18, format.format(Date(NOT_AFTER)).toByteArray()))
        val body = der(
            0x30,
            der(0xa0, der(0x02, byteArrayOf(2))), // v3
            der(0x02, byteArrayOf(1)),
            algorithm, name, validity, name,
            public.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").run { initSign(private); update(body); sign() }
        val certificate = der(0x30, body, algorithm, der(0x03, byteArrayOf(0) + signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(certificate.inputStream()) as X509Certificate
    }

    companion object {
        const val NAME = "G-Tarayici@telefon"
        private const val NOT_AFTER = 4_102_444_800_000L // 2100
        private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

        fun loadOrCreate(file: File): AdbKey {
            val factory = KeyFactory.getInstance("RSA")
            runCatching {
                val private = factory.generatePrivate(PKCS8EncodedKeySpec(file.readBytes())) as RSAPrivateCrtKey
                val public = factory.generatePublic(RSAPublicKeySpec(private.modulus, private.publicExponent)) as RSAPublicKey
                return AdbKey(private, public)
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            file.parentFile?.mkdirs()
            file.writeBytes(pair.private.encoded)
            return AdbKey(pair.private, pair.public as RSAPublicKey)
        }

        private fun oid(vararg bytes: Int) = der(0x06, bytes.map { it.toByte() }.toByteArray())

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val size = parts.sumOf { it.size }
            val length = when {
                size < 0x80 -> byteArrayOf(size.toByte())
                size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
                else -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
            }
            return parts.fold(byteArrayOf(tag.toByte()) + length) { a, b -> a + b }
        }
    }
}
