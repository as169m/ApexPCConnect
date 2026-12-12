package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.BuildHistoryEntity
import com.example.core.database.DeveloperWorkspaceEntity
import com.example.engine.developer.ApprovedBuildTask
import com.example.engine.developer.DevProjectType
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FingerprintCodeBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.ApexConnected
import com.example.ui.theme.ApexDisconnected
import com.example.ui.theme.ApexWarning
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun DeveloperWorkstationScreen(
    state: ApexUiState,
    onCreateWorkspace: (String, DevProjectType, String, String?, String, String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onOpenWorkspaceOnPc: (DeveloperWorkspaceEntity) -> Unit,
    onRunBuildTask: (DeveloperWorkspaceEntity, ApprovedBuildTask) -> Unit,
    onDeleteBuildRecord: (String) -> Unit,
    onProbeDevUrl: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit,
    onSendLinkToInbox: (String) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("developer_screen")
    ) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Workspaces (${state.workspaces.size})") },
                modifier = Modifier.testTag("tab_dev_workspaces")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Builds & Logs") },
                modifier = Modifier.testTag("tab_dev_builds")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Dev URL LAN") },
                modifier = Modifier.testTag("tab_dev_urls")
            )
        }

        when (selectedTab) {
            0 -> WorkspacesTab(
                state = state,
                onCreateWorkspace = onCreateWorkspace,
                onDeleteWorkspace = onDeleteWorkspace,
                onOpenWorkspaceOnPc = onOpenWorkspaceOnPc,
                onRunBuildTask = onRunBuildTask
            )
            1 -> BuildsAndLogsTab(
                state = state,
                onCopyText = onCopyText,
                onDeleteBuildRecord = onDeleteBuildRecord
            )
            else -> DevUrlLanHelperTab(
                state = state,
                onProbeDevUrl = onProbeDevUrl,
                onCopyText = onCopyText,
                onSendLinkToInbox = onSendLinkToInbox
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspacesTab(
    state: ApexUiState,
    onCreateWorkspace: (String, DevProjectType, String, String?, String, String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onOpenWorkspaceOnPc: (DeveloperWorkspaceEntity) -> Unit,
    onRunBuildTask: (DeveloperWorkspaceEntity, ApprovedBuildTask) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var pickingTaskFor by remember { mutableStateOf<DeveloperWorkspaceEntity?>(null) }
    var pendingConfirmedTask by remember { mutableStateOf<Pair<DeveloperWorkspaceEntity, ApprovedBuildTask>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Text(
                    text = "SHARED DEVELOPER WORKSTATION",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Register authorized Windows project folders (Android Studio, React Native, Vite, PHP, Python) and trigger fixed allowlisted build tasks — never arbitrary shell execution.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.testTag("add_workspace_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Register Workspace")
                }
            }
        }

        if (state.workspaces.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Code,
                    title = "No Workspaces Registered",
                    description = "Add projects like AttendanceApp, IBOS, React Native apps, or Python APIs so you can open them in your PC IDE or run approved Gradle/npm/pytest tasks.",
                    actionLabel = "Register First Workspace",
                    onAction = { showCreateDialog = true }
                )
            }
        } else {
            items(state.workspaces, key = { it.workspaceId }) { ws ->
                val projectType = DevProjectType.fromString(ws.projectType)
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ws.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${projectType.label} • ${ws.ideName} • Port ${ws.defaultDevPort}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(projectType.label, MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(8.dp))
                    FingerprintCodeBox(
                        label = "Authorized Windows Path",
                        value = ws.windowsPath
                    )
                    if (!ws.gitRemoteUrl.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Git: ${ws.gitRemoteUrl}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onOpenWorkspaceOnPc(ws) },
                            enabled = state.activeSession != null
                        ) {
                            Icon(Icons.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open IDE")
                        }
                        OutlinedButton(
                            onClick = { pickingTaskFor = ws },
                            modifier = Modifier.testTag("run_task_${ws.workspaceId}")
                        ) {
                            Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Build Tasks")
                        }
                        IconButton(onClick = { onDeleteWorkspace(ws.workspaceId) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete workspace", tint = ApexDisconnected)
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateWorkspaceDialog(
            onDismiss = { showCreateDialog = false },
            onSave = { name, type, path, git, ide, port ->
                showCreateDialog = false
                onCreateWorkspace(name, type, path, git, ide, port)
            }
        )
    }

    pickingTaskFor?.let { ws ->
        val projectType = DevProjectType.fromString(ws.projectType)
        val tasks = ApprovedBuildTask.tasksFor(projectType)
        AlertDialog(
            onDismissRequest = { pickingTaskFor = null },
            title = { Text("Approved Tasks • ${ws.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Only pre-approved non-shell tasks can be invoked on the connected Windows workstation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    tasks.forEach { task ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = task.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        pickingTaskFor = null
                                        if (task.requiresExtraConfirmation) {
                                            pendingConfirmedTask = ws to task
                                        } else {
                                            onRunBuildTask(ws, task)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingTaskFor = null }) { Text("Close") }
            }
        )
    }

    pendingConfirmedTask?.let { (ws, task) ->
        AlertDialog(
            onDismissRequest = { pendingConfirmedTask = null },
            title = { Text("Confirm ${task.displayName}") },
            text = {
                Text("Start approved task '${task.id}' in '${ws.name}'? All output logs will be redacted for credentials.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirmedTask = null
                        onRunBuildTask(ws, task)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ApexWarning, contentColor = Color.Black)
                ) { Text("Confirm Run") }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmedTask = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BuildsAndLogsTab(
    state: ApexUiState,
    onCopyText: (String, String) -> Unit,
    onDeleteBuildRecord: (String) -> Unit
) {
    var logSearch by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Sanitized Build Logs & APK Workflow", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Logs automatically redact API keys, Bearer tokens, JWTs, and private keys. Received APKs verify SHA-256 and always use Android's authorized installation flow (never silent install).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = logSearch,
                    onValueChange = { logSearch = it },
                    label = { Text("Filter logs or workspace name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        val filtered = state.buildHistory.filter { rec ->
            logSearch.isBlank() ||
                rec.workspaceName.contains(logSearch, true) ||
                rec.taskName.contains(logSearch, true) ||
                rec.sanitizedLog.contains(logSearch, true)
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Build,
                    title = "No Build Runs Yet",
                    description = "Connect your Windows workstation and launch an approved Gradle, npm, PHP, or pytest task from the Workspaces tab to view live redacted output and APK checksums."
                )
            }
        } else {
            items(filtered, key = { it.buildId }) { build ->
                BuildHistoryCard(
                    build = build,
                    onCopyLog = { onCopyText("Sanitized Build Log", build.sanitizedLog) },
                    onDelete = { onDeleteBuildRecord(build.buildId) }
                )
            }
        }
    }
}

@Composable
private fun BuildHistoryCard(
    build: BuildHistoryEntity,
    onCopyLog: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColor = when (build.status) {
        "SUCCEEDED" -> ApexConnected
        "FAILED" -> ApexDisconnected
        "RUNNING" -> MaterialTheme.colorScheme.primary
        else -> ApexWarning
    }

    ApexSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${build.workspaceName} • ${build.taskName}", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "${build.taskId} • ${formatTimestamp(build.startedAt)}${build.exitCode?.let { " • exit $it" } ?: ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(build.status, statusColor)
        }

        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), MaterialTheme.shapes.small)
                .padding(10.dp)
        ) {
            build.sanitizedLog.lines().take(12).forEach { line ->
                val lineColor = when {
                    line.contains("ERROR", true) || line.contains("FAIL", true) -> ApexDisconnected
                    line.contains("WARN", true) -> ApexWarning
                    else -> MaterialTheme.colorScheme.onBackground
                }
                Text(
                    text = line,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = lineColor
                )
            }
        }

        if (!build.artifactName.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Android, contentDescription = "APK artifact", tint = ApexConnected, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${build.artifactName} (${formatBytes(build.artifactSizeBytes ?: 0L)})",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            if (!build.artifactSha256.isNullOrBlank()) {
                Text(
                    text = "SHA-256: ${build.artifactSha256.take(32)}…",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCopyLog) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy Sanitized Log")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete build record", tint = ApexDisconnected)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DevUrlLanHelperTab(
    state: ApexUiState,
    onProbeDevUrl: (String, String) -> Unit,
    onCopyText: (String, String) -> Unit,
    onSendLinkToInbox: (String) -> Unit
) {
    val defaultPcIp = state.activeSession?.peerHost
        ?: state.pairedDevices.firstOrNull()?.lastAddress
        ?: "192.168.1.10"

    var rawUrl by remember { mutableStateOf("http://localhost:3000") }
    var pcLanIp by remember(defaultPcIp) { mutableStateOf(defaultPcIp) }
    val presets = listOf(
        "http://localhost:3000",
        "http://localhost:5173",
        "http://localhost:8080",
        "http://localhost:5000"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Localhost → LAN Dev URL Helper", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Rewrites localhost URLs to your Windows PC's LAN IPv4 address and tests live TCP connectivity from Android. Never auto-disables Windows Firewall.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = rawUrl == preset,
                            onClick = { rawUrl = preset },
                            label = { Text(preset.removePrefix("http://localhost:")) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = rawUrl,
                    onValueChange = { rawUrl = it },
                    label = { Text("Development URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dev_url_input")
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pcLanIp,
                    onValueChange = { pcLanIp = it },
                    label = { Text("Windows PC LAN IPv4") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dev_url_ip_input")
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { onProbeDevUrl(rawUrl, pcLanIp) },
                    enabled = !state.isProbingDevUrl,
                    modifier = Modifier.testTag("probe_dev_url_button")
                ) {
                    if (state.isProbingDevUrl) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Testing LAN Port…")
                    } else {
                        Text("Rewrite & Test Connectivity")
                    }
                }
            }
        }

        state.lastDevUrlProbe?.let { (rewrite, probe) ->
            item {
                ApexSurfaceCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (probe.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
                            contentDescription = if (probe.passed) "Reachable" else "Unreachable",
                            tint = if (probe.passed) ApexConnected else ApexDisconnected
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (probe.passed) "Dev Server Reachable (${probe.latencyMs}ms)" else "Port Unreachable on LAN",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FingerprintCodeBox(
                        label = "Rewritten LAN URL",
                        value = rewrite.lanUrl
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(probe.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onCopyText("Dev LAN URL", rewrite.lanUrl) }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy URL")
                        }
                        Button(onClick = { onSendLinkToInbox(rewrite.lanUrl) }) {
                            Text("Save to Link Inbox")
                        }
                    }
                }
            }
        }

        item {
            ApexSurfaceCard {
                Text("LAN Binding & Firewall Reminder", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "• Start your local dev server bound to your LAN interface (e.g. `vite --host` or `flask run --host=0.0.0.0`) only on trusted private Wi-Fi.\n" +
                        "• Allow the specific dev port in Windows Firewall for the Private network profile only — never expose dev servers to public networks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateWorkspaceDialog(
    onDismiss: () -> Unit,
    onSave: (String, DevProjectType, String, String?, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var projectType by remember { mutableStateOf(DevProjectType.ANDROID_STUDIO) }
    var windowsPath by remember { mutableStateOf("C:\\Projects\\") }
    var gitRemote by remember { mutableStateOf("") }
    var ideName by remember { mutableStateOf(projectType.defaultIde) }
    var devPort by remember { mutableStateOf(projectType.defaultPort.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Register Developer Workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name (e.g. AttendanceApp)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("workspace_name_input")
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DevProjectType.entries.forEach { type ->
                        FilterChip(
                            selected = projectType == type,
                            onClick = {
                                projectType = type
                                ideName = type.defaultIde
                                devPort = type.defaultPort.toString()
                            },
                            label = { Text(type.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = windowsPath,
                    onValueChange = { windowsPath = it },
                    label = { Text("Authorized Windows Directory") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("workspace_path_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ideName,
                        onValueChange = { ideName = it },
                        label = { Text("IDE") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = devPort,
                        onValueChange = { devPort = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = gitRemote,
                    onValueChange = { gitRemote = it },
                    label = { Text("Git Remote URL (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, projectType, windowsPath, gitRemote.ifBlank { null }, ideName, devPort) },
                modifier = Modifier.testTag("save_workspace_button")
            ) { Text("Save Workspace") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
