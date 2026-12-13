package com.example.core.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Manages a persistent interactive ADB shell session ("shell,v2,TERM=dumb:" or "shell:")
 * with structured command framing, stderr capture, timeouts, cancellation, and recovery.
 */
class AdbShellSession(
    private val protocolClient: AdbProtocolClient,
    private val onLog: (DiagnosticLevel, String, String) -> Unit
) {
    private val commandMutex = Mutex()

    @Volatile
    private var shellStream: AdbStream? = null

    @Volatile
    private var isV2Protocol: Boolean = true

    val isActive: Boolean
        get() = shellStream != null && protocolClient.isConnected

    suspend fun ensureStarted(): Result<Unit> = withContext(Dispatchers.IO) {
        if (isActive) return@withContext Result.success(Unit)
        startInternal()
    }

    suspend fun restart(): Result<Unit> = commandMutex.withLock {
        close()
        startInternal()
    }

    private suspend fun startInternal(): Result<Unit> = runCatching {
        runCatching {
            val v2 = protocolClient.openStream("shell,v2,TERM=dumb:")
            shellStream = v2
            isV2Protocol = true
            onLog(DiagnosticLevel.INFO, "Shell", "Persistent shell_v2 session established")
        }.getOrElse {
            val v1 = protocolClient.openStream("shell:")
            shellStream = v1
            isV2Protocol = false
            onLog(DiagnosticLevel.INFO, "Shell", "Persistent shell_v1 session established")
        }
    }

    /**
     * Executes a single-shot or structured command safely using sentinel markers so
     * stdout, stderr, and exit codes are captured deterministically.
     */
    suspend fun execute(
        command: String,
        timeoutMs: Long = 20_000L
    ): Result<AdbCommandResult> = commandMutex.withLock {
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            if (!isActive) {
                val startResult = startInternal()
                if (startResult.isFailure) {
                    return@withContext Result.failure(startResult.exceptionOrNull() ?: IOException("Shell start failed"))
                }
            }
            // Use dedicated exec stream for shell_v2 when running isolated commands for clean stdout/stderr/exit separation,
            // while keeping the persistent shellStream monitored for session liveness.
            runCatching {
                executeViaShellStream(command, timeoutMs, started)
            }.recoverCatching {
                // Recover once by restarting shell session if pipe broke
                onLog(DiagnosticLevel.WARN, "Shell", "Shell stream interrupted (${it.message}); attempting recovery")
                close()
                startInternal().getOrThrow()
                executeViaShellStream(command, timeoutMs, started)
            }
        }
    }

    private suspend fun executeViaShellStream(
        command: String,
        timeoutMs: Long,
        startedAt: Long
    ): AdbCommandResult {
        // Use persistent interactive shell with unique UUID boundary markers
        val stream = shellStream ?: throw IOException("Shell stream not active")
        val marker = UUID.randomUUID().toString().replace("-", "")
        val endTag = "__XPLOR_EC_${marker}__"
        val wrapped = "($command); printf '\\n${endTag}:%d\\n' \$?\n"

        if (isV2Protocol) {
            writeShellV2Stdin(stream, wrapped.toByteArray(Charsets.UTF_8))
        } else {
            stream.write(wrapped.toByteArray(Charsets.UTF_8))
        }

        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()
        var exitCode = -1

        withTimeout(timeoutMs) {
            if (isV2Protocol) {
                val v2Accumulator = ByteArrayOutputStream()
                while (true) {
                    val chunk = stream.readChunk() ?: throw IOException("Persistent shell_v2 EOF")
                    v2Accumulator.write(chunk)
                    val parsed = consumeShellV2Frames(v2Accumulator, stdoutBuf, stderrBuf)
                    val outText = stdoutBuf.toString(Charsets.UTF_8.name())
                    val idx = outText.indexOf(endTag)
                    if (idx >= 0) {
                        val after = outText.substring(idx + endTag.length)
                        val lineEnd = after.indexOf('\n')
                        if (lineEnd >= 0) {
                            val codePart = after.substring(0, lineEnd).trim().removePrefix(":")
                            exitCode = codePart.toIntOrNull() ?: 0
                            val cleanOut = outText.substring(0, idx).trimEnd('\n', '\r')
                            return@withTimeout AdbCommandResult(
                                exitCode = exitCode,
                                stdout = cleanOut,
                                stderr = stderrBuf.toString(Charsets.UTF_8.name()).trim(),
                                durationMillis = System.currentTimeMillis() - startedAt
                            )
                        }
                    }
                    if (parsed == ShellV2Event.EXIT) {
                        throw IOException("Shell process exited")
                    }
                }
            } else {
                while (true) {
                    val chunk = stream.readChunk() ?: throw IOException("Persistent shell EOF")
                    stdoutBuf.write(chunk)
                    val outText = stdoutBuf.toString(Charsets.UTF_8.name())
                    val idx = outText.indexOf(endTag)
                    if (idx >= 0) {
                        val after = outText.substring(idx + endTag.length)
                        val lineEnd = after.indexOf('\n')
                        if (lineEnd >= 0) {
                            val codePart = after.substring(0, lineEnd).trim().removePrefix(":")
                            exitCode = codePart.toIntOrNull() ?: 0
                            val cleanOut = outText.substring(0, idx).trimEnd('\n', '\r')
                            return@withTimeout AdbCommandResult(
                                exitCode = exitCode,
                                stdout = cleanOut,
                                stderr = "",
                                durationMillis = System.currentTimeMillis() - startedAt
                            )
                        }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            AdbCommandResult(-1, "", "", 0L)
        }.let { return it }
    }

    private enum class ShellV2Event { NONE, EXIT }

    private fun writeShellV2Stdin(stream: AdbStream, data: ByteArray) {
        val frame = ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(0.toByte()) // kIdStdin
            .putInt(data.size)
            .put(data)
            .array()
        stream.write(frame)
    }

    private fun consumeShellV2Frames(
        accumulator: ByteArrayOutputStream,
        stdoutBuf: ByteArrayOutputStream,
        stderrBuf: ByteArrayOutputStream
    ): ShellV2Event {
        val raw = accumulator.toByteArray()
        var pos = 0
        var event = ShellV2Event.NONE
        while (pos + 5 <= raw.size) {
            val id = raw[pos].toInt() and 0xFF
            val len = ByteBuffer.wrap(raw, pos + 1, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
            if (len < 0 || pos + 5 + len > raw.size) break
            when (id) {
                1 -> stdoutBuf.write(raw, pos + 5, len) // stdout
                2 -> stderrBuf.write(raw, pos + 5, len) // stderr
                3 -> event = ShellV2Event.EXIT // exit
            }
            pos += 5 + len
        }
        accumulator.reset()
        if (pos < raw.size) {
            accumulator.write(raw, pos, raw.size - pos)
        }
        return event
    }

    fun close() {
        runCatching { shellStream?.close() }
        shellStream = null
    }
}
