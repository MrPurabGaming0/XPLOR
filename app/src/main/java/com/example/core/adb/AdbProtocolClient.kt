package com.example.core.adb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

class AdbProtocolClient(
    private val keyManager: AdbKeyManager,
    private val onLog: (DiagnosticLevel, String, String) -> Unit,
    private val onDisconnect: (Throwable?) -> Unit
) {
    companion object {
        const val CMD_AUTH = 0x48545541
        const val CMD_CNXN = 0x4e584e43
        const val CMD_OPEN = 0x4e45504f
        const val CMD_OKAY = 0x59414b4f
        const val CMD_CLSE = 0x45534c43
        const val CMD_WRTE = 0x45545257

        const val AUTH_TYPE_TOKEN = 1
        const val AUTH_TYPE_SIGNATURE = 2
        const val AUTH_TYPE_RSAPUBLICKEY = 3

        private const val ADB_VERSION = 0x01000001
        private const val MAX_PAYLOAD = 1024 * 1024
        private const val CONNECT_BANNER =
            "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,sendrecv_v2"
        private val EMPTY_BYTES = ByteArray(0)
    }

    private var rawSocket: Socket? = null
    private var activeSocket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var scope: CoroutineScope? = null
    private var readerJob: Job? = null

    private val writeLock = Any()
    private val nextLocalId = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val closed = AtomicBoolean(false)

    @Volatile
    var maxPayloadBytes: Int = 256 * 1024
        private set

    @Volatile
    var deviceBanner: String = ""
        private set

    val isConnected: Boolean
        get() = !closed.get() && activeSocket?.isConnected == true && activeSocket?.isClosed == false

    suspend fun connect(host: String, port: Int, useTls: Boolean = true): Result<String> =
        withContext(Dispatchers.IO) {
            close()
            closed.set(false)
            try {
                val baseSocket = Socket().apply {
                    connect(InetSocketAddress(host, port), 8_000)
                    tcpNoDelay = true
                    soTimeout = 0
                }
                rawSocket = baseSocket

                val socket: Socket = if (useTls) {
                    val sslContext = keyManager.createClientSslContext()
                    val sslSocket = sslContext.socketFactory.createSocket(
                        baseSocket,
                        host,
                        port,
                        true
                    ) as SSLSocket
                    sslSocket.useClientMode = true
                    sslSocket.soTimeout = 10_000
                    sslSocket.startHandshake()
                    sslSocket.soTimeout = 0
                    sslSocket
                } else {
                    baseSocket
                }
                activeSocket = socket
                val dis = DataInputStream(socket.getInputStream())
                val os = socket.getOutputStream()
                input = dis
                output = os

                // Send CNXN
                writePacket(CMD_CNXN, ADB_VERSION, MAX_PAYLOAD, (CONNECT_BANNER + "\u0000").toByteArray(Charsets.UTF_8))

                var sentSignature = false
                val cnxnBanner: String = withTimeout(12_000) {
                    while (true) {
                        val pkt = readPacket(dis)
                        when (pkt.command) {
                            CMD_CNXN -> {
                                maxPayloadBytes = pkt.arg1.coerceIn(4096, MAX_PAYLOAD)
                                return@withTimeout pkt.payload.decodeToString().trimEnd('\u0000')
                            }
                            CMD_AUTH -> {
                                if (pkt.arg0 == AUTH_TYPE_TOKEN) {
                                    if (!sentSignature) {
                                        sentSignature = true
                                        val sig = keyManager.signAuthToken(pkt.payload)
                                        writePacket(CMD_AUTH, AUTH_TYPE_SIGNATURE, 0, sig)
                                        onLog(DiagnosticLevel.INFO, "ADB", "Responded to AUTH challenge with RSA signature")
                                    } else {
                                        val pub = (keyManager.getAdbPublicKeyString() + "\u0000").toByteArray(Charsets.UTF_8)
                                        writePacket(CMD_AUTH, AUTH_TYPE_RSAPUBLICKEY, 0, pub)
                                        onLog(DiagnosticLevel.INFO, "ADB", "Sent RSA public key for device authorization")
                                    }
                                }
                            }
                            else -> throw IOException("Unexpected handshake command: 0x${pkt.command.toString(16)}")
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    ""
                }

                deviceBanner = cnxnBanner
                val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope = ioScope
                readerJob = ioScope.launch { readerLoop(dis) }
                onLog(DiagnosticLevel.INFO, "ADB", "ADB protocol connected ($cnxnBanner)")
                Result.success(cnxnBanner)
            } catch (t: Throwable) {
                close()
                Result.failure(t)
            }
        }

    suspend fun openStream(destination: String, timeoutMs: Long = 8_000L): AdbStream {
        check(isConnected) { "ADB socket is not connected" }
        val localId = nextLocalId.getAndIncrement()
        val stream = AdbStream(localId, this)
        streams[localId] = stream
        try {
            val payload = (destination + "\u0000").toByteArray(Charsets.UTF_8)
            writePacket(CMD_OPEN, localId, 0, payload)
            withTimeout(timeoutMs) {
                stream.awaitOpen()
            }
            return stream
        } catch (t: Throwable) {
            streams.remove(localId)
            stream.markClosedLocally()
            throw t
        }
    }

    internal fun sendWrite(localId: Int, remoteId: Int, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        if (closed.get()) throw IOException("ADB connection closed")
        var pos = offset
        val end = offset + length
        val chunkMax = maxPayloadBytes.coerceAtMost(65_536)
        while (pos < end) {
            val n = minOf(chunkMax, end - pos)
            val slice = data.copyOfRange(pos, pos + n)
            writePacket(CMD_WRTE, localId, remoteId, slice)
            pos += n
        }
    }

    internal fun sendOkay(localId: Int, remoteId: Int) {
        if (!closed.get()) {
            runCatching { writePacket(CMD_OKAY, localId, remoteId, EMPTY_BYTES) }
        }
    }

    internal fun sendClose(localId: Int, remoteId: Int) {
        streams.remove(localId)
        if (!closed.get() && remoteId != 0) {
            runCatching { writePacket(CMD_CLSE, localId, remoteId, EMPTY_BYTES) }
        }
    }

    private fun readerLoop(dis: DataInputStream) {
        var disconnectError: Throwable? = null
        try {
            while (!closed.get()) {
                val pkt = readPacket(dis)
                when (pkt.command) {
                    CMD_OKAY -> {
                        val stream = streams[pkt.arg1]
                        stream?.onOkay(pkt.arg0)
                    }
                    CMD_WRTE -> {
                        val stream = streams[pkt.arg1]
                        if (stream != null) {
                            stream.onWrite(pkt.payload)
                            sendOkay(stream.localId, pkt.arg0)
                        }
                    }
                    CMD_CLSE -> {
                        val stream = streams.remove(pkt.arg1)
                        stream?.onRemoteClose()
                    }
                }
            }
        } catch (t: Throwable) {
            if (!closed.get()) {
                disconnectError = t
            }
        } finally {
            streams.values.forEach { it.onRemoteClose() }
            streams.clear()
            if (!closed.getAndSet(true)) {
                runCatching { activeSocket?.close() }
                runCatching { rawSocket?.close() }
                onDisconnect(disconnectError)
            }
        }
    }

    private fun writePacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val os = output ?: throw IOException("Output stream unavailable")
        val crc = payloadChecksum(payload)
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(crc)
            .putInt(command xor -1)
            .array()
        synchronized(writeLock) {
            os.write(header)
            if (payload.isNotEmpty()) {
                os.write(payload)
            }
            os.flush()
        }
    }

    private fun readPacket(dis: DataInputStream): AdbPacket {
        val header = ByteArray(24)
        dis.readFully(header)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buf.getInt()
        val arg0 = buf.getInt()
        val arg1 = buf.getInt()
        val len = buf.getInt()
        buf.getInt() // checksum
        val magic = buf.getInt()
        if ((command xor -1) != magic) {
            throw IOException("Corrupt ADB packet header magic")
        }
        if (len < 0 || len > MAX_PAYLOAD * 2) {
            throw IOException("Invalid ADB payload size: $len")
        }
        val payload = ByteArray(len)
        if (len > 0) dis.readFully(payload)
        return AdbPacket(command, arg0, arg1, payload)
    }

    fun close() {
        if (closed.getAndSet(true)) return
        streams.values.forEach { it.markClosedLocally() }
        streams.clear()
        runCatching { activeSocket?.close() }
        runCatching { rawSocket?.close() }
        readerJob?.cancel()
        scope?.cancel()
        activeSocket = null
        rawSocket = null
        input = null
        output = null
    }

    private fun payloadChecksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) sum += (b.toInt() and 0xFF)
        return sum
    }

    private data class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)
}

