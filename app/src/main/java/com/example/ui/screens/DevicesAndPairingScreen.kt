package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DevicesOther
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.database.PairedDeviceEntity
import com.example.core.protocol.ProtocolConstants
import com.example.core.security.ApexCapability
import com.example.core.security.CapabilityRisk
import com.example.core.security.DeviceCategory
import com.example.core.security.DevicePlatform
import com.example.core.security.TrustStatus
import com.example.data.PendingPairingSession
import com.example.engine.discovery.DiscoveredDevice
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FingerprintCodeBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.ApexConnected
import com.example.ui.theme.ApexDisconnected
import com.example.ui.theme.ApexWarning
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesAndPairingScreen(
    state: ApexUiState,
    onRefreshDiscovery: () -> Unit,
    onGenerateLocalInvite: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onImportInvitation: (String) -> Unit,
    onStartManualPairing: (String, String, String, String, DevicePlatform, DeviceCategory) -> Unit,
    onPairDiscovered: (DiscoveredDevice) -> Unit,
    onConfirmPairing: (Set<ApexCapability>, DeviceCategory) -> Unit,
    onCancelPairing: () -> Unit,
    onConnectDevice: (PairedDeviceEntity) -> Unit,
    onDisconnect: () -> Unit,
    onToggleCapability: (String, ApexCapability, Boolean) -> Unit,
    onRevokeTrust: (String) -> Unit,
    onForgetDevice: (String) -> Unit
) {
    var showManualDialog by remember { mutableStateOf(false) }
    var showInviteImportDialog by remember { mutableStateOf(false) }
    var editingCapabilitiesFor by remember { mutableStateOf<PairedDeviceEntity?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("devices_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Pairing Actions Header
        item {
            ApexSurfaceCard(accentGlow = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "LOCAL DISCOVERY & PAIRING",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "mDNS (_apexconnect._tcp) + Mutual SAS",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    StatusPill(
                        label = if (state.discoveryStatus.isScanning) "Scanning LAN" else "Idle",
                        color = if (state.discoveryStatus.isScanning) ApexConnected else ApexWarning
                    )
                }

                Spacer(Modifier.height(12.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRefreshDiscovery,
                        modifier = Modifier.testTag("scan_lan_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan LAN")
                    }
                    OutlinedButton(
                        onClick = { showManualDialog = true },
                        modifier = Modifier.testTag("manual_ip_button")
                    ) {
                        Icon(Icons.Filled.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Manual IP")
                    }
                    OutlinedButton(
                        onClick = { showInviteImportDialog = true },
                        modifier = Modifier.testTag("import_pairing_code_button")
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pair Invitation")
                    }
                    OutlinedButton(
                        onClick = onGenerateLocalInvite,
                        modifier = Modifier.testTag("generate_invite_button")
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Show My Invite")
                    }
                }

                state.localInvitation?.let { invite ->
                    Spacer(Modifier.height(12.dp))
                    FingerprintCodeBox(
                        label = "Short-Lived Invitation (180s TTL • Copy to Windows PC)",
                        value = invite.toJsonString()
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = { onCopyText("Apex Pairing Invitation", invite.toJsonString()) }
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Pairing Payload")
                    }
                }
            }
        }

        // Paired Devices Section
        item {
            SectionHeader(
                title = "Paired Devices (${state.pairedDevices.size})",
                subtitle = "Pinned cryptographic identities with per-device capabilities"
            )
        }

        if (state.pairedDevices.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.DevicesOther,
                    title = "No Paired Devices Yet",
                    description = "Discover a Windows PC running Apex Connect Desktop on the same LAN, paste its short-lived pairing invitation, or pair manually with its verified fingerprint.",
                    actionLabel = "Add Device Manually",
                    onAction = { showManualDialog = true }
                )
            }
        } else {
            items(state.pairedDevices, key = { it.deviceId }) { device ->
                val isConnected = state.activeSession?.peerDeviceId == device.deviceId
                val capsMap = state.capabilitiesByDevice[device.deviceId].orEmpty()
                val enabledCount = capsMap.count { it.value }
                PairedDeviceCard(
                    device = device,
                    isConnected = isConnected,
                    enabledCapabilities = enabledCount,
                    onConnect = { onConnectDevice(device) },
                    onDisconnect = onDisconnect,
                    onManageCapabilities = { editingCapabilitiesFor = device },
                    onRevoke = { onRevokeTrust(device.deviceId) },
                    onForget = { onForgetDevice(device.deviceId) }
                )
            }
        }

        // Nearby Discovered Devices (Untrusted)
        item {
            SectionHeader(
                title = "Nearby Discovered (${state.discoveredDevices.size})",
                subtitle = "Untrusted LAN peers — pairing & SAS confirmation required"
            )
        }

        if (state.discoveredDevices.isEmpty()) {
            item {
                ApexSurfaceCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Radar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Listening for _apexconnect._tcp. on local Wi-Fi",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Ensure Apex Connect Desktop is running on Windows on the same subnet (Private Firewall ports 51420–51422).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(state.discoveredDevices, key = { it.deviceId }) { found ->
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (found.platform == DevicePlatform.WINDOWS) Icons.Filled.Computer else Icons.Filled.Smartphone,
                                contentDescription = found.platform.label,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(found.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${found.platform.label} • ${found.host}:${found.port} • ${found.discoveryMethod}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "FP: ${found.fingerprintPrefix}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Button(onClick = { onPairDiscovered(found) }) {
                            Text("Pair")
                        }
                    }
                }
            }
        }
    }

    if (showManualDialog) {
        ManualPairingDialog(
            onDismiss = { showManualDialog = false },
            onSubmit = { name, host, port, fp, platform, cat ->
                showManualDialog = false
                onStartManualPairing(name, host, port, fp, platform, cat)
            }
        )
    }

    if (showInviteImportDialog) {
        ImportInvitationDialog(
            onDismiss = { showInviteImportDialog = false },
            onImport = { raw ->
                showInviteImportDialog = false
                onImportInvitation(raw)
            }
        )
    }

    state.pendingPairing?.let { pending ->
        SasPairingVerificationDialog(
            pending = pending,
            onConfirm = onConfirmPairing,
            onCancel = onCancelPairing
        )
    }

    editingCapabilitiesFor?.let { device ->
        val currentMap = state.capabilitiesByDevice[device.deviceId].orEmpty()
        CapabilityPermissionsDialog(
            device = device,
            grantedMap = currentMap,
            onToggle = { cap, granted -> onToggleCapability(device.deviceId, cap, granted) },
            onDismiss = { editingCapabilitiesFor = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairedDeviceCard(
    device: PairedDeviceEntity,
    isConnected: Boolean,
    enabledCapabilities: Int,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onManageCapabilities: () -> Unit,
    onRevoke: () -> Unit,
    onForget: () -> Unit
) {
    val trusted = device.trustStatus == TrustStatus.TRUSTED.name
    ApexSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = if (device.platform.equals("WINDOWS", true)) Icons.Filled.Computer else Icons.Filled.Smartphone,
                    contentDescription = device.platform,
                    tint = if (isConnected) ApexConnected else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(device.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${device.lastAddress}:${device.port} • v${device.protocolVersion}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            StatusPill(
                label = when {
                    !trusted -> device.trustStatus
                    isConnected -> "Connected"
                    else -> "Trusted"
                },
                color = when {
                    !trusted -> ApexDisconnected
                    isConnected -> ApexConnected
                    else -> MaterialTheme.colorScheme.primary
                }
            )
        }

        Spacer(Modifier.height(10.dp))
        FingerprintCodeBox(
            label = "Pinned Identity Fingerprint • $enabledCapabilities/${ApexCapability.entries.size} Capabilities Approved",
            value = device.fingerprint
        )

        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isConnected) {
                OutlinedButton(onClick = onDisconnect) {
                    Text("Disconnect")
                }
            } else if (trusted) {
                Button(onClick = onConnect) {
                    Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Connect")
                }
            }
            OutlinedButton(onClick = onManageCapabilities) {
                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Capabilities")
            }
            if (trusted) {
                OutlinedButton(
                    onClick = onRevoke,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ApexWarning)
                ) {
                    Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Revoke")
                }
            }
            IconButton(onClick = onForget) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Forget device",
                    tint = ApexDisconnected
                )
            }
        }
    }
}

