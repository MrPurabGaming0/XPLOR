package com.example.core.adb

import com.example.core.common.XplorError

enum class AdbConnectionState {
    DISCONNECTED,
    WAITING_FOR_AUTHORIZATION,
    PAIRING,
    CONNECTING,
    CONNECTED,
    SHELL_READY,
    RECONNECTING,
    ERROR
}

enum class AdbServiceKind {
    TLS_CONNECT,
    TLS_PAIRING
}

data class AdbDiscoveredService(
    val serviceName: String,
    val kind: AdbServiceKind,
    val host: String,
    val port: Int,
    val isValidatedLocal: Boolean,
    val networkInterfaceName: String
)

enum class DiagnosticLevel {
    INFO,
    WARN,
    ERROR
}

data class AdbDiagnosticLogEntry(
    val timestampMillis: Long,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String
)

data class AdbCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMillis: Long
)

data class NativeAdbCapability(
    val supportedAbis: List<String>,
    val nativeLibDir: String,
    val nativeAdbBinaryFound: Boolean,
    val engineModeLabel: String
)

data class AdbStatusSnapshot(
    val state: AdbConnectionState = AdbConnectionState.DISCONNECTED,
    val isPaired: Boolean = false,
    val shellUid: String = "",
    val endpointHost: String = "127.0.0.1",
    val endpointPort: Int = 0,
    val androidVersion: String = "",
    val androidDataAccessible: Boolean = false,
    val androidObbAccessible: Boolean = false,
    val lastConnectedMillis: Long = 0L,
    val discoveredConnectServices: List<AdbDiscoveredService> = emptyList(),
    val discoveredPairingServices: List<AdbDiscoveredService> = emptyList(),
    val isDiscovering: Boolean = false,
    val nativeCapability: NativeAdbCapability? = null,
    val lastError: XplorError? = null,
    val persistentShellActive: Boolean = false
) {
    val isReadyForRestrictedFiles: Boolean
        get() = state == AdbConnectionState.SHELL_READY
}
