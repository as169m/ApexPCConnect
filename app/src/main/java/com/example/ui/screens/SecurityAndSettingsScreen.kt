package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.protocol.ProtocolConstants
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.FingerprintCodeBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatTimestamp
import com.example.ui.components.severityColor
import com.example.ui.theme.ApexConnected
import com.example.ui.theme.ApexDisconnected
import com.example.ui.theme.ApexThemePreset
import com.example.ui.theme.ApexWarning

@Composable
fun SecurityAndSettingsScreen(
    state: ApexUiState,
    onCopyText: (String, String) -> Unit,
    onActivateEmergencyStop: () -> Unit,
    onResumeEmergencyStop: () -> Unit,
    onRunDiagnostics: (String?, String) -> Unit,
    onSelectTheme: (ApexThemePreset) -> Unit,
    onSetDiscoverable: (Boolean) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetClipboardHistory: (Boolean) -> Unit,
    onSetAutoRedact: (Boolean) -> Unit,
    onSetNotificationMirror: (Boolean) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("security_screen")
    ) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Security & Audit") },
                modifier = Modifier.testTag("tab_security_audit")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Diagnostics") },
                modifier = Modifier.testTag("tab_diagnostics")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Privacy & Themes") },
                modifier = Modifier.testTag("tab_privacy_themes")
            )
        }

        when (selectedTab) {
            0 -> SecurityDashboardTab(state, onCopyText, onActivateEmergencyStop, onResumeEmergencyStop)
            1 -> DiagnosticsTab(state, onRunDiagnostics)
            else -> PrivacyAndThemesTab(
                state = state,
                onSelectTheme = onSelectTheme,
                onSetDiscoverable = onSetDiscoverable,
                onSetWifiOnly = onSetWifiOnly,
                onSetClipboardHistory = onSetClipboardHistory,
                onSetAutoRedact = onSetAutoRedact,
                onSetNotificationMirror = onSetNotificationMirror
            )
        }
    }
}