@Composable
private fun ManualPairingDialog(
    onDismiss: () -> Unit,
    onSubmit: (String, String, String, String, DevicePlatform, DeviceCategory) -> Unit
) {
    var name by remember { mutableStateOf("Workstation PC") }
    var host by remember { mutableStateOf("192.168.1.") }
    var port by remember { mutableStateOf(ProtocolConstants.DEFAULT_CONTROL_PORT.toString()) }
    var fingerprint by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manual Verified Pairing") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter your Windows PC's LAN IP address. Apex Connect fetches the PC's signed ECDSA key live and displays a matching 6-digit SAS code on both screens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Device Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("manual_name_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("LAN IP Address") },
                        singleLine = true,
                        modifier = Modifier.weight(2f).testTag("manual_host_input")
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = fingerprint,
                    onValueChange = { fingerprint = it },
                    label = { Text("Optional Pre-Pin Fingerprint (SHA-256)") },
                    placeholder = { Text("Leave blank to verify live via 6-digit SAS") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("manual_fingerprint_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(name, host, port, fingerprint, DevicePlatform.WINDOWS, DeviceCategory.DEVELOPMENT_PC)
                },
                modifier = Modifier.testTag("manual_pair_continue_button")
            ) {
                Text("Connect & Verify SAS")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ImportInvitationDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit
) {
    var payload by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Pairing Invitation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste the short-lived JSON invitation shown by Apex Connect Desktop (expires in 180 seconds).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text("Pairing JSON Payload") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("invite_json_input")
                )
            }
        },
        confirmButton = {
            Button(onClick = { onImport(payload) }) {
                Text("Verify Invitation")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SasPairingVerificationDialog(
    pending: PendingPairingSession,
    onConfirm: (Set<ApexCapability>, DeviceCategory) -> Unit,
    onCancel: () -> Unit
) {
    var selectedCaps by remember(pending) {
        mutableStateOf(ApexCapability.entries.filter { it.defaultGrantedOnPair }.toSet())
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Verify Mutual SAS Code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Confirm that '${pending.invitation.displayName}' displays the exact same 6-digit verification code:",
                    style = MaterialTheme.typography.bodySmall
                )
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = pending.sasCode,
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(16.dp)
                    )
                }
                Text(
                    text = "Deny-by-default: only baseline read capabilities are checked. Sensitive controls remain disabled until you explicitly approve them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column {
                    listOf(
                        ApexCapability.DEVICE_INFO_READ,
                        ApexCapability.DEVICE_BATTERY_READ,
                        ApexCapability.FILE_SEND,
                        ApexCapability.FILE_RECEIVE,
                        ApexCapability.SYSTEM_METRICS_READ
                    ).forEach { cap ->
                        val checked = cap in selectedCaps
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedCaps = if (isChecked) selectedCaps + cap else selectedCaps - cap
                                }
                            )
                            Text(cap.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedCaps, pending.category) },
                modifier = Modifier.testTag("confirm_sas_pairing_button")
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Codes Match • Pair")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Reject") }
        }
    )
}

@Composable
private fun CapabilityPermissionsDialog(
    device: PairedDeviceEntity,
    grantedMap: Map<String, Boolean>,
    onToggle: (ApexCapability, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${device.displayName} Capabilities") },
        text = {
            LazyColumn(
                modifier = Modifier.height(420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(ApexCapability.entries) { cap ->
                    val enabled = grantedMap[cap.id] == true
                    val riskColor = when (cap.risk) {
                        CapabilityRisk.CRITICAL -> ApexDisconnected
                        CapabilityRisk.HIGH -> ApexWarning
                        CapabilityRisk.MEDIUM -> MaterialTheme.colorScheme.primary
                        CapabilityRisk.LOW -> ApexConnected
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(cap.displayName, style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = cap.risk.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = riskColor
                                )
                            }
                            Text(
                                text = cap.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onToggle(cap, it) }
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Done") }
        }
    )
}
