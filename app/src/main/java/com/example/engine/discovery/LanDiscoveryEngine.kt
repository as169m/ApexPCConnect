package com.example.engine.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.example.core.protocol.ProtocolConstants
import com.example.core.security.DevicePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

data class DiscoveredDevice(
    val deviceId: String,
    val displayName: String,
    val platform: DevicePlatform,
    val host: String,
    val port: Int,
    val protocolVersion: Int,
    val fingerprintPrefix: String,
    val discoveryMethod: String,
    val lastSeenAt: Long = System.currentTimeMillis()
)

data class DiscoveryStatus(
    val isScanning: Boolean = false,
    val isAdvertising: Boolean = false,
    val nsdAvailable: Boolean = false,
    val udpListenerActive: Boolean = false,
    val lastError: String? = null
)

/**
 * Local-network peer discovery via Android NsdManager (_apexconnect._tcp.)
 * plus bounded LAN-only UDP announcement fallback on port 51422.
 * Never includes secrets or personal data in discovery payloads.
 */
class LanDiscoveryEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val nsdManager: NsdManager? = runCatching {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }.getOrNull()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private val _status = MutableStateFlow(DiscoveryStatus(nsdAvailable = nsdManager != null))
    val status: StateFlow<DiscoveryStatus> = _status.asStateFlow()

    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null
    private var udpListenJob: Job? = null
    private var udpBeaconJob: Job? = null
    private var localDeviceId: String = ""

    fun startDiscovery(
        myDeviceId: String,
        myDisplayName: String,
        myFingerprintPrefix: String,
        controlPort: Int = ProtocolConstants.DEFAULT_CONTROL_PORT,
        advertiseSelf: Boolean = true
    ) {
        localDeviceId = myDeviceId
        stopDiscovery()

        startNsdDiscovery()
        if (advertiseSelf) {
            registerNsdService(myDeviceId, myDisplayName, myFingerprintPrefix, controlPort)
        }
        startUdpDiscoveryListener()
        startPeriodicUdpProbe(myDeviceId, myDisplayName, myFingerprintPrefix, controlPort, advertiseSelf)
    }

    fun sendManualProbe(
        myDeviceId: String,
        myDisplayName: String,
        myFingerprintPrefix: String,
        controlPort: Int = ProtocolConstants.DEFAULT_CONTROL_PORT
    ) {
        broadcastUdpPresence(myDeviceId, myDisplayName, myFingerprintPrefix, controlPort, isProbe = true)
    }

    fun stopDiscovery() {
        nsdDiscoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        nsdDiscoveryListener = null

        nsdRegistrationListener?.let { listener ->
            runCatching { nsdManager?.unregisterService(listener) }
        }
        nsdRegistrationListener = null

        udpListenJob?.cancel()
        udpListenJob = null

        udpBeaconJob?.cancel()
        udpBeaconJob = null

        _status.update {
            it.copy(isScanning = false, isAdvertising = false, udpListenerActive = false)
        }
    }

    private fun startNsdDiscovery() {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _status.update { it.copy(isScanning = true, lastError = null) }
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains(ProtocolConstants.SERVICE_TYPE_NO_DOT)) return
                runCatching {
                    @Suppress("DEPRECATION")
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = resolved.host?.hostAddress ?: return
                            val attrs = resolved.attributes
                            val peerId = attrs["id"]?.toString(Charsets.UTF_8) ?: resolved.serviceName
                            if (peerId == localDeviceId) return
                            val platformStr = attrs["platform"]?.toString(Charsets.UTF_8) ?: "WINDOWS"
                            val fp = attrs["fp"]?.toString(Charsets.UTF_8) ?: "UNVERIFIED"
                            val version = attrs["v"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 1
                            upsertDiscovered(
                                DiscoveredDevice(
                                    deviceId = peerId,
                                    displayName = attrs["name"]?.toString(Charsets.UTF_8) ?: resolved.serviceName,
                                    platform = DevicePlatform.fromString(platformStr),
                                    host = host,
                                    port = resolved.port,
                                    protocolVersion = version,
                                    fingerprintPrefix = fp,
                                    discoveryMethod = "mDNS / NSD"
                                )
                            )
                        }
                    })
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discoveredDevices.update { list -> list.filterNot { it.displayName == service.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _status.update { it.copy(isScanning = false) }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _status.update { it.copy(isScanning = false, lastError = "NSD discovery failed (code $errorCode)") }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        nsdDiscoveryListener = listener
        runCatching {
            manager.discoverServices(ProtocolConstants.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            _status.update { it.copy(lastError = "NSD unavailable: ${err.message}") }
        }
    }

    private fun registerNsdService(
        deviceId: String,
        displayName: String,
        fingerprintPrefix: String,
        port: Int
    ) {
        val manager = nsdManager ?: return
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "ApexConnect-${deviceId.take(8)}"
            serviceType = ProtocolConstants.SERVICE_TYPE
            setPort(port)
            setAttribute("v", ProtocolConstants.PROTOCOL_VERSION.toString())
            setAttribute("id", deviceId)
            setAttribute("name", displayName.take(40))
            setAttribute("platform", "ANDROID")
            setAttribute("fp", fingerprintPrefix.take(23))
        }
        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                _status.update { it.copy(isAdvertising = true) }
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                _status.update { it.copy(isAdvertising = false) }
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                _status.update { it.copy(isAdvertising = false) }
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdRegistrationListener = regListener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
        }
    }

    private fun startPeriodicUdpProbe(
        deviceId: String,
        displayName: String,
        fingerprintPrefix: String,
        controlPort: Int,
        advertiseSelf: Boolean
    ) {
        udpBeaconJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                broadcastUdpPresence(
                    deviceId = deviceId,
                    displayName = displayName,
                    fingerprintPrefix = fingerprintPrefix,
                    controlPort = controlPort,
                    isProbe = !advertiseSelf
                )
                kotlinx.coroutines.delay(5_000L)
            }
        }
    }

    private fun startUdpDiscoveryListener() {
        udpListenJob = scope.launch(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ProtocolConstants.DEFAULT_DISCOVERY_UDP_PORT))
                    soTimeout = 3000
                }
                _status.update { it.copy(udpListenerActive = true, isScanning = true) }
                val buffer = ByteArray(4096)
                while (isActive) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        parseUdpBeacon(text, packet.address?.hostAddress ?: continue)?.let { found ->
                            if (found.deviceId != localDeviceId) {
                                upsertDiscovered(found)
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // Normal receive poll timeout
                    }
                }
            } catch (_: Exception) {
                _status.update { it.copy(udpListenerActive = false) }
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    private fun broadcastUdpPresence(
        deviceId: String,
        displayName: String,
        fingerprintPrefix: String,
        controlPort: Int,
        isProbe: Boolean = false
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("service", ProtocolConstants.SERVICE_TYPE_NO_DOT)
                    put("v", ProtocolConstants.PROTOCOL_VERSION)
                    put("id", deviceId)
                    put("name", displayName.take(40))
                    put("platform", "ANDROID")
                    put("port", controlPort)
                    put("fp", fingerprintPrefix.take(23))
                    put("probe", isProbe)
                }.toString().toByteArray(Charsets.UTF_8)

                val targets = linkedSetOf<InetAddress>()
                runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
                runCatching {
                    val ifaces = java.net.NetworkInterface.getNetworkInterfaces()
                    while (ifaces != null && ifaces.hasMoreElements()) {
                        val iface = ifaces.nextElement()
                        if (!iface.isUp || iface.isLoopback) continue
                        for (addr in iface.interfaceAddresses) {
                            val bcast = addr.broadcast
                            if (bcast is java.net.Inet4Address) {
                                targets.add(bcast)
                            }
                        }
                    }
                }

                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    for (target in targets) {
                        runCatching {
                            val packet = DatagramPacket(
                                payload,
                                payload.size,
                                target,
                                ProtocolConstants.DEFAULT_DISCOVERY_UDP_PORT
                            )
                            sock.send(packet)
                        }
                    }
                }
            }
        }
    }

    private fun parseUdpBeacon(raw: String, sourceHost: String): DiscoveredDevice? {
        return runCatching {
            val json = JSONObject(raw)
            if (json.optString("service") != ProtocolConstants.SERVICE_TYPE_NO_DOT) return null
            val peerId = json.optString("id", "")
            if (peerId.length < 8) return null
            val port = json.optInt("port", ProtocolConstants.DEFAULT_CONTROL_PORT)
            if (port !in 1..65535) return null
            val advertisedHost = json.optString("host", "").takeIf { it.isNotBlank() && it != "0.0.0.0" && it != "127.0.0.1" }
            val fullFp = json.optString("fullFp", "").takeIf { it.length >= 32 }
            DiscoveredDevice(
                deviceId = peerId,
                displayName = json.optString("name", "Apex Peer"),
                platform = DevicePlatform.fromString(json.optString("platform", "WINDOWS")),
                host = advertisedHost ?: sourceHost,
                port = port,
                protocolVersion = json.optInt("v", 1),
                fingerprintPrefix = fullFp ?: json.optString("fp", "UNVERIFIED"),
                discoveryMethod = "LAN UDP Discovery"
            )
        }.getOrNull()
    }

    private fun upsertDiscovered(device: DiscoveredDevice) {
        _discoveredDevices.update { current ->
            val filtered = current.filterNot { it.deviceId == device.deviceId }
            (listOf(device) + filtered).sortedByDescending { it.lastSeenAt }
        }
    }
}
