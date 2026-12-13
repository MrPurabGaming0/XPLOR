package com.example.core.adb

import android.content.Context
import android.util.Base64
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class AdbKeyManager(context: Context) {
    private val keyDir = File(context.filesDir, "adb").apply { mkdirs() }
    private val privFile = File(keyDir, "adbkey.pk8")
    private val pubFile = File(keyDir, "adbkey.pub.der")
    private val certFile = File(keyDir, "adbcert.der")

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    @Volatile
    private var cachedCert: X509Certificate? = null

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        if (privFile.exists() && pubFile.exists()) {
            runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                return KeyPair(pub, priv).also { cachedKeyPair = it }
            }
        }
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val pair = generator.generateKeyPair()
        privFile.writeBytes(pair.private.encoded)
        pubFile.writeBytes(pair.public.encoded)
        privFile.setReadable(false, false)
        privFile.setReadable(true, true)
        cachedKeyPair = pair
        cachedCert = null
        return pair
    }

    @Synchronized
    fun getOrCreateCertificate(): X509Certificate {
        cachedCert?.let { return it }
        val pair = getOrCreateKeyPair()
        if (certFile.exists()) {
            runCatching {
                val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                val cert = certFile.inputStream().use { cf.generateCertificate(it) as X509Certificate }
                if (cert.publicKey == pair.public) {
                    cachedCert = cert
                    return cert
                }
            }
        }
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(now + 10L * 365L * 86_400_000L)
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)
        val subject = X500Name("CN=XPLOR Android ADB Client, O=XPLOR")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            pair.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        certFile.writeBytes(cert.encoded)
        cachedCert = cert
        return cert
    }

    @Synchronized
    fun resetKeys() {
        cachedKeyPair = null
        cachedCert = null
        privFile.delete()
        pubFile.delete()
        certFile.delete()
    }

    fun getAdbPublicKeyString(): String {
        val rsaPub = getOrCreateKeyPair().public as RSAPublicKey
        val encodedStruct = encodeAdbRsaPublicKey(rsaPub)
        val b64 = Base64.encodeToString(encodedStruct, Base64.NO_WRAP)
        return "$b64 xplor@android"
    }

    fun signAuthToken(token: ByteArray): ByteArray {
        val privateKey: PrivateKey = getOrCreateKeyPair().private
        // ADB AUTH_SIGNATURE applies RSA PKCS#1 v1.5 padding over ASN.1 SHA-1 DigestInfo + 20-byte token
        val digestInfoPrefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val payload = digestInfoPrefix + token
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        return cipher.doFinal(payload)
    }

    fun createClientSslContext(): SSLContext {
        val pair = getOrCreateKeyPair()
        val cert = getOrCreateCertificate()
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("xplor_adb", pair.private, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, CharArray(0))
        }
        // Local loopback ADB TLS uses a device-generated self-signed cert on 127.0.0.1
        val trustLocalAdbs = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    if (chain.isEmpty()) throw java.security.cert.CertificateException("Empty server cert chain")
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustLocalAdbs, SecureRandom())
        }
    }

    companion object {
        private const val KEY_WORDS = 64 // 2048-bit modulus = 64 x 32-bit words

        fun encodeAdbRsaPublicKey(publicKey: RSAPublicKey): ByteArray {
            val modulus = publicKey.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0Inv = r32.subtract(modulus.modInverse(r32)).toLong() and 0xFFFFFFFFL
            val r = BigInteger.ONE.shiftLeft(2048)
            val rr = r.multiply(r).mod(modulus)

            val buf = ByteBuffer.allocate(4 + 4 + KEY_WORDS * 4 + KEY_WORDS * 4 + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(KEY_WORDS)
            buf.putInt(n0Inv.toInt())
            writeBigIntLittleEndianWords(buf, modulus, KEY_WORDS)
            writeBigIntLittleEndianWords(buf, rr, KEY_WORDS)
            buf.putInt(publicKey.publicExponent.toInt())
            return buf.array()
        }

        private fun writeBigIntLittleEndianWords(buf: ByteBuffer, value: BigInteger, words: Int) {
            var remaining = value
            val mask32 = BigInteger.valueOf(0xFFFFFFFFL)
            for (i in 0 until words) {
                val word = remaining.and(mask32).toInt()
                buf.putInt(word)
                remaining = remaining.shiftRight(32)
            }
        }
    }
}
