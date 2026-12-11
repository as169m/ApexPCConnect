package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PresentToAll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.security.AllowlistedCommand
import com.example.core.security.ApexCapability
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.ApexConnected
import com.example.ui.theme.ApexDisconnected
import com.example.ui.theme.ApexWarning
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun RemoteAndMonitorScreen(
    state: ApexUiState,
    onDispatchRemote: (ApexCapability, String, Map<String, Any?>) -> Unit,
    onSetRemoteInputSession: (Boolean) -> Unit,
    onTriggerHaptic: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("remote_screen")
    ) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Touchpad & Keys") },
                modifier = Modifier.testTag("tab_remote_input")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Media & Slides") },
                modifier = Modifier.testTag("tab_presentation")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("PC Monitor") },
                modifier = Modifier.testTag("tab_pc_monitor")
            )
        }

        when (selectedTab) {
            0 -> RemoteInputTab(state, onDispatchRemote, onSetRemoteInputSession)
            1 -> MediaAndPresentationTab(state, onDispatchRemote, onTriggerHaptic)
            else -> SystemMonitorAndCommandsTab(state, onDispatchRemote)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteInputTab(
    state: ApexUiState,
    onDispatchRemote: (ApexCapability, String, Map<String, Any?>) -> Unit,
    onSetRemoteInputSession: (Boolean) -> Unit
) {
    var sensitivity by remember { mutableFloatStateOf(1.5f) }
    var textBuffer by remember { mutableStateOf("") }
    var lastDeltaLabel by remember { mutableStateOf("Ready • Drag to move, tap to left-click") }
    val sessionActive = state.activeSession?.remoteInputActive == true

    val devSymbols = listOf("{", "}", "[", "]", "(", ")", "<", ">", "/", "\\", "|", "~", "$", ";", ":")
    val specialKeys = listOf("ESC", "TAB", "CTRL+C", "CTRL+V", "CTRL+Z", "ALT+TAB", "WIN", "ENTER")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Remote Input Session", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (state.activeSession == null) {
                                "Connect a paired Windows PC and approve remote.input capability"
                            } else {
                                "Explicit session indicator required on both devices"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { onSetRemoteInputSession(!sessionActive) },
                        enabled = state.activeSession != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (sessionActive) ApexDisconnected else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (sessionActive) "Stop Input" else "Arm Input")
                    }
                }
            }
        }

        // Precision Touchpad Surface
        item {
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Precision Touchpad", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = lastDeltaLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                        .testTag("remote_touchpad_surface")
                        .pointerInput(sensitivity) {
                            detectTapGestures(
                                onTap = {
                                    lastDeltaLabel = "Left Click"
                                    onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.click", mapOf("button" to "left"))
                                },
                                onDoubleTap = {
                                    lastDeltaLabel = "Double Click"
                                    onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.double_click", mapOf("button" to "left"))
                                },
                                onLongPress = {
                                    lastDeltaLabel = "Right Click"
                                    onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.click", mapOf("button" to "right"))
                                }
                            )
                        }
                        .pointerInput(sensitivity) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val dx = (dragAmount.x * sensitivity).toInt()
                                val dy = (dragAmount.y * sensitivity).toInt()
                                lastDeltaLabel = "Δx=$dx  Δy=$dy"
                                onDispatchRemote(
                                    ApexCapability.REMOTE_INPUT,
                                    "pointer.move",
                                    mapOf("dx" to dx, "dy" to dy)
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Filled.TouchApp,
                            contentDescription = "Touchpad area",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Drag to Move • Tap Left Click • Hold Right Click",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.click", mapOf("button" to "left")) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Left") }
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.click", mapOf("button" to "middle")) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Middle") }
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.REMOTE_INPUT, "mouse.click", mapOf("button" to "right")) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Right") }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Pointer Sensitivity: ${String.format(Locale.US, "%.1fx", sensitivity)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    valueRange = 0.5f..3.0f
                )
            }
        }

        // Remote Keyboard + Developer Keys
        item {
            ApexSurfaceCard {
                Text("Remote Keyboard & Developer Keys", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = textBuffer,
                        onValueChange = { textBuffer = it },
                        label = { Text("Send Unicode Text") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (textBuffer.isNotEmpty()) {
                                onDispatchRemote(ApexCapability.REMOTE_INPUT, "keyboard.text", mapOf("text" to textBuffer))
                                textBuffer = ""
                            }
                        }
                    ) { Text("Type") }
                }
                Spacer(Modifier.height(10.dp))
                Text("Shortcuts", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    specialKeys.forEach { key ->
                        OutlinedButton(
                            onClick = { onDispatchRemote(ApexCapability.REMOTE_INPUT, "keyboard.key", mapOf("key" to key)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(key, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Developer Symbols", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    devSymbols.forEach { sym ->
                        OutlinedButton(
                            onClick = { onDispatchRemote(ApexCapability.REMOTE_INPUT, "keyboard.text", mapOf("text" to sym)) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(sym, style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaAndPresentationTab(
    state: ApexUiState,
    onDispatchRemote: (ApexCapability, String, Map<String, Any?>) -> Unit,
    onTriggerHaptic: () -> Unit
) {
    var timerRunning by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var targetMinutes by remember { mutableIntStateOf(15) }

    LaunchedEffect(timerRunning) {
        while (timerRunning) {
            delay(1000L)
            elapsedSeconds++
            if (elapsedSeconds == targetMinutes * 60) {
                onTriggerHaptic()
            }
        }
    }

    val remainingSeconds = (targetMinutes * 60 - elapsedSeconds).coerceAtLeast(0)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Remote Media Controls
        item {
            ApexSurfaceCard(accentGlow = true) {
                Text("WINDOWS MEDIA TRANSPORT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (state.activeSession != null) {
                        "Controlling ${state.activeSession.peerDisplayName} via Windows GSMTC"
                    } else {
                        "No active media session — connect a paired Windows PC"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    OutlinedButton(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "media.previous", emptyMap()) }) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous track")
                    }
                    Button(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "media.play_pause", emptyMap()) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play or pause")
                        Icon(Icons.Filled.Pause, contentDescription = null)
                    }
                    OutlinedButton(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "media.next", emptyMap()) }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next track")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    OutlinedButton(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "volume.down", emptyMap()) }) {
                        Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "Volume down")
                        Spacer(Modifier.width(4.dp))
                        Text("Vol -")
                    }
                    OutlinedButton(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "volume.mute", emptyMap()) }) {
                        Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = "Mute")
                    }
                    OutlinedButton(onClick = { onDispatchRemote(ApexCapability.MEDIA_CONTROL, "volume.up", emptyMap()) }) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Volume up")
                        Spacer(Modifier.width(4.dp))
                        Text("Vol +")
                    }
                }
            }
        }

        // Presentation Controller & Timer
        item {
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PresentToAll, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(8.dp))
                        Text("Presentation Controller", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(
                        label = if (timerRunning) "Live Timer" else "Standby",
                        color = if (timerRunning) ApexConnected else MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.PRESENTATION_CONTROL, "presentation.previous", emptyMap()) },
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous slide")
                        Spacer(Modifier.width(6.dp))
                        Text("Prev Slide")
                    }
                    Button(
                        onClick = { onDispatchRemote(ApexCapability.PRESENTATION_CONTROL, "presentation.next", emptyMap()) },
                        modifier = Modifier
                            .weight(1.4f)
                            .height(64.dp)
                    ) {
                        Text("Next Slide")
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Next slide")
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.PRESENTATION_CONTROL, "presentation.start", emptyMap()) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Start (F5)") }
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.PRESENTATION_CONTROL, "presentation.blank_black", emptyMap()) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Black") }
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.PRESENTATION_CONTROL, "presentation.end", emptyMap()) },
                        modifier = Modifier.weight(1f)
                    ) { Text("End") }
                }

                Spacer(Modifier.height(16.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("ELAPSED", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = formatMmSs(elapsedSeconds),
                                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("REMAINING (${targetMinutes}m)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = formatMmSs(remainingSeconds),
                                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = if (remainingSeconds == 0) ApexDisconnected else ApexConnected
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { timerRunning = !timerRunning },
                        modifier = Modifier.testTag("presentation_timer_toggle")
                    ) {
                        Icon(if (timerRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (timerRunning) "Pause" else "Start Timer")
                    }
                    OutlinedButton(
                        onClick = {
                            timerRunning = false
                            elapsedSeconds = 0
                        }
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset")
                    }
                    OutlinedButton(onClick = { targetMinutes = if (targetMinutes >= 30) 5 else targetMinutes + 5 }) {
                        Text("${targetMinutes}m")
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemMonitorAndCommandsTab(
    state: ApexUiState,
    onDispatchRemote: (ApexCapability, String, Map<String, Any?>) -> Unit
) {
    var pendingConfirmCommand by remember { mutableStateOf<AllowlistedCommand?>(null) }
    val pc = state.remotePcMetrics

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
                        Icon(Icons.Filled.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Windows System Monitor", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = { onDispatchRemote(ApexCapability.SYSTEM_METRICS_READ, "pc.metrics.poll", emptyMap()) },
                        enabled = state.activeSession != null
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Poll PC")
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (pc == null || !pc.available) {
                    Text(
                        text = "PC metrics unavailable — connect an authenticated Windows workstation running Apex Connect Desktop. Unavailable sensors are never fabricated as zero.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    MetricLine("Processor", pc.processorName ?: "Unavailable")
                    MetricLine("CPU Utilization", pc.cpuPercent?.let { "${it.toInt()}% (${pc.cpuCoreCount ?: "?"} cores)" } ?: "Unavailable")
                    MetricLine("Memory", if (pc.memoryUsedGb != null && pc.memoryTotalGb != null) "%.1f / %.1f GB".format(pc.memoryUsedGb, pc.memoryTotalGb) else "Unavailable")
                    MetricLine("Disk Free", if (pc.diskFreeGb != null && pc.diskTotalGb != null) "%.1f / %.1f GB".format(pc.diskFreeGb, pc.diskTotalGb) else "Unavailable")
                    MetricLine("GPU Utilization", pc.gpuPercent?.let { "${it.toInt()}%" } ?: "Unavailable on host")
                    MetricLine("CPU Temperature", pc.cpuTempCelsius?.let { "${it.toInt()} °C" } ?: "Sensor unavailable")
                    MetricLine("OS Version", pc.osVersion ?: "Windows")
                }
            }
        }

        item {
            SectionHeader(
                title = "Allowlisted Remote Commands",
                subtitle = "Fixed pre-registered PC actions — arbitrary CMD/PowerShell is strictly prohibited"
            )
        }

        items(AllowlistedCommand.registry, key = { it.id }) { cmd ->
            ApexSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(cmd.displayName, style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            text = "${cmd.id} • ${cmd.sideEffectClass}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = cmd.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (cmd.requiresConfirmation) {
                                pendingConfirmCommand = cmd
                            } else {
                                onDispatchRemote(cmd.requiredCapability, "command.invoke", mapOf("commandId" to cmd.id))
                            }
                        },
                        enabled = state.activeSession != null
                    ) {
                        Text("Run")
                    }
                }
            }
        }
    }

    pendingConfirmCommand?.let { cmd ->
        AlertDialog(
            onDismissRequest = { pendingConfirmCommand = null },
            title = { Text("Confirm ${cmd.displayName}") },
            text = {
                Text("Execute allowlisted command '${cmd.id}' (${cmd.sideEffectClass}) on ${state.activeSession?.peerDisplayName}?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirmCommand = null
                        onDispatchRemote(cmd.requiredCapability, "command.invoke", mapOf("commandId" to cmd.id))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ApexWarning, contentColor = Color.Black)
                ) {
                    Text("Confirm Execution")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmCommand = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

private fun formatMmSs(totalSec: Int): String {
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
