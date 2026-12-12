package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.database.SyncJobEntity
import com.example.engine.sync.DeletionPolicy
import com.example.engine.sync.SyncConflictStrategy
import com.example.engine.sync.SyncDirection
import com.example.engine.sync.SyncScheduleMode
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderSyncTab(
    state: ApexUiState,
    onCreateSyncJob: (String, String, String, String, SyncDirection, DeletionPolicy, SyncConflictStrategy, SyncScheduleMode, Boolean, Boolean) -> Unit,
    onToggleSyncJob: (String, Boolean) -> Unit,
    onRunDryRun: (SyncJobEntity) -> Unit,
    onDeleteSyncJob: (String) -> Unit,
    onResolveConflict: (String, String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("folder_sync_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Text(
                    text = "INCREMENTAL FOLDER SYNCHRONIZATION",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "SHA-256 checksum diffing • Dry-run change preview • Defaults to Never Propagate Deletion • Sync is not a substitute for independent versioned backups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.testTag("create_sync_job_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Sync Job")
                }
            }
        }

        // Open Sync Conflicts Section
        if (state.openSyncConflicts.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Sync Conflicts (${state.openSyncConflicts.size})",
                    subtitle = "Divergent SHA-256 hashes detected — never silently overwritten"
                )
            }
            items(state.openSyncConflicts, key = { it.conflictId }) { conflict ->
                ApexSurfaceCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, contentDescription = "Conflict", tint = ApexWarning)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(conflict.relativePath, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Job: ${conflict.jobName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Phone: ${formatBytes(conflict.phoneSizeBytes)} • SHA ${conflict.phoneSha256.take(12)}…\n" +
                            "PC: ${formatBytes(conflict.pcSizeBytes)} • SHA ${conflict.pcSha256.take(12)}…",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onResolveConflict(conflict.conflictId, "KEEP_BOTH") }) {
                            Text("Keep Both")
                        }
                        OutlinedButton(onClick = { onResolveConflict(conflict.conflictId, "KEEP_PHONE") }) {
                            Text("Keep Phone")
                        }
                        OutlinedButton(onClick = { onResolveConflict(conflict.conflictId, "KEEP_PC") }) {
                            Text("Keep PC")
                        }
                        TextButton(onClick = { onResolveConflict(conflict.conflictId, "SKIP") }) {
                            Text("Skip")
                        }
                    }
                }
            }
        }

        // Sync Jobs List
        item {
            SectionHeader(
                title = "Configured Sync Jobs (${state.syncJobs.size})",
                subtitle = "Authorized SAF folders with safe deletion policies"
            )
        }

        if (state.syncJobs.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Sync,
                    title = "No Folder Sync Jobs Yet",
                    description = "Authorize a local Android folder via Storage Access Framework and pair it with an authorized Windows folder. Run a non-destructive Dry-Run Preview anytime.",
                    actionLabel = "Create Sync Job",
                    onAction = { showCreateDialog = true }
                )
            }
        } else {
            items(state.syncJobs, key = { it.jobId }) { job ->
                val direction = runCatching { SyncDirection.valueOf(job.direction) }.getOrDefault(SyncDirection.PHONE_TO_PC)
                val deletion = runCatching { DeletionPolicy.valueOf(job.deletionPolicy) }.getOrDefault(DeletionPolicy.NEVER_PROPAGATE)
                val dryRun = state.lastSyncDryRun?.takeIf { it.first == job.jobId }?.second

                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(job.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${direction.label} • ${job.deviceName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = job.enabled,
                            onCheckedChange = { onToggleSyncJob(job.jobId, it) }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FingerprintCodeBox(
                        label = "Android Folder ↔ Windows Target",
                        value = "${job.androidFolderLabel}\n↔ ${job.windowsFolderPath}"
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            label = deletion.label,
                            color = if (deletion.isDestructive) ApexWarning else ApexConnected
                        )
                        if (job.excludeSensitiveFiles) {
                            StatusPill("Secrets Excluded", MaterialTheme.colorScheme.primary)
                        }
                        if (job.excludeDevArtifacts) {
                            StatusPill("Dev Artifacts Excluded", MaterialTheme.colorScheme.secondary)
                        }
                    }

                    if (!job.lastSyncSummary.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = job.lastSyncSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (dryRun != null) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Latest Dry-Run Preview", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(dryRun.summaryLine(), style = MaterialTheme.typography.bodySmall)
                                if (dryRun.excluded.isNotEmpty()) {
                                    Text(
                                        text = "${dryRun.excluded.size} file(s) safely excluded by rules",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ApexWarning
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { onRunDryRun(job) },
                            enabled = job.enabled,
                            modifier = Modifier.testTag("dry_run_${job.jobId}")
                        ) {
                            Icon(Icons.Filled.Preview, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Dry-Run Preview")
                        }
                        IconButton(onClick = { onDeleteSyncJob(job.jobId) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete sync job", tint = ApexDisconnected)
                        }
                    }
                }
            }
        }

        // Recent Sync History
        if (state.syncHistory.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Sync History (${state.syncHistory.size})",
                    subtitle = "Recent incremental scans and protected-deletion logs"
                )
            }
            items(state.syncHistory.take(10), key = { "hist_${it.id}" }) { h ->
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(h.jobName, style = MaterialTheme.typography.titleSmall)
                        }
                        Text(formatTimestamp(h.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(h.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateSyncJobDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, uri, label, winPath, dir, del, conflict, sched, exclDev, exclSec ->
                showCreateDialog = false
                onCreateSyncJob(name, uri, label, winPath, dir, del, conflict, sched, exclDev, exclSec)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateSyncJobDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, SyncDirection, DeletionPolicy, SyncConflictStrategy, SyncScheduleMode, Boolean, Boolean) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var androidUri by remember { mutableStateOf("") }
    var androidLabel by remember { mutableStateOf("No folder chosen yet") }
    var windowsPath by remember { mutableStateOf("C:\\Users\\Public\\ApexSync\\") }
    var direction by remember { mutableStateOf(SyncDirection.PHONE_TO_PC) }
    var deletionPolicy by remember { mutableStateOf(DeletionPolicy.NEVER_PROPAGATE) }
    var conflictStrategy by remember { mutableStateOf(SyncConflictStrategy.ASK) }
    var scheduleMode by remember { mutableStateOf(SyncScheduleMode.MANUAL) }
    var excludeDev by remember { mutableStateOf(true) }
    var excludeSecrets by remember { mutableStateOf(true) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            androidUri = uri.toString()
            androidLabel = uri.lastPathSegment?.substringAfterLast(':') ?: uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Authorized Sync Job") },
        text = {
            LazyColumn(
                modifier = Modifier.height(440.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Sync Job Name") },
                        placeholder = { Text("Project Docs Backup") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("sync_name_input")
                    )
                }
                item {
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick Android Folder (SAF)")
                    }
                    Text(
                        text = androidLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                item {
                    OutlinedTextField(
                        value = windowsPath,
                        onValueChange = { windowsPath = it },
                        label = { Text("Authorized Windows Folder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    Text("Direction", style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SyncDirection.entries.forEach { d ->
                            FilterChip(
                                selected = direction == d,
                                onClick = { direction = d },
                                label = { Text(d.label) }
                            )
                        }
                    }
                }
                item {
                    Text("Deletion Policy (Default: Safe)", style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DeletionPolicy.entries.forEach { pol ->
                            FilterChip(
                                selected = deletionPolicy == pol,
                                onClick = { deletionPolicy = pol },
                                label = { Text(pol.label.substringBefore(" (")) }
                            )
                        }
                    }
                    if (deletionPolicy.isDestructive) {
                        Text(
                            text = "Warning: Approved Mirror Mode propagates deletions after preview confirmation.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ApexWarning
                        )
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = excludeDev, onCheckedChange = { excludeDev = it })
                        Text("Exclude dev artifacts (node_modules, build, .gradle)", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = excludeSecrets, onCheckedChange = { excludeSecrets = it })
                        Text("Exclude credentials (.env, *.key, *.jks)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val effectiveUri = androidUri.ifBlank { "content://apex.local/pending" }
                    onCreate(
                        name,
                        effectiveUri,
                        androidLabel,
                        windowsPath,
                        direction,
                        deletionPolicy,
                        conflictStrategy,
                        scheduleMode,
                        excludeDev,
                        excludeSecrets
                    )
                },
                modifier = Modifier.testTag("save_sync_job_button")
            ) { Text("Save Job") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
