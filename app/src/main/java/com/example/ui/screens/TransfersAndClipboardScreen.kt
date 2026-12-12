package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.SyncJobEntity
import com.example.core.security.ClipboardSecurityGuard
import com.example.core.security.DeveloperExclusionFilter
import com.example.engine.sync.DeletionPolicy
import com.example.engine.sync.SyncConflictStrategy
import com.example.engine.sync.SyncDirection
import com.example.engine.sync.SyncScheduleMode
import com.example.ui.ApexUiState
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.EmptyStatePanel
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
fun TransfersAndClipboardScreen(
    state: ApexUiState,
    onPickFileToSend: () -> Unit,
    onSetConflictPolicy: (String) -> Unit,
    onUpdateTransferStatus: (String, String) -> Unit,
    onClearCompletedTransfers: () -> Unit,
    onCreateSyncJob: (String, String, String, String, SyncDirection, DeletionPolicy, SyncConflictStrategy, SyncScheduleMode, Boolean, Boolean) -> Unit,
    onToggleSyncJob: (String, Boolean) -> Unit,
    onRunDryRun: (SyncJobEntity) -> Unit,
    onDeleteSyncJob: (String) -> Unit,
    onResolveConflict: (String, String) -> Unit,
    onSendClipboardText: (String, Boolean) -> Unit,
    onSendCurrentAndroidClipboard: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onTogglePinClipboard: (Long, Boolean) -> Unit,
    onDeleteClipboard: (Long) -> Unit,
    onClearClipboard: () -> Unit,
    onDeleteLink: (Long) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("transfers_screen")
    ) {
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Files (${state.transfers.size})") },
                modifier = Modifier.testTag("tab_transfers")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Sync (${state.syncJobs.size})") },
                modifier = Modifier.testTag("tab_folder_sync")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Clipboard") },
                modifier = Modifier.testTag("tab_clipboard")
            )
        }

        when (selectedTab) {
            0 -> FileTransferTab(
                state = state,
                onPickFileToSend = onPickFileToSend,
                onSetConflictPolicy = onSetConflictPolicy,
                onUpdateTransferStatus = onUpdateTransferStatus,
                onClearCompletedTransfers = onClearCompletedTransfers
            )
            1 -> FolderSyncTab(
                state = state,
                onCreateSyncJob = onCreateSyncJob,
                onToggleSyncJob = onToggleSyncJob,
                onRunDryRun = onRunDryRun,
                onDeleteSyncJob = onDeleteSyncJob,
                onResolveConflict = onResolveConflict
            )
            else -> ClipboardAndLinksTab(
                state = state,
                onSendClipboardText = onSendClipboardText,
                onSendCurrentAndroidClipboard = onSendCurrentAndroidClipboard,
                onCopyText = onCopyText,
                onTogglePinClipboard = onTogglePinClipboard,
                onDeleteClipboard = onDeleteClipboard,
                onClearClipboard = onClearClipboard,
                onDeleteLink = onDeleteLink
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileTransferTab(
    state: ApexUiState,
    onPickFileToSend: () -> Unit,
    onSetConflictPolicy: (String) -> Unit,
    onUpdateTransferStatus: (String, String) -> Unit,
    onClearCompletedTransfers: () -> Unit
) {
    val conflictPolicies = listOf(
        "ASK" to "Ask Every Time",
        "KEEP_BOTH" to "Keep Both",
        "SKIP" to "Skip Existing",
        "REPLACE_CONFIRM" to "Replace w/ Confirm"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Text(
                    text = "STREAMING FILE TRANSFER ENGINE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Zero-permission Storage Access Framework • 256 KiB chunking • SHA-256 integrity verification",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onPickFileToSend,
                        modifier = Modifier.testTag("pick_saf_file_button")
                    ) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Select File (SAF)")
                    }
                    if (state.transfers.isNotEmpty()) {
                        OutlinedButton(onClick = onClearCompletedTransfers) {
                            Text("Clear Finished")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Conflict Strategy (Never Silent Overwrite)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    conflictPolicies.forEach { (code, label) ->
                        FilterChip(
                            selected = state.preferences.conflictPolicy == code,
                            onClick = { onSetConflictPolicy(code) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // Developer Project Default Exclusion Guard Card
        item {
            ApexSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = ApexConnected)
                    Spacer(Modifier.width(8.dp))
                    Text("Developer Project Safeguards Active", style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Auto-excluded dirs: ${DeveloperExclusionFilter.defaultIgnoredDirs.take(6).joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Sensitive credentials excluded by default: .env, *.pem, *.key, *.jks, credentials.json. Received APKs/EXEs are never auto-executed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ApexWarning
                )
            }
        }

        item {
            SectionHeader(
                title = "Transfer Queue & History",
                subtitle = "Path-traversal validated & SHA-256 fingerprinted"
            )
        }

        if (state.transfers.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Description,
                    title = "No Transfers Queued",
                    description = "Pick any document, photo, archive, APK, or source file using Android's scoped file picker. Apex Connect computes a streaming SHA-256 digest before sending.",
                    actionLabel = "Select File",
                    onAction = onPickFileToSend
                )
            }
        } else {
            items(state.transfers, key = { it.transferId }) { job ->
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = job.fileName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${job.direction} • ${job.deviceName} • ${formatBytes(job.totalBytes)} • ${formatTimestamp(job.createdAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            label = job.status,
                            color = when (job.status) {
                                "COMPLETED" -> ApexConnected
                                "CANCELLED", "FAILED", "REJECTED" -> ApexDisconnected
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "SHA-256: ${job.sha256.take(32)}…",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (job.status in setOf("QUEUED", "AWAITING_APPROVAL", "TRANSFERRING")) {
                            OutlinedButton(onClick = { onUpdateTransferStatus(job.transferId, "PAUSED") }) {
                                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pause")
                            }
                            TextButton(onClick = { onUpdateTransferStatus(job.transferId, "CANCELLED") }) {
                                Icon(Icons.Filled.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel")
                            }
                        } else if (job.status == "PAUSED") {
                            OutlinedButton(onClick = { onUpdateTransferStatus(job.transferId, "QUEUED") }) {
                                Text("Resume")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardAndLinksTab(
    state: ApexUiState,
    onSendClipboardText: (String, Boolean) -> Unit,
    onSendCurrentAndroidClipboard: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onTogglePinClipboard: (Long, Boolean) -> Unit,
    onDeleteClipboard: (Long) -> Unit,
    onClearClipboard: () -> Unit,
    onDeleteLink: (Long) -> Unit
) {
    var draftText by remember { mutableStateOf("") }
    val inspection = remember(draftText) {
        if (draftText.isBlank()) null else ClipboardSecurityGuard.inspect(draftText)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ApexSurfaceCard(accentGlow = true) {
                Text(
                    text = "SHARED CLIPBOARD & LINK COMPOSER",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Android restricts silent background clipboard reading. Use foreground Share, explicit send below, or Android Share Target.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    label = { Text("Text, code snippet, JSON, or URL") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clipboard_composer_input")
                )

                if (inspection?.isSensitive == true) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, contentDescription = "Sensitive content", tint = ApexDisconnected)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Secret Guard: ${inspection.reason} — excluded from auto-sync & history.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ApexDisconnected
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSendClipboardText(draftText, false)
                            if (inspection?.isSensitive != true) draftText = ""
                        },
                        enabled = draftText.isNotBlank(),
                        modifier = Modifier.testTag("send_clipboard_text_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Send")
                    }
                    OutlinedButton(
                        onClick = onSendCurrentAndroidClipboard,
                        modifier = Modifier.testTag("read_system_clipboard_button")
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Push System Clip")
                    }
                }
            }
        }

        // Received / Shared Links Inbox
        if (state.sharedLinks.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Link Inbox (${state.sharedLinks.size})",
                    subtitle = "URI schemes validated — untrusted links are never auto-opened"
                )
            }
            items(state.sharedLinks, key = { "link_${it.id}" }) { link ->
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(link.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = link.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row {
                            IconButton(onClick = { onCopyText("Shared URL", link.url) }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy link")
                            }
                            IconButton(onClick = { onDeleteLink(link.id) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete link", tint = ApexDisconnected)
                            }
                        }
                    }
                }
            }
        }

        // Clipboard History
        item {
            SectionHeader(
                title = "Clipboard History (${state.clipboardEntries.size})",
                subtitle = "Sensitive secrets are automatically excluded from storage",
                trailing = if (state.clipboardEntries.isNotEmpty()) {
                    {
                        TextButton(onClick = onClearClipboard) { Text("Clear All") }
                    }
                } else null
            )
        }

        if (state.clipboardEntries.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.ContentPaste,
                    title = "Clipboard Inbox Empty",
                    description = "Send a snippet, URL, or code block above — or share any text to Apex Connect from another Android app."
                )
            }
        } else {
            items(state.clipboardEntries, key = { it.id }) { entry ->
                ApexSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(entry.contentType, MaterialTheme.colorScheme.primary)
                        Text(
                            text = "${entry.sourceDeviceName} • ${formatTimestamp(entry.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = entry.contentPreview,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        IconButton(onClick = { onTogglePinClipboard(entry.id, !entry.pinned) }) {
                            Icon(
                                imageVector = Icons.Filled.PushPin,
                                contentDescription = if (entry.pinned) "Unpin" else "Pin",
                                tint = if (entry.pinned) ApexWarning else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onCopyText("Apex Clipboard", entry.contentPreview) }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy again")
                        }
                        IconButton(onClick = { onDeleteClipboard(entry.id) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete entry", tint = ApexDisconnected)
                        }
                    }
                }
            }
        }
    }
}
