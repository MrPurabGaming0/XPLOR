package com.example.feature.adb

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.XplorContainer
import com.example.core.adb.AdbConnectionState
import com.example.core.adb.AdbDiagnosticLogEntry
import com.example.core.adb.AdbStatusSnapshot
import com.example.core.service.XplorForegroundService
import com.example.core.storage.AdbMetadataState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AdbUiState(
    val pairingPortInput: String = "",
    val pairingCodeInput: String = "",
    val connectPortInput: String = "",
    val hostInput: String = "127.0.0.1",
    val isBusy: Boolean = false,
    val statusBanner: String? = null
)

class AdbViewModel(
    application: Application,
    private val container: XplorContainer
) : AndroidViewModel(application) {

    val status: StateFlow<AdbStatusSnapshot> = container.adbEngine.status
    val logs: StateFlow<List<AdbDiagnosticLogEntry>> = container.adbEngine.logs
    val metadata: StateFlow<AdbMetadataState> = container.preferences.adbMetadata
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AdbMetadataState())

    private val _uiState = MutableStateFlow(AdbUiState())
    val uiState: StateFlow<AdbUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            metadata.collect { meta ->
                if (_uiState.value.connectPortInput.isEmpty() && meta.lastPort > 0) {
                    _uiState.update { it.copy(connectPortInput = meta.lastPort.toString(), hostInput = meta.lastHost) }
                }
            }
        }
        viewModelScope.launch {
            status.collect { snap ->
                val discoveredConnect = snap.discoveredConnectServices.firstOrNull { it.isValidatedLocal }
                if (discoveredConnect != null && _uiState.value.connectPortInput != discoveredConnect.port.toString()) {
                    _uiState.update { it.copy(connectPortInput = discoveredConnect.port.toString(), hostInput = discoveredConnect.host) }
                }
                val discoveredPair = snap.discoveredPairingServices.firstOrNull { it.isValidatedLocal }
                if (discoveredPair != null && _uiState.value.pairingPortInput.isEmpty()) {
                    _uiState.update { it.copy(pairingPortInput = discoveredPair.port.toString()) }
                }
            }
        }
    }

    fun startDiscovery() = container.adbEngine.startDiscovery()
    fun stopDiscovery() = container.adbEngine.stopDiscovery()

    fun updatePairingPort(v: String) = _uiState.update { it.copy(pairingPortInput = v.filter { ch -> ch.isDigit() }.take(5)) }
    fun updatePairingCode(v: String) = _uiState.update { it.copy(pairingCodeInput = v.filter { ch -> ch.isDigit() }.take(6)) }
    fun updateConnectPort(v: String) = _uiState.update { it.copy(connectPortInput = v.filter { ch -> ch.isDigit() }.take(5)) }
    fun updateHost(v: String) = _uiState.update { it.copy(hostInput = v) }

    fun pairAndConnect() {
        val port = _uiState.value.pairingPortInput.toIntOrNull()
        val code = _uiState.value.pairingCodeInput
        val host = _uiState.value.hostInput.ifBlank { "127.0.0.1" }
        if (port == null || port !in 1..65535) {
            _uiState.update { it.copy(statusBanner = "Enter a valid pairing port (1-65535)") }
            return
        }
        if (code.length != 6) {
            _uiState.update { it.copy(statusBanner = "Enter the 6-digit Wireless Debugging pairing code") }
            return
        }
        _uiState.update { it.copy(isBusy = true, statusBanner = null) }
        viewModelScope.launch {
            val pairRes = container.adbEngine.pair(host, port, code)
            if (pairRes.isSuccess) {
                // Clear pairing code from memory/UI immediately after pairing
                _uiState.update { it.copy(pairingCodeInput = "", statusBanner = "Paired! Connecting to local ADB endpoint...") }
                val manualConnectPort = _uiState.value.connectPortInput.toIntOrNull()
                val connRes = container.adbEngine.connectToDiscoveredOrSaved(manualConnectPort)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusBanner = if (connRes.isSuccess) {
                            "ADB Shell verified and ready for Android/data & Android/obb!"
                        } else {
                            "Paired successfully. Enable Wireless Debugging and tap Connect once the connect port appears."
                        }
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusBanner = pairRes.exceptionOrNull()?.message ?: "Pairing failed"
                    )
                }
            }
        }
    }

    fun connect() {
        val port = _uiState.value.connectPortInput.toIntOrNull()
        val host = _uiState.value.hostInput.ifBlank { "127.0.0.1" }
        _uiState.update { it.copy(isBusy = true, statusBanner = null) }
        viewModelScope.launch {
            val res = if (port != null && port > 0) {
                container.adbEngine.connect(host, port, useTls = true)
            } else {
                container.adbEngine.connectToDiscoveredOrSaved()
            }
            if (res.isSuccess && metadata.value.keepForegroundService) {
                XplorForegroundService.updateOrStart(
                    getApplication(),
                    "XPLOR ADB Bridge Active",
                    "Connected to $host:${status.value.endpointPort}"
                )
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    statusBanner = if (res.isSuccess) "ADB Shell Ready" else res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun reconnect() {
        _uiState.update { it.copy(isBusy = true, statusBanner = null) }
        viewModelScope.launch {
            val res = container.adbEngine.reconnect()
            _uiState.update {
                it.copy(
                    isBusy = false,
                    statusBanner = if (res.isSuccess) "Reconnected" else res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            container.adbEngine.disconnect()
            XplorForegroundService.stop(getApplication())
            _uiState.update { it.copy(statusBanner = "Disconnected") }
        }
    }

    fun runDiagnostics() {
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val snap = container.adbEngine.runDiagnostics()
            _uiState.update {
                it.copy(
                    isBusy = false,
                    statusBanner = if (snap.state == AdbConnectionState.SHELL_READY) {
                        "Diagnostics passed (${snap.shellUid})"
                    } else {
                        "Diagnostics complete (${snap.state.name})"
                    }
                )
            }
        }
    }

    fun resetKeysAndMetadata() {
        viewModelScope.launch {
            container.adbEngine.resetConnectionAndKeys()
            _uiState.update {
                it.copy(
                    pairingPortInput = "",
                    pairingCodeInput = "",
                    connectPortInput = "",
                    statusBanner = "Cleared pairing keys and metadata"
                )
            }
        }
    }

    fun setKeepForegroundService(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setKeepForegroundService(enabled)
            if (!enabled) {
                XplorForegroundService.stop(getApplication())
            } else if (status.value.state == AdbConnectionState.SHELL_READY) {
                XplorForegroundService.updateOrStart(
                    getApplication(),
                    "XPLOR ADB Bridge Active",
                    "Local ADB session ready"
                )
            }
        }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setAutoReconnect(enabled) }
    }

    fun dismissBanner() = _uiState.update { it.copy(statusBanner = null) }
}
