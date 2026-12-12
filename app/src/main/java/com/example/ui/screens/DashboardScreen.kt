package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PresentToAll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.security.ApexCapability
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.EmergencyStopBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.ApexConnected
import com.example.ui.theme.ApexDisconnected
import com.example.ui.theme.ApexWarning
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun DashboardScreen(
    state: ApexUiState,
    onNavigateDevices: () -> Unit,
    onNavigateTransfers: () -> Unit,
    onNavigateRemote: () -> Unit,
    onNavigateDeveloper: () -> Unit,
    onNavigateSecurity: () -> Unit,
    onRefreshLan: () -> Unit,
    onPickFileToSend: () -> Unit,
    onSendClipboardNow: () -> Unit,
    onFindPc: () -> Unit,
    onEmergencyStop: () -> Unit,
    onResumeEmergencyStop: () -> Unit,
    onDisconnect: () -> Unit
) {
    val active = state.activeSession
    val telemetry = state.phoneTelemetry

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (state.preferences.emergencyStopActive) {
            item {
                EmergencyStopBanner(onResume = onResumeEmergencyStop)
            }
        }

        // Hero Session Status Card
        item {
            ApexSurfaceCard(accentGlow = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "APEX CONNECT",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = active?.peerDisplayName ?: "Local-First Hub Ready",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onRefreshLan,
                        modifier = Modifier.testTag("dashboard_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Refresh LAN discovery and telemetry",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (active != null) {
                        StatusPill("Authenticated • ${active.latencyMs ?: "--"}ms", ApexConnected)
                        StatusPill("${active.peerHost}:${active.peerPort}", MaterialTheme.colorScheme.primary)
                    } else {
                        StatusPill("No Active Session", ApexWarning)
                        StatusPill(telemetry?.networkType ?: "Checking LAN", MaterialTheme.colorScheme.primary)
                    }
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    text = if (active != null) {
                        "Pinned ECDSA identity verified. Protocol v1 control channel active on local network."
                    } else {
                        "${state.pairedDevices.size} paired device(s) • ${state.discoveredDevices.size} nearby discovered • Zero cloud accounts."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (active != null) {
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_disconnect_button")
                        ) {
                            Text("Disconnect")
                        }
                    } else {
                        Button(
                            onClick = onNavigateDevices,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_connect_pc_button")
                        ) {
                            Icon(Icons.Filled.Devices, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pair / Connect PC")
                        }
                    }

                    Button(
                        onClick = onEmergencyStop,
                        enabled = !state.preferences.emergencyStopActive,
                        modifier = Modifier.testTag("dashboard_emergency_stop_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ApexDisconnected,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("E-Stop")
                    }
                }
            }
        }

        // Real Local Phone & PC Telemetry Strip
        item {
            SectionHeader(
                title = "Device Health",
                subtitle = "Live Android sensors & authenticated Windows telemetry"
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TelemetryMiniCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.BatteryChargingFull,
                    title = "Phone Battery",
                    value = telemetry?.batteryPercent?.let { "$it%" } ?: "N/A",
                    detail = when {
                        telemetry == null -> "Reading…"
                        telemetry.isCharging -> "Charging"
                        telemetry.batteryTempCelsius != null -> "${telemetry.batteryTempCelsius}°C"
                        else -> "On Battery"
                    },
                    accent = ApexConnected
                )
                TelemetryMiniCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.Wifi,
                    title = "Local LAN IP",
                    value = telemetry?.localIpv4Address ?: "Offline",
                    detail = telemetry?.networkInterfaceName ?: telemetry?.networkType ?: "No interface",
                    accent = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TelemetryMiniCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.Storage,
                    title = "Phone Free",
                    value = telemetry?.let { formatBytes(it.storageFreeBytes) } ?: "--",
                    detail = telemetry?.let { "of ${formatBytes(it.storageTotalBytes)}" } ?: "",
                    accent = MaterialTheme.colorScheme.secondary
                )
                val pc = state.remotePcMetrics
                TelemetryMiniCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.Computer,
                    title = "PC Health",
                    value = if (pc?.available == true && pc.cpuPercent != null) "${pc.cpuPercent.toInt()}% CPU" else "Offline",
                    detail = if (pc?.available == true && pc.memoryUsedGb != null && pc.memoryTotalGb != null) {
                        "RAM %.1f/%.0f GB".format(pc.memoryUsedGb, pc.memoryTotalGb)
                    } else {
                        "Connect Windows PC"
                    },
                    accent = if (pc?.available == true) ApexConnected else ApexWarning
                )
            }
        }

        // Quick Actions Grid (2-column tactile cards)
        item {
            SectionHeader(
                title = "Quick Actions",
                subtitle = "Capability-gated local workstation tools"
            )
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_send_file"),
                        icon = Icons.Filled.UploadFile,
                        label = "Send File",
                        subtitle = "SAF + SHA-256",
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = onPickFileToSend
                    )
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_send_clipboard"),
                        icon = Icons.Filled.ContentPaste,
                        label = "Send Clipboard",
                        subtitle = "Secret-redacted",
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = onSendClipboardNow
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_remote_input"),
                        icon = Icons.Filled.Mouse,
                        label = "Remote Input",
                        subtitle = "Touchpad & keys",
                        accent = ApexConnected,
                        onClick = onNavigateRemote
                    )
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_presentation"),
                        icon = Icons.Filled.PresentToAll,
                        label = "Presentation",
                        subtitle = "Slides & timer",
                        accent = ApexWarning,
                        onClick = onNavigateRemote
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_dev_workspace"),
                        icon = Icons.Filled.Terminal,
                        label = "Dev Studio",
                        subtitle = "${state.workspaces.size} workspaces",
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = onNavigateDeveloper
                    )
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_find_pc"),
                        icon = Icons.Filled.NotificationsActive,
                        label = "Find PC",
                        subtitle = "Audible alert",
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = onFindPc
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_folder_sync"),
                        icon = Icons.Filled.FolderOpen,
                        label = "Folder Sync",
                        subtitle = "${state.syncJobs.size} jobs • safe",
                        accent = ApexConnected,
                        onClick = onNavigateTransfers
                    )
                    QuickActionTile(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_diagnostics"),
                        icon = Icons.Filled.Shield,
                        label = "Security & Diag",
                        subtitle = "Audit & probes",
                        accent = ApexWarning,
                        onClick = onNavigateSecurity
                    )
                }
            }
        }

        // Active Transfers & Activity Summary
        item {
            SectionHeader(
                title = "Workspace Status",
                subtitle = "Transfers, links, and local protection"
            )
            Spacer(Modifier.height(6.dp))
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Transfer Queue", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${state.transfers.size} total • ${state.transfers.count { it.status == "QUEUED" || it.status == "AWAITING_APPROVAL" }} pending",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(onClick = onNavigateTransfers) {
                        Text("Open")
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Clipboard & Link Inbox", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${state.clipboardEntries.size} clips • ${state.sharedLinks.size} links • Secret guard ${if (state.preferences.autoRedactSensitiveClipboard) "ON" else "OFF"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Filled.GppGood,
                        contentDescription = "Protected",
                        tint = ApexConnected,
                        modifier = Modifier.size(22.dp)
                    )
                }

                if (telemetry != null && telemetry.storageTotalBytes > 0L) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Phone Storage Utilization (${(telemetry.storageUsedFraction * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { telemetry.storageUsedFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = if (telemetry.storageUsedFraction > 0.85f) ApexWarning else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniCard(
    icon: ImageVector,
    title: String,
    value: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    ApexSurfaceCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accent,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
