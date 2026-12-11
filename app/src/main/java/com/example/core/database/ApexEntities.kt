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
