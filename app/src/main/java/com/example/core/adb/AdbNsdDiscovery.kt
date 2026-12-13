package com.example.core.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * Discovers "_adb-tls-connect._tcp" and "_adb-tls-pairing._tcp" services via Android NSD
 * and validates that resolved endpoints belong to local loopback or active device interfaces.
 */
class AdbNsdDiscovery(
    context: Context,
    private val onLog: (DiagnosticLevel, String, String) -> Unit
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val executor = Executors.newSingleThreadExecutor()

    private val _connectServices = MutableStateFlow<List<AdbDiscoveredService>>(emptyList())
    val connectServices: StateFlow<List<AdbDiscoveredService>> = _connectServices.asStateFlow()

    private val _pairingServices = MutableStateFlow<List<AdbDiscoveredService>>(emptyList())
    val pairingServices: StateFlow<List<AdbDiscoveredService>> = _pairingServices.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Synchronized
    fun startDiscovery() {
        if (_isDiscovering.value) return
        _isDiscovering.value = true
        runCatching {
            multicastLock = wifiManager?.createMulticastLock("xplor_nsd")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        startTypeDiscovery(SERVICE_TYPE_CONNECT, AdbServiceKind.TLS_CONNECT)?.let { connectListener = it }
        startTypeDiscovery(SERVICE_TYPE_PAIRING, AdbServiceKind.TLS_PAIRING)?.let { pairingListener = it }
        onLog(DiagnosticLevel.INFO, "NSD", "Started discovery for $SERVICE_TYPE_CONNECT and $SERVICE_TYPE_PAIRING")
    }

    @Synchronized
    fun stopDiscovery() {
        if (!_isDiscovering.value) return
        _isDiscovering.value = false
        connectListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        pairingListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        connectListener = null
        pairingListener = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
        onLog(DiagnosticLevel.INFO, "NSD", "Stopped NSD discovery")
    }

    private fun startTypeDiscovery(serviceType: String, kind: AdbServiceKind): NsdManager.DiscoveryListener? {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveServiceCompat(serviceInfo, kind)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                removeService(serviceInfo.serviceName, kind)
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onLog(DiagnosticLevel.WARN, "NSD", "Start discovery failed for $serviceType (code=$errorCode)")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        return runCatching {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            listener
        }.onFailure {
            onLog(DiagnosticLevel.WARN, "NSD", "Unable to start NSD listener for $serviceType: ${it.message}")
        }.getOrNull()
    }

    private fun resolveServiceCompat(serviceInfo: NsdServiceInfo, kind: AdbServiceKind) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                nsdManager.registerServiceInfoCallback(
                    serviceInfo,
                    executor,
                    object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                        override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                            val hosts = updatedInfo.hostAddresses
                            val preferred = hosts.firstOrNull { isLocalInterfaceAddress(it) } ?: hosts.firstOrNull()
                            if (preferred != null && updatedInfo.port > 0) {
                                recordResolved(updatedInfo.serviceName, kind, preferred, updatedInfo.port)
                            }
                            runCatching { nsdManager.unregisterServiceInfoCallback(this) }
                        }
                        override fun onServiceLost() {
                            removeService(serviceInfo.serviceName, kind)
                        }
                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                )
            }.onFailure {
                resolveLegacy(serviceInfo, kind)
            }
        } else {
            resolveLegacy(serviceInfo, kind)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(serviceInfo: NsdServiceInfo, kind: AdbServiceKind) {
        runCatching {
            nsdManager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        onLog(DiagnosticLevel.WARN, "NSD", "Resolve failed for ${info.serviceName} (code=$errorCode)")
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host ?: return
                        if (info.port > 0) {
                            recordResolved(info.serviceName, kind, host, info.port)
                        }
                    }
                }
            )
        }
    }

    private fun recordResolved(name: String, kind: AdbServiceKind, address: InetAddress, port: Int) {
        val ifaceName = findLocalInterfaceName(address)
        val isLocal = address.isLoopbackAddress || ifaceName != null
        val hostString = if (isLocal) "127.0.0.1" else (address.hostAddress ?: return)
        val item = AdbDiscoveredService(
            serviceName = name,
            kind = kind,
            host = hostString,
            port = port,
            isValidatedLocal = isLocal,
            networkInterfaceName = ifaceName ?: if (address.isLoopbackAddress) "lo" else "external"
        )
        if (!isLocal) {
            onLog(DiagnosticLevel.WARN, "NSD", "Ignored non-local endpoint $name on port $port")
            return
        }
        onLog(DiagnosticLevel.INFO, "NSD", "Validated local $kind endpoint $hostString:$port ($ifaceName)")
        val targetFlow = if (kind == AdbServiceKind.TLS_CONNECT) _connectServices else _pairingServices
        targetFlow.value = (targetFlow.value.filterNot { it.serviceName == name } + item)
            .sortedByDescending { it.isValidatedLocal }
    }

    private fun removeService(name: String, kind: AdbServiceKind) {
        val targetFlow = if (kind == AdbServiceKind.TLS_CONNECT) _connectServices else _pairingServices
        targetFlow.value = targetFlow.value.filterNot { it.serviceName == name }
    }

    private fun isLocalInterfaceAddress(address: InetAddress): Boolean {
        return address.isLoopbackAddress || findLocalInterfaceName(address) != null
    }

    private fun findLocalInterfaceName(address: InetAddress): String? {
        val targetBytes = address.address
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val local = addrs.nextElement()
                if (local.address.contentEquals(targetBytes)) {
                    return iface.name
                }
            }
        }
        return null
    }

    companion object {
        const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."
        const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    }
}
