package com.example.core.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x509.Certificate as BcCertificate
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.util.PrivateKeyFactory
import org.bouncycastle.tls.AlertDescription
import org.bouncycastle.tls.Certificate
import org.bouncycastle.tls.CertificateRequest
import org.bouncycastle.tls.DefaultTlsClient
import org.bouncycastle.tls.DefaultTlsCredentialedSigner
import org.bouncycastle.tls.HashAlgorithm
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.SignatureAlgorithm
import org.bouncycastle.tls.SignatureAndHashAlgorithm
import org.bouncycastle.tls.TlsAuthentication
import org.bouncycastle.tls.TlsClientProtocol
import org.bouncycastle.tls.TlsCredentials
import org.bouncycastle.tls.TlsServerCertificate
import org.bouncycastle.tls.crypto.TlsCryptoParameters
import org.bouncycastle.tls.crypto.impl.bc.BcDefaultTlsCredentialedSigner
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCertificate
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Vector

/**
 * Performs real Android 11+ Wireless Debugging pairing over BouncyCastle TLS 1.3
 * using TLS exporter ("adb-label") + SPAKE2 + AES-128-GCM PeerInfo exchange.
 */
class AdbPairingClient(
    private val keyManager: AdbKeyManager
) {
    companion object {
        private const val PROTOCOL_VERSION: Byte = 1
        private const val TYPE_SPAKE2_MSG: Byte = 0
        private const val TYPE_PEER_INFO: Byte = 1
        private const val PEER_INFO_SIZE = 8192
        private const val PEER_TYPE_ADB_RSA_PUB_KEY: Byte = 0
        private const val ADB_TLS_EXPORTER_LABEL = "adb-label"
        private const val ADB_TLS_EXPORTER_LEN = 64
    }

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val sanitizedCode = pairingCode.trim()
        if (sanitizedCode.length != 6 || !sanitizedCode.all { it.isDigit() }) {
            return@withContext Result.failure(IllegalArgumentException("Pairing code must be a 6-digit number"))
        }
        var socket: Socket? = null
        var tlsProtocol: TlsClientProtocol? = null
        try {
            socket = Socket().apply {
                connect(InetSocketAddress(host, port), 10_000)
                soTimeout = 15_000
            }
            val crypto = BcTlsCrypto(SecureRandom())
            val keyPair = keyManager.getOrCreateKeyPair()
            val cert = keyManager.getOrCreateCertificate()
            val bcCert = BcCertificate.getInstance(cert.encoded)
            val tlsCert = Certificate(arrayOf(BcTlsCertificate(crypto, bcCert)))
            val rsaKeyParam = PrivateKeyFactory.createKey(keyPair.private.encoded) as RSAKeyParameters

            var exportedMaterial: ByteArray? = null

            tlsProtocol = TlsClientProtocol(socket.getInputStream(), socket.getOutputStream())
            val tlsClient = object : DefaultTlsClient(crypto) {
                override fun getSupportedVersions(): Array<ProtocolVersion> =
                    arrayOf(ProtocolVersion.TLSv13, ProtocolVersion.TLSv12)

                override fun notifyHandshakeComplete() {
                    super.notifyHandshakeComplete()
                    exportedMaterial = context.exportKeyingMaterial(
                        ADB_TLS_EXPORTER_LABEL,
                        null,
                        ADB_TLS_EXPORTER_LEN
                    )
                }

                override fun getAuthentication(): TlsAuthentication = object : TlsAuthentication {
                    override fun notifyServerCertificate(serverCertificate: TlsServerCertificate) {
                        if (serverCertificate.certificate == null || serverCertificate.certificate.isEmpty) {
                            throw org.bouncycastle.tls.TlsFatalAlert(AlertDescription.bad_certificate)
                        }
                    }

                    override fun getClientCredentials(certificateRequest: CertificateRequest): TlsCredentials {
                        val sigAlg = SignatureAndHashAlgorithm(HashAlgorithm.sha256, SignatureAlgorithm.rsa_pss_rsae_sha256)
                        val fallbackAlg = SignatureAndHashAlgorithm(HashAlgorithm.sha256, SignatureAlgorithm.rsa)
                        val chosen = certificateRequest.supportedSignatureAlgorithms?.let { list ->
                            @Suppress("UNCHECKED_CAST")
                            val vec = list as? Vector<SignatureAndHashAlgorithm>
                            vec?.firstOrNull {
                                it.signature == SignatureAlgorithm.rsa_pss_rsae_sha256 ||
                                    it.signature == SignatureAlgorithm.rsa
                            }
                        } ?: if (context.securityParameters.negotiatedVersion == ProtocolVersion.TLSv13) sigAlg else fallbackAlg
                        return BcDefaultTlsCredentialedSigner(
                            TlsCryptoParameters(context),
                            crypto,
                            rsaKeyParam,
                            tlsCert,
                            chosen
                        )
                    }
                }
            }

            tlsProtocol.connect(tlsClient)
            val exporter = exportedMaterial
                ?: return@withContext Result.failure(IllegalStateException("TLS keying material export unavailable"))

            val passwordBytes = sanitizedCode.toByteArray(Charsets.UTF_8) + exporter
            val spakeSession = Spake2PairingCrypto.ClientSession(passwordBytes)

            val input = DataInputStream(tlsProtocol.inputStream)
            val output = DataOutputStream(tlsProtocol.outputStream)

            // Step 1: Exchange SPAKE2 messages
            writePacket(output, TYPE_SPAKE2_MSG, spakeSession.outboundMessage)
            val (serverType, serverSpakeMsg) = readPacket(input)
            if (serverType != TYPE_SPAKE2_MSG) {
                return@withContext Result.failure(IllegalStateException("Unexpected pairing packet type: $serverType"))
            }

            val aesKey = spakeSession.processServerMessage(serverSpakeMsg)

            // Step 2: Exchange encrypted PeerInfo (ADB RSA public key)
            val peerInfoPlain = ByteArray(PEER_INFO_SIZE)
            peerInfoPlain[0] = PEER_TYPE_ADB_RSA_PUB_KEY
            val pubKeyBytes = (keyManager.getAdbPublicKeyString() + "\u0000").toByteArray(Charsets.UTF_8)
            System.arraycopy(pubKeyBytes, 0, peerInfoPlain, 1, minOf(pubKeyBytes.size, PEER_INFO_SIZE - 1))

            val encryptedPeerInfo = Spake2PairingCrypto.encryptAes128Gcm(aesKey, 0L, peerInfoPlain)
            writePacket(output, TYPE_PEER_INFO, encryptedPeerInfo)

            val (peerType, encryptedServerPeer) = readPacket(input)
            if (peerType != TYPE_PEER_INFO) {
                return@withContext Result.failure(IllegalStateException("Expected PeerInfo response, got $peerType"))
            }
            val decryptedPeer = Spake2PairingCrypto.decryptAes128Gcm(aesKey, 0L, encryptedServerPeer)
            if (decryptedPeer.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Empty server PeerInfo payload"))
            }

            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { tlsProtocol?.close() }
            runCatching { socket?.close() }
        }
    }

    private fun writePacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
        val header = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
            .put(PROTOCOL_VERSION)
            .put(type)
            .putInt(payload.size)
            .array()
        out.write(header)
        out.write(payload)
        out.flush()
    }

    private fun readPacket(input: DataInputStream): Pair<Byte, ByteArray> {
        val header = ByteArray(6)
        input.readFully(header)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get()
        if (version != PROTOCOL_VERSION) {
            throw IllegalStateException("Unsupported pairing protocol version: $version")
        }
        val type = buf.get()
        val length = buf.getInt()
        if (length <= 0 || length > 32_768) {
            throw IllegalStateException("Invalid pairing payload length: $length")
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return type to payload
    }
}
