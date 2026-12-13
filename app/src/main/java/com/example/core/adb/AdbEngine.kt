package com.example.core.adb

import android.content.Context
import android.os.Build
import com.example.core.common.PathUtils
import com.example.core.common.XplorError
import com.example.core.storage.XplorPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.ConnectException

/**
 * Self-contained XPLOR ADB Engine.
 * Orchestrates key management, NSD discovery, SPAKE2 wireless pairing,
 * TLS 1.3 ADB wire connection, binary Sync transfers, and persistent shell verification.
 */
class AdbEngine(
    private val context: Context,
    private val preferences: XplorPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()

    private val keyManager = AdbKeyManager(context)
    private val pairingClient = AdbPairingClient(keyManager)
    private val nsdDiscovery = AdbNsdDiscovery(context, ::appendLog)

    private var protocolClient: AdbProtocolClient? = null
    private var syncClient: AdbSyncClient? = null
    private var shellSession: AdbShellSession? = null
    private var monitorJob: Job? = null

    private val _status = MutableStateFlow(
        AdbStatusSnapshot(
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            nativeCapability = detectNativeCapability()
        )
    )
    val status: StateFlow<AdbStatusSnapshot> = _status.asStateFlow()

    private val _logs = MutableStateFlow<List<AdbDiagnosticLogEntry>>(emptyList())
    val logs: StateFlow<List<AdbDiagnosticLogEntry>> = _logs.asStateFlow()

    init {
        scope.launch {
            val saved = preferences.adbMetadata.first()
            _status.update {
                it.copy(
                    isPaired = saved.isPaired,
                    endpointHost = saved.lastHost,
                    endpointPort = saved.lastPort,
                    lastConnectedMillis = saved.lastConnectedMillis,
                    shellUid = saved.lastShellUid
                )
            }
        }
        scope.launch {
            nsdDiscovery.connectServices.collect { services ->
                _status.update { it.copy(discoveredConnectServices = services) }
            }
        }
        scope.launch {
            nsdDiscovery.pairingServices.collect { services ->
                _status.update { it.copy(discoveredPairingServices = services) }
            }
        }
        scope.launch {
            nsdDiscovery.isDiscovering.collect { active ->
                _status.update { it.copy(isDiscovering = active) }
            }
        }
    }

    fun startDiscovery() {
        nsdDiscovery.startDiscovery()
    }

    fun stopDiscovery() {
        nsdDiscovery.stopDiscovery()
    }

    fun getSyncClient(): AdbSyncClient? = syncClient

    fun getShellSession(): AdbShellSession? = shellSession

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> = stateMutex.withLock {
        val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
        _status.update { it.copy(state = AdbConnectionState.PAIRING, lastError = null) }
        appendLog(DiagnosticLevel.INFO, "Pair", "Starting SPAKE2 TLS pairing with $cleanHost:$port (code redacted)")

        val result = pairingClient.pair(cleanHost, port, pairingCode)
        if (result.isSuccess) {
            preferences.savePairingSuccess(cleanHost)
            _status.update {
                it.copy(
                    state = AdbConnectionState.WAITING_FOR_AUTHORIZATION,
                    isPaired = true,
                    endpointHost = cleanHost,
                    lastError = null
                )
            }
            appendLog(DiagnosticLevel.INFO, "Pair", "Pairing succeeded; ADB RSA key trusted by device")
            nsdDiscovery.startDiscovery()
        } else {
            val err = result.exceptionOrNull()
            val mapped = XplorError.pairingFailed(err?.message)
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = mapped) }
            appendLog(DiagnosticLevel.ERROR, "Pair", "Pairing failed: ${err?.message}")
        }
        result
    }

    suspend fun connectToDiscoveredOrSaved(manualPort: Int? = null): Result<Unit> {
        val discoveredPort = _status.value.discoveredConnectServices.firstOrNull { it.isValidatedLocal }?.port
        val savedPort = _status.value.endpointPort.takeIf { it > 0 }
        val targetPort = manualPort?.takeIf { it > 0 } ?: discoveredPort ?: savedPort
        if (targetPort == null) {
            val err = XplorError.wirelessDebuggingDisabled("No _adb-tls-connect._tcp endpoint resolved")
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = err) }
            appendLog(DiagnosticLevel.WARN, "Connect", "No connect port discovered or saved")
            return Result.failure(IllegalStateException(err.message))
        }
        val host = _status.value.discoveredConnectServices.firstOrNull { it.port == targetPort }?.host
            ?: _status.value.endpointHost.ifBlank { "127.0.0.1" }
        return connect(host, targetPort, useTls = true)
    }

    suspend fun connect(host: String, port: Int, useTls: Boolean = true): Result<Unit> = stateMutex.withLock {
        val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
        disconnectInternal(newState = AdbConnectionState.CONNECTING)
        _status.update {
            it.copy(
                state = AdbConnectionState.CONNECTING,
                endpointHost = cleanHost,
                endpointPort = port,
                lastError = null
            )
        }
        appendLog(DiagnosticLevel.INFO, "Connect", "Connecting to $cleanHost:$port (TLS=$useTls)")

        val client = AdbProtocolClient(
            keyManager = keyManager,
            onLog = ::appendLog,
            onDisconnect = { cause -> handleUnexpectedDisconnect(cause) }
        )
        val cnxnResult = client.connect(cleanHost, port, useTls)
        if (cnxnResult.isFailure) {
            val ex = cnxnResult.exceptionOrNull()
            val mapped = when {
                ex is ConnectException -> XplorError.connectionRefused(cleanHost, port, ex.message)
                ex?.message?.contains("port", ignoreCase = true) == true -> XplorError.portChanged(ex.message)
                else -> XplorError.connectionRefused(cleanHost, port, ex?.message)
            }
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = mapped) }
            appendLog(DiagnosticLevel.ERROR, "Connect", "Connection failed: ${ex?.message}")
            return Result.failure(ex ?: IllegalStateException(mapped.message))
        }

        protocolClient = client
        syncClient = AdbSyncClient(client)
        val session = AdbShellSession(client, ::appendLog)
        shellSession = session

        _status.update { it.copy(state = AdbConnectionState.CONNECTED) }

        val started = session.ensureStarted()
        if (started.isFailure) {
            val mapped = XplorError.shellTerminated(started.exceptionOrNull()?.message)
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = mapped) }
            disconnectInternal(AdbConnectionState.ERROR)
            return Result.failure(started.exceptionOrNull() ?: IllegalStateException(mapped.message))
        }

        // Step 9 & 10: Verify real shell identity (id) and directory access
        val verify = verifyShellAndPermissions(session)
        if (verify.isFailure) {
            val mapped = XplorError.shellTerminated(verify.exceptionOrNull()?.message)
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = mapped) }
            disconnectInternal(AdbConnectionState.ERROR)
            return Result.failure(verify.exceptionOrNull() ?: IllegalStateException(mapped.message))
        }

        val info = verify.getOrThrow()
        preferences.saveConnectionSuccess(cleanHost, port, info.uidLine, info.androidRelease)
        _status.update {
            it.copy(
                state = AdbConnectionState.SHELL_READY,
                isPaired = true,
                shellUid = info.uidLine,
                androidVersion = info.androidRelease,
                androidDataAccessible = info.dataAccessible,
                androidObbAccessible = info.obbAccessible,
                lastConnectedMillis = System.currentTimeMillis(),
                persistentShellActive = true,
                lastError = null
            )
        }
        startMonitorLoop()
        appendLog(
            DiagnosticLevel.INFO,
            "Verify",
            "Shell verified (${info.uidLine}); Android/data=${info.dataAccessible}, Android/obb=${info.obbAccessible}"
        )
        return Result.success(Unit)
    }

    suspend fun reconnect(): Result<Unit> {
        _status.update { it.copy(state = AdbConnectionState.RECONNECTING, lastError = null) }
        nsdDiscovery.startDiscovery()
        delay(600)
        return connectToDiscoveredOrSaved()
    }

    suspend fun disconnect() = stateMutex.withLock {
        disconnectInternal(AdbConnectionState.DISCONNECTED)
        appendLog(DiagnosticLevel.INFO, "ADB", "Disconnected by user")
    }

    suspend fun resetConnectionAndKeys() = stateMutex.withLock {
        disconnectInternal(AdbConnectionState.DISCONNECTED)
        keyManager.resetKeys()
        preferences.clearPairingMetadata()
        _status.update {
            it.copy(
                isPaired = false,
                shellUid = "",
                endpointPort = 0,
                androidDataAccessible = false,
                androidObbAccessible = false,
                lastConnectedMillis = 0L,
                lastError = null
            )
        }
        appendLog(DiagnosticLevel.INFO, "ADB", "Cleared RSA keys and stored pairing metadata")
    }

    suspend fun runDiagnostics(): AdbStatusSnapshot {
        appendLog(DiagnosticLevel.INFO, "Diagnostics", "Running ADB bridge self-check...")
        val nativeCap = detectNativeCapability()
        val session = shellSession
        if (session == null || !session.isActive) {
            _status.update { it.copy(nativeCapability = nativeCap) }
            appendLog(DiagnosticLevel.INFO, "Diagnostics", "Engine ready (${nativeCap.engineModeLabel}), currently disconnected")
            return _status.value
        }
        val verify = verifyShellAndPermissions(session)
        verify.onSuccess { info ->
            _status.update {
                it.copy(
                    state = AdbConnectionState.SHELL_READY,
                    shellUid = info.uidLine,
                    androidVersion = info.androidRelease,
                    androidDataAccessible = info.dataAccessible,
                    androidObbAccessible = info.obbAccessible,
                    nativeCapability = nativeCap,
                    persistentShellActive = true
                )
            }
            appendLog(DiagnosticLevel.INFO, "Diagnostics", "Self-check passed: ${info.uidLine}")
        }.onFailure { err ->
            val mapped = XplorError.shellTerminated(err.message)
            _status.update { it.copy(state = AdbConnectionState.ERROR, lastError = mapped, persistentShellActive = false) }
            appendLog(DiagnosticLevel.ERROR, "Diagnostics", "Self-check failed: ${err.message}")
        }
        return _status.value
    }

    suspend fun executeShellCommand(command: String, timeoutMs: Long = 20_000L): Result<AdbCommandResult> {
        val session = shellSession ?: return Result.failure(IllegalStateException("ADB shell is not connected"))
        return session.execute(command, timeoutMs)
    }

    private fun disconnectInternal(newState: AdbConnectionState) {
        monitorJob?.cancel()
        monitorJob = null
        runCatching { shellSession?.close() }
        runCatching { protocolClient?.close() }
        shellSession = null
        syncClient = null
        protocolClient = null
        _status.update {
            it.copy(
                state = newState,
                persistentShellActive = false,
                androidDataAccessible = false,
                androidObbAccessible = false
            )
        }
    }

    private fun startMonitorLoop() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                delay(12_000)
                val current = _status.value.state
                if (current != AdbConnectionState.SHELL_READY) break
                val session = shellSession
                if (session == null || !session.isActive) {
                    handleUnexpectedDisconnect(IllegalStateException("Shell session became inactive"))
                    break
                }
            }
        }
    }

    private fun handleUnexpectedDisconnect(cause: Throwable?) {
        val prev = _status.value.state
        if (prev == AdbConnectionState.DISCONNECTED || prev == AdbConnectionState.CONNECTING) return
        appendLog(DiagnosticLevel.WARN, "ADB", "Connection lost: ${cause?.message ?: "socket closed"}")
        val mapped = XplorError.shellTerminated(cause?.message)
        _status.update {
            it.copy(
                state = AdbConnectionState.ERROR,
                persistentShellActive = false,
                androidDataAccessible = false,
                androidObbAccessible = false,
                lastError = mapped
            )
        }
    }

    private data class VerifiedShellInfo(
        val uidLine: String,
        val androidRelease: String,
        val dataAccessible: Boolean,
        val obbAccessible: Boolean
    )

    private suspend fun verifyShellAndPermissions(session: AdbShellSession): Result<VerifiedShellInfo> {
        val cmd = buildString {
            append("id; ")
            append("echo __VER__\$(getprop ro.build.version.release); ")
            append("ls -d ").append(PathUtils.escapePosixArg(PathUtils.ANDROID_DATA_DIR)).append(" >/dev/null 2>&1 && echo __DATA_OK__ || echo __DATA_DENIED__; ")
            append("ls -d ").append(PathUtils.escapePosixArg(PathUtils.ANDROID_OBB_DIR)).append(" >/dev/null 2>&1 && echo __OBB_OK__ || echo __OBB_DENIED__")
        }
        val res = session.execute(cmd, timeoutMs = 10_000L)
        if (res.isFailure) return Result.failure(res.exceptionOrNull()!!)
        val out = res.getOrThrow().stdout
        if (!out.contains("uid=")) {
            return Result.failure(IllegalStateException("Shell identity verification failed: missing uid output"))
        }
        val uidLine = out.lineSequence().firstOrNull { it.contains("uid=") }?.trim() ?: "uid=unknown"
        val ver = out.lineSequence().firstOrNull { it.startsWith("__VER__") }?.removePrefix("__VER__")?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { "Android $it" }
            ?: "Android ${Build.VERSION.RELEASE}"
        val dataOk = out.contains("__DATA_OK__")
        val obbOk = out.contains("__OBB_OK__")
        return Result.success(VerifiedShellInfo(uidLine, ver, dataOk, obbOk))
    }

    private fun detectNativeCapability(): NativeAdbCapability {
        val abis = Build.SUPPORTED_ABIS.toList()
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val nativeBinary = File(nativeDir, "libadb.so").exists()
        val mode = if (nativeBinary) {
            "Pure-Kotlin Direct TLS/ADB + Native libadb.so"
        } else {
            "Self-Contained Pure-Kotlin Direct TLS/ADB Engine"
        }
        return NativeAdbCapability(
            supportedAbis = abis,
            nativeLibDir = nativeDir,
            nativeAdbBinaryFound = nativeBinary,
            engineModeLabel = mode
        )
    }

    private fun appendLog(level: DiagnosticLevel, tag: String, rawMessage: String) {
        // Security guardrail: never allow 6-digit pairing codes or private key blobs in logs
        val safeMsg = rawMessage.replace(Regex("\\b\\d{6}\\b"), "******")
        val entry = AdbDiagnosticLogEntry(
            timestampMillis = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = safeMsg
        )
        _logs.update { (listOf(entry) + it).take(120) }
    }
}