class AdbStream(
    val localId: Int,
    private val client: AdbProtocolClient
) : AutoCloseable {
    @Volatile
    var remoteId: Int = 0
        private set

    private val openSignal = CompletableDeferred<Unit>()
    private val writeReadySignal = AtomicBoolean(true)
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private val closed = AtomicBoolean(false)
    private var leftOver: ByteArray = ByteArray(0)
    private var leftOverPos: Int = 0

    internal suspend fun awaitOpen() {
        openSignal.await()
    }

    internal fun onOkay(remoteId: Int) {
        if (this.remoteId == 0) {
            this.remoteId = remoteId
            openSignal.complete(Unit)
        }
        writeReadySignal.set(true)
    }

    internal fun onWrite(data: ByteArray) {
        if (data.isNotEmpty()) {
            incoming.trySend(data)
        }
    }

    internal fun onRemoteClose() {
        if (!openSignal.isCompleted) {
            openSignal.completeExceptionally(IOException("ADB stream rejected or closed before open"))
        }
        closed.set(true)
        incoming.close()
    }

    internal fun markClosedLocally() {
        if (!openSignal.isCompleted) {
            openSignal.completeExceptionally(IOException("ADB stream closed locally"))
        }
        closed.set(true)
        incoming.close()
    }

    fun write(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        if (closed.get()) throw IOException("ADB stream closed")
        client.sendWrite(localId, remoteId, data, offset, length)
    }

    suspend fun readChunk(): ByteArray? {
        if (leftOverPos < leftOver.size) {
            val slice = leftOver.copyOfRange(leftOverPos, leftOver.size)
            leftOver = ByteArray(0)
            leftOverPos = 0
            return slice
        }
        val received = incoming.receiveCatching()
        return received.getOrNull()
    }

    suspend fun readExact(length: Int): ByteArray {
        val out = ByteArray(length)
        var filled = 0
        while (filled < length) {
            if (leftOverPos < leftOver.size) {
                val copy = minOf(length - filled, leftOver.size - leftOverPos)
                System.arraycopy(leftOver, leftOverPos, out, filled, copy)
                leftOverPos += copy
                filled += copy
                if (leftOverPos >= leftOver.size) {
                    leftOver = ByteArray(0)
                    leftOverPos = 0
                }
            } else {
                val next = incoming.receiveCatching().getOrNull()
                    ?: throw IOException("Unexpected EOF while reading $length bytes (got $filled)")
                leftOver = next
                leftOverPos = 0
            }
        }
        return out
    }

    suspend fun readAllBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        while (true) {
            val chunk = readChunk() ?: break
            baos.write(chunk)
        }
        return baos.toByteArray()
    }

    override fun close() {
        if (!closed.getAndSet(true)) {
            incoming.close()
            client.sendClose(localId, remoteId)
        }
    }
}
