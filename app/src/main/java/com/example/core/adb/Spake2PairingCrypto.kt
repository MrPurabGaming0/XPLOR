package com.example.core.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin implementation of Ed25519 SPAKE2 + HKDF-SHA256 + AES-128-GCM
 * matching AOSP adb pairing_auth.cpp & BoringSSL spake25519.
 */
object Spake2PairingCrypto {
    private val P = BigInteger("7fffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffed", 16)
    private val L = BigInteger("1000000000000000000000000000000014def9dea2f79cd65812631a5cf5d3ed", 16)
    private val D = BigInteger("-121665").multiply(BigInteger("121666").modInverse(P)).mod(P)
    private val I = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P)

    // Base point G (RFC 8032)
    private val G_BYTES = hexToBytes("5866666666666666666666666666666666666666666666666666666666666666")

    // SPAKE2-Ed25519 M and N points (derived from edwards25519 point generation seed (M)/(N))
    private val M_BYTES = hexToBytes("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
    private val N_BYTES = hexToBytes("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")

    private val CLIENT_NAME = "adb pair client\u0000".toByteArray(Charsets.US_ASCII)
    private val SERVER_NAME = "adb pair server\u0000".toByteArray(Charsets.US_ASCII)

    data class EdPoint(val x: BigInteger, val y: BigInteger) {
        companion object {
            val IDENTITY = EdPoint(BigInteger.ZERO, BigInteger.ONE)
        }
    }

    class ClientSession(passwordWithTlsExport: ByteArray) {
        private val passwordScalar: BigInteger
        private val passwordHashBytes: ByteArray
        private val privateScalar: BigInteger
        val outboundMessage: ByteArray

        init {
            val sha512 = MessageDigest.getInstance("SHA-512").digest(passwordWithTlsExport)
            passwordScalar = decodeLittleEndian(sha512).mod(L)
            passwordHashBytes = encodeScalar32(passwordScalar)

            val randBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            privateScalar = decodeLittleEndian(randBytes).mod(L)

            val g = decompress(G_BYTES)
            val m = decompress(M_BYTES)
            val xG = scalarMult(g, privateScalar)
            val wM = scalarMult(m, passwordScalar)
            outboundMessage = compress(add(xG, wM))
        }

        fun processServerMessage(serverMsg: ByteArray): ByteArray {
            require(serverMsg.size == 32) { "Invalid SPAKE2 message length: ${serverMsg.size}" }
            val yPoint = decompress(serverMsg)
            val n = decompress(N_BYTES)
            val wN = scalarMult(n, passwordScalar)
            val unblinded = sub(yPoint, wN)
            val sharedPoint = scalarMult(unblinded, privateScalar)
            val sharedBytes = compress(sharedPoint)

            // BoringSSL transcript: len32(myName)|myName|len32(theirName)|theirName|msgA|msgB|K|w
            val md = MessageDigest.getInstance("SHA-512")
            updateWithLength(md, CLIENT_NAME)
            updateWithLength(md, SERVER_NAME)
            updateWithLength(md, outboundMessage)
            updateWithLength(md, serverMsg)
            updateWithLength(md, sharedBytes)
            updateWithLength(md, passwordHashBytes)
            val keyMaterial = md.digest()

            return hkdfSha256(
                ikm = keyMaterial,
                salt = ByteArray(0),
                info = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8),
                length = 16
            )
        }
    }

    fun encryptAes128Gcm(key: ByteArray, sequenceNumber: Long, plaintext: ByteArray): ByteArray {
        val iv = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(sequenceNumber).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(plaintext)
    }

    fun decryptAes128Gcm(key: ByteArray, sequenceNumber: Long, ciphertext: ByteArray): ByteArray {
        val iv = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(sequenceNumber).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prkMac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(actualSalt, "HmacSHA256"))
        }
        val prk = prkMac.doFinal(ikm)

        val result = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val expandMac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(prk, "HmacSHA256"))
            }
            expandMac.update(t)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            t = expandMac.doFinal()
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        return result
    }

    fun decompress(bytes: ByteArray): EdPoint {
        require(bytes.size == 32) { "Expected 32 bytes for Ed25519 point" }
        val sign = (bytes[31].toInt() shr 7) and 1
        val copy = bytes.copyOf()
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = decodeLittleEndian(copy)
        require(y < P) { "Invalid Ed25519 y coordinate" }
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val v3 = v.modPow(BigInteger.valueOf(3), P)
        val v7 = v.modPow(BigInteger.valueOf(7), P)
        val uv7 = u.multiply(v7).mod(P)
        var x = u.multiply(v3).multiply(uv7.modPow(P.subtract(BigInteger.valueOf(5)).divide(BigInteger.valueOf(8)), P)).mod(P)
        val check = v.multiply(x).multiply(x).subtract(u).mod(P)
        if (check != BigInteger.ZERO) {
            x = x.multiply(I).mod(P)
            require(v.multiply(x).multiply(x).subtract(u).mod(P) == BigInteger.ZERO) {
                "Point is not on Ed25519 curve"
            }
        }
        if (x.testBit(0) != (sign == 1)) {
            x = P.subtract(x).mod(P)
        }
        return EdPoint(x, y)
    }

    fun compress(point: EdPoint): ByteArray {
        val out = encodeLittleEndian32(point.y)
        if (point.x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    fun add(a: EdPoint, b: EdPoint): EdPoint {
        val dxxyy = D.multiply(a.x).multiply(b.x).multiply(a.y).multiply(b.y).mod(P)
        val xNum = a.x.multiply(b.y).add(a.y.multiply(b.x)).mod(P)
        val xDen = BigInteger.ONE.add(dxxyy).modInverse(P)
        val yNum = a.y.multiply(b.y).add(a.x.multiply(b.x)).mod(P)
        val yDen = BigInteger.ONE.subtract(dxxyy).mod(P).modInverse(P)
        return EdPoint(xNum.multiply(xDen).mod(P), yNum.multiply(yDen).mod(P))
    }

    fun sub(a: EdPoint, b: EdPoint): EdPoint = add(a, EdPoint(P.subtract(b.x).mod(P), b.y))

    fun scalarMult(point: EdPoint, scalar: BigInteger): EdPoint {
        var result = EdPoint.IDENTITY
        var temp = point
        var k = scalar.mod(L)
        while (k > BigInteger.ZERO) {
            if (k.testBit(0)) {
                result = add(result, temp)
            }
            temp = add(temp, temp)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun updateWithLength(md: MessageDigest, data: ByteArray) {
        val len = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(data.size.toLong()).array()
        md.update(len)
        md.update(data)
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = bytes.reversedArray()
        return BigInteger(1, reversed)
    }

    private fun encodeLittleEndian32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val copyLen = minOf(raw.size, 32)
        for (i in 0 until copyLen) {
            out[i] = raw[raw.size - 1 - i]
        }
        return out
    }

    private fun encodeScalar32(value: BigInteger): ByteArray = encodeLittleEndian32(value.mod(L))

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}
