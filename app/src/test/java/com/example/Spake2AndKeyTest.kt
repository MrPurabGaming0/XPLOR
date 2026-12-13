package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.adb.AdbKeyManager
import com.example.core.adb.Spake2PairingCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.interfaces.RSAPublicKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Spake2AndKeyTest {

    @Test
    fun `rsa keypair generates valid 524-byte adb public key struct and x509 certificate`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val km = AdbKeyManager(context)
        val pair = km.getOrCreateKeyPair()
        val encoded = AdbKeyManager.encodeAdbRsaPublicKey(pair.public as RSAPublicKey)
        assertEquals(524, encoded.size)
        val cert = km.getOrCreateCertificate()
        assertTrue(cert.subjectX500Principal.name.contains("XPLOR"))
        val sig = km.signAuthToken(ByteArray(20) { it.toByte() })
        assertEquals(256, sig.size)
    }

    @Test
    fun `spake2 aes128gcm roundtrip succeeds`() {
        val key = Spake2PairingCrypto.hkdfSha256(
            ikm = "test-secret".toByteArray(),
            salt = ByteArray(0),
            info = "adb pairing_auth aes-128-gcm key".toByteArray(),
            length = 16
        )
        val plain = "xplor-peer-info".toByteArray()
        val encrypted = Spake2PairingCrypto.encryptAes128Gcm(key, 0L, plain)
        val decrypted = Spake2PairingCrypto.decryptAes128Gcm(key, 0L, encrypted)
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun `spake2 client session creates valid 32-byte ed25519 message`() {
        val session = Spake2PairingCrypto.ClientSession("123456".toByteArray() + ByteArray(64) { 1 })
        assertEquals(32, session.outboundMessage.size)
        // Decompressing outbound message verifies it lies on Ed25519 curve
        val point = Spake2PairingCrypto.decompress(session.outboundMessage)
        assertArrayEquals(session.outboundMessage, Spake2PairingCrypto.compress(point))
    }
}
