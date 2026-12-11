package com.example.engine.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.net.Inet4Address
import java.net.NetworkInterface

data class LocalPhoneTelemetry(
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val batteryTempCelsius: Float?,
    val storageUsedBytes: Long,
    val storageTotalBytes: Long,
    val networkType: String,
    val isUnmetered: Boolean,
    val localIpv4Address: String?,
    val networkInterfaceName: String?,
    val androidVersion: String,
    val deviceModel: String
) {
    val storageFreeBytes: Long get() = (storageTotalBytes - storageUsedBytes).coerceAtLeast(0L)
    val storageUsedFraction: Float
        get() = if (storageTotalBytes > 0L) (storageUsedBytes.toFloat() / storageTotalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Windows PC telemetry received over an authenticated control session.
 * Every metric is nullable so unavailable metrics are clearly distinguished from zero values.
 */
data class RemotePcMetrics(
    val deviceId: String,
    val deviceName: String,
    val available: Boolean,
    val cpuPercent: Float? = null,
    val cpuCoreCount: Int? = null,
    val processorName: String? = null,
    val memoryUsedGb: Float? = null,
    val memoryTotalGb: Float? = null,
    val diskFreeGb: Float? = null,
    val diskTotalGb: Float? = null,
    val networkDownMbps: Float? = null,
    val networkUpMbps: Float? = null,
    val uptimeHours: Float? = null,
    val osVersion: String? = null,
    val laptopBatteryPercent: Int? = null,
    val gpuPercent: Float? = null,
    val cpuTempCelsius: Float? = null,
    val sampledAt: Long? = null
)

class DeviceTelemetryProvider(private val context: Context) {

    fun snapshot(): LocalPhoneTelemetry {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else null
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val tempCelsius = if (rawTemp != Int.MIN_VALUE && rawTemp > 0) rawTemp / 10f else null

        val (totalBytes, usedBytes) = readInternalStorage()
        val (netType, unmetered) = readNetworkSummary()
        val (ipv4, ifaceName) = readLocalLanIpv4()

        return LocalPhoneTelemetry(
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            batteryTempCelsius = tempCelsius,
            storageUsedBytes = usedBytes,
            storageTotalBytes = totalBytes,
            networkType = netType,
            isUnmetered = unmetered,
            localIpv4Address = ipv4,
            networkInterfaceName = ifaceName,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        )
    }

    private fun readInternalStorage(): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val available = stat.availableBytes
            total to (total - available).coerceAtLeast(0L)
        }.getOrDefault(0L to 0L)
    }

    private fun readNetworkSummary(): Pair<String, Boolean> {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "Unavailable" to false
            val active = cm.activeNetwork ?: return "Offline" to false
            val caps = cm.getNetworkCapabilities(active) ?: return "Offline" to false
            val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi LAN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Tunnel"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                else -> "Local Network"
            }
            type to unmetered
        }.getOrDefault("Unavailable" to false)
    }

    fun readLocalLanIpv4(): Pair<String?, String?> {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null to null
            var fallback: Pair<String, String>? = null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (iface.name.startsWith("wlan") || iface.name.startsWith("eth")) {
                            return ip to iface.name
                        }
                        if (fallback == null) fallback = ip to iface.name
                    }
                }
            }
            fallback?.first to fallback?.second
        }.getOrDefault(null to null)
    }
}
