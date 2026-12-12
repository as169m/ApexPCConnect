package com.example.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "local_device")
data class LocalDeviceEntity(
    @PrimaryKey val id: Int = 1,
    val deviceId: String,
    val displayName: String,
    val fingerprint: String,
    val platform: String = "ANDROID",
    val protocolVersion: Int = 1,
    val createdAt: Long
)

@Entity(
    tableName = "paired_devices",
    indices = [Index(value = ["fingerprint"], unique = true)]
)
data class PairedDeviceEntity(
    @PrimaryKey val deviceId: String,
    val displayName: String,
    val platform: String,
    val category: String,
    val fingerprint: String,
    val lastAddress: String,
    val port: Int,
    val protocolVersion: Int,
    val trustStatus: String,
    val pairedAt: Long,
    val lastConnectedAt: Long?
)

@Entity(
    tableName = "capability_permissions",
    primaryKeys = ["deviceId", "capabilityId"],
    indices = [Index(value = ["deviceId"])]
)
data class CapabilityPermissionEntity(
    val deviceId: String,
    val capabilityId: String,
    val granted: Boolean,
    val updatedAt: Long
)

@Entity(
    tableName = "transfer_jobs",
    indices = [Index(value = ["deviceId"]), Index(value = ["createdAt"])]
)
data class TransferJobEntity(
    @PrimaryKey val transferId: String,
    val deviceId: String,
    val deviceName: String,
    val direction: String, // SEND or RECEIVE
    val fileName: String,
    val relativePath: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val sha256: String,
    val status: String,
    val conflictPolicy: String = "ASK",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "clipboard_entries",
    indices = [Index(value = ["createdAt"])]
)
data class ClipboardEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceDeviceId: String,
    val sourceDeviceName: String,
    val contentPreview: String,
    val contentType: String,
    val sensitiveBlocked: Boolean,
    val pinned: Boolean = false,
    val createdAt: Long
)

@Entity(
    tableName = "shared_links",
    indices = [Index(value = ["createdAt"])]
)
data class SharedLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceDeviceId: String,
    val sourceDeviceName: String,
    val url: String,
    val title: String,
    val schemeSafe: Boolean,
    val createdAt: Long
)

@Entity(
    tableName = "security_events",
    indices = [Index(value = ["timestamp"])]
)
data class SecurityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val severity: String, // INFO, WARN, CRITICAL
    val eventType: String,
    val deviceId: String?,
    val summary: String,
    val timestamp: Long
)

// --- Phase 6: Developer Workstation Entities ---

@Entity(
    tableName = "developer_workspaces",
    indices = [Index(value = ["updatedAt"])]
)
data class DeveloperWorkspaceEntity(
    @PrimaryKey val workspaceId: String,
    val name: String,
    val projectType: String, // ANDROID_STUDIO, REACT_NATIVE, REACT_WEB, PHP_API, PYTHON, NODE_JS
    val windowsPath: String,
    val androidUri: String?,
    val gitRemoteUrl: String?,
    val ideName: String,
    val defaultDevPort: Int,
    val pairedDeviceId: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "build_history",
    indices = [Index(value = ["workspaceId"]), Index(value = ["startedAt"])]
)
data class BuildHistoryEntity(
    @PrimaryKey val buildId: String,
    val workspaceId: String,
    val workspaceName: String,
    val taskId: String,
    val taskName: String,
    val status: String, // QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED
    val exitCode: Int?,
    val sanitizedLog: String,
    val artifactName: String?,
    val artifactSha256: String?,
    val artifactSizeBytes: Long?,
    val startedAt: Long,
    val finishedAt: Long?
)

// --- Phase 7: Folder Synchronization Entities ---

@Entity(
    tableName = "sync_jobs",
    indices = [Index(value = ["updatedAt"])]
)
data class SyncJobEntity(
    @PrimaryKey val jobId: String,
    val name: String,
    val deviceId: String,
    val deviceName: String,
    val androidFolderUri: String,
    val androidFolderLabel: String,
    val windowsFolderPath: String,
    val direction: String, // PHONE_TO_PC, PC_TO_PHONE, BIDIRECTIONAL, BACKUP_ONLY
    val deletionPolicy: String, // NEVER_PROPAGATE, ASK_BEFORE_DELETE, MOVE_TO_RECOVERY, APPROVED_MIRROR
    val conflictStrategy: String, // ASK, KEEP_BOTH, PREFER_NEWER_CHECKSUM, SKIP
    val scheduleMode: String, // MANUAL, TRUSTED_WIFI, SCHEDULED
    val excludeDevArtifacts: Boolean,
    val excludeSensitiveFiles: Boolean,
    val enabled: Boolean,
    val lastSyncAt: Long?,
    val lastSyncSummary: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "sync_conflicts",
    indices = [Index(value = ["jobId"]), Index(value = ["resolved"])]
)
data class SyncConflictEntity(
    @PrimaryKey val conflictId: String,
    val jobId: String,
    val jobName: String,
    val relativePath: String,
    val phoneSizeBytes: Long,
    val pcSizeBytes: Long,
    val phoneModifiedAt: Long,
    val pcModifiedAt: Long,
    val phoneSha256: String,
    val pcSha256: String,
    val resolved: Boolean = false,
    val resolutionAction: String? = null,
    val detectedAt: Long
)

@Entity(
    tableName = "sync_history",
    indices = [Index(value = ["jobId"]), Index(value = ["timestamp"])]
)
data class SyncHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: String,
    val jobName: String,
    val dryRun: Boolean,
    val uploadedCount: Int,
    val downloadedCount: Int,
    val skippedCount: Int,
    val conflictCount: Int,
    val protectedDeleteCount: Int,
    val status: String,
    val summary: String,
    val timestamp: Long
)