@Composable
private fun SecurityDashboardTab(
    state: ApexUiState,
    onCopyText: (String, String) -> Unit,
    onActivateEmergencyStop: () -> Unit,
    onResumeEmergencyStop: () -> Unit
) {
    val me = state.localDevice
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Local Device Identity", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(
                        label = if (state.hardwareBackedKeystore) "Android Keystore" else "EC P-256 Active",
                        color = ApexConnected
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${me?.displayName ?: "Initializing…"} • Protocol v${me?.protocolVersion ?: 1}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                FingerprintCodeBox(
                    label = "Device UUID",
                    value = me?.deviceId ?: "Generating…"
                )
                Spacer(Modifier.height(8.dp))
                FingerprintCodeBox(
                    label = "SHA-256 Public Identity Fingerprint (Never Private Key)",
                    value = me?.fingerprint ?: "Generating…"
                )
                if (me != null) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { onCopyText("Device Fingerprint", me.fingerprint) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Public Fingerprint")
                    }
                }
            }
        }

        item {
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Emergency Stop Control", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Immediately disconnects peers, revokes active remote input, and pauses all file transfers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    if (state.preferences.emergencyStopActive) {
                        Button(
                            onClick = onResumeEmergencyStop,
                            colors = ButtonDefaults.buttonColors(containerColor = ApexConnected)
                        ) { Text("Resume") }
                    } else {
                        Button(
                            onClick = onActivateEmergencyStop,
                            colors = ButtonDefaults.buttonColors(containerColor = ApexDisconnected, contentColor = Color.White)
                        ) {
                            Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop All")
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Security Audit Log (${state.securityEvents.size})",
                subtitle = "Actual local authentication, capability, and redaction events"
            )
        }

        items(state.securityEvents, key = { it.id }) { event ->
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(event.eventType, severityColor(event.severity))
                    Text(
                        text = formatTimestamp(event.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(event.summary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun DiagnosticsTab(
    state: ApexUiState,
    onRunDiagnostics: (String?, String) -> Unit
) {
    var probeHost by remember { mutableStateOf(state.pairedDevices.firstOrNull()?.lastAddress ?: "") }
    var probePort by remember { mutableStateOf(ProtocolConstants.DEFAULT_CONTROL_PORT.toString()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.NetworkCheck, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("LAN & Protocol Diagnostics", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Verifies local LAN interface, Android NSD (_apexconnect._tcp.), loopback TCP v1 framing + ECDSA identity, and optional Windows PC TCP port reachability.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = probeHost,
                        onValueChange = { probeHost = it },
                        label = { Text("Optional PC LAN IP Probe") },
                        placeholder = { Text("192.168.1.42") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = probePort,
                        onValueChange = { probePort = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { onRunDiagnostics(probeHost.ifBlank { null }, probePort) },
                    enabled = !state.isRunningDiagnostics,
                    modifier = Modifier.testTag("run_diagnostics_button")
                ) {
                    if (state.isRunningDiagnostics) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Running Checks…")
                    } else {
                        Text("Run Diagnostic Suite")
                    }
                }
            }
        }

        items(state.diagnostics) { check ->
            ApexSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (check.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
                        contentDescription = if (check.passed) "Passed" else "Failed",
                        tint = if (check.passed) ApexConnected else ApexDisconnected
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(check.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = check.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            ApexSurfaceCard {
                Text("Troubleshooting & OnePlus OxygenOS Checklist", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "• Ensure phone & Windows PC are on the same LAN subnet (not Guest Wi-Fi with AP isolation).\n" +
                        "• Allow TCP 51420–51421 and UDP 51422 in Windows Firewall on the Private network profile only.\n" +
                        "• On OnePlus OxygenOS (Nord CE 2), allow background activity only if you want persistent LAN discovery while screen is off; Android Doze may still suspend idle sockets.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrivacyAndThemesTab(
    state: ApexUiState,
    onSelectTheme: (ApexThemePreset) -> Unit,
    onSetDiscoverable: (Boolean) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetClipboardHistory: (Boolean) -> Unit,
    onSetAutoRedact: (Boolean) -> Unit,
    onSetNotificationMirror: (Boolean) -> Unit
) {
    val prefs = state.preferences
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Apex Theme Engine", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ApexThemePreset.entries.forEach { preset ->
                        val selected = prefs.themePreset == preset
                        Surface(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onSelectTheme(preset) }
                                .testTag("theme_${preset.id}"),
                            color = preset.surface,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) preset.primary else preset.outline
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(preset.primary)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = preset.onBackground
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            ApexSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Security, contentDescription = null, tint = ApexConnected)
                    Spacer(Modifier.width(8.dp))
                    Text("Privacy & Transport Controls", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                PrivacyToggleRow(
                    title = "Discoverable on Local Wi-Fi",
                    subtitle = "Advertise _apexconnect._tcp. identity fingerprint prefix on LAN",
                    checked = prefs.discoverableOnLan,
                    onCheckedChange = onSetDiscoverable
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PrivacyToggleRow(
                    title = "Wi-Fi / Unmetered Transfers Only",
                    subtitle = "Prevent large file transfers over metered connections",
                    checked = prefs.wifiOnlyTransfers,
                    onCheckedChange = onSetWifiOnly
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PrivacyToggleRow(
                    title = "Auto-Redact Sensitive Clipboard",
                    subtitle = "Block OTP codes, SSH keys, API keys, and JWT tokens from sync & history",
                    checked = prefs.autoRedactSensitiveClipboard,
                    onCheckedChange = onSetAutoRedact
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PrivacyToggleRow(
                    title = "Local Clipboard History",
                    subtitle = "Store non-sensitive clips locally in Room SQLite",
                    checked = prefs.clipboardHistoryEnabled,
                    onCheckedChange = onSetClipboardHistory
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PrivacyToggleRow(
                    title = "Notification Mirroring Ready",
                    subtitle = "Excludes OTPs, banking, and password managers by default",
                    checked = prefs.notificationMirrorEnabled,
                    onCheckedChange = onSetNotificationMirror
                )
            }
        }

        item {
            ApexSurfaceCard {
                Text("About Apex Connect", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Protocol Version 1 • Local-First P2P Architecture • Zero Cloud Accounts • Zero Telemetry SDKs • Compatible with Apex Connect Desktop (.NET 8 WPF).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
