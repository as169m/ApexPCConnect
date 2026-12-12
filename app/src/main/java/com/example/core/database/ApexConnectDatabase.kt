package com.example.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ApexConnectDao {
    // Local Device
    @Query("SELECT * FROM local_device WHERE id = 1")
    suspend fun getLocalDevice(): LocalDeviceEntity?

    @Query("SELECT * FROM local_device WHERE id = 1")
    fun observeLocalDevice(): Flow<LocalDeviceEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocalDevice(entity: LocalDeviceEntity)

    // Paired Devices
    @Query("SELECT * FROM paired_devices ORDER BY lastConnectedAt DESC, pairedAt DESC")
    fun observePairedDevices(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices WHERE deviceId = :deviceId")
    suspend fun getPairedDevice(deviceId: String): PairedDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPairedDevice(device: PairedDeviceEntity)

    @Query("UPDATE paired_devices SET displayName = :newName WHERE deviceId = :deviceId")
    suspend fun renamePairedDevice(deviceId: String, newName: String)

    @Query("UPDATE paired_devices SET trustStatus = :status WHERE deviceId = :deviceId")
    suspend fun updateTrustStatus(deviceId: String, status: String)

    @Query("UPDATE paired_devices SET lastConnectedAt = :timestamp, lastAddress = :address, port = :port WHERE deviceId = :deviceId")
    suspend fun updateConnectionEndpoint(deviceId: String, timestamp: Long, address: String, port: Int)

    @Query("DELETE FROM paired_devices WHERE deviceId = :deviceId")
    suspend fun deletePairedDevice(deviceId: String)

    // Capabilities
    @Query("SELECT * FROM capability_permissions WHERE deviceId = :deviceId")
    fun observeCapabilitiesForDevice(deviceId: String): Flow<List<CapabilityPermissionEntity>>

    @Query("SELECT * FROM capability_permissions")
    fun observeAllCapabilities(): Flow<List<CapabilityPermissionEntity>>

    @Query("SELECT granted FROM capability_permissions WHERE deviceId = :deviceId AND capabilityId = :capabilityId")
    suspend fun isCapabilityGranted(deviceId: String, capabilityId: String): Boolean?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCapabilities(permissions: List<CapabilityPermissionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCapability(permission: CapabilityPermissionEntity)

    @Query("UPDATE capability_permissions SET granted = 0, updatedAt = :timestamp WHERE deviceId = :deviceId")
    suspend fun revokeAllCapabilitiesForDevice(deviceId: String, timestamp: Long)

    @Query("DELETE FROM capability_permissions WHERE deviceId = :deviceId")
    suspend fun deleteCapabilitiesForDevice(deviceId: String)

    // Transfers
    @Query("SELECT * FROM transfer_jobs ORDER BY createdAt DESC LIMIT 100")
    fun observeTransfers(): Flow<List<TransferJobEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfer(job: TransferJobEntity)

    @Query("UPDATE transfer_jobs SET status = :status, transferredBytes = :bytes, updatedAt = :updatedAt WHERE transferId = :transferId")
    suspend fun updateTransferProgress(transferId: String, status: String, bytes: Long, updatedAt: Long)

    @Query("UPDATE transfer_jobs SET status = 'PAUSED', updatedAt = :updatedAt WHERE status IN ('TRANSFERRING', 'PREPARING', 'REQUESTED')")
    suspend fun pauseAllActiveTransfers(updatedAt: Long)

    @Query("DELETE FROM transfer_jobs WHERE status IN ('COMPLETED', 'CANCELLED', 'FAILED', 'REJECTED')")
    suspend fun clearCompletedTransfers()

    // Clipboard
    @Query("SELECT * FROM clipboard_entries ORDER BY pinned DESC, createdAt DESC LIMIT 50")
    fun observeClipboardEntries(): Flow<List<ClipboardEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClipboardEntry(entry: ClipboardEntryEntity)

    @Query("UPDATE clipboard_entries SET pinned = :pinned WHERE id = :id")
    suspend fun setClipboardPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM clipboard_entries WHERE id = :id")
    suspend fun deleteClipboardEntry(id: Long)

    @Query("DELETE FROM clipboard_entries")
    suspend fun clearClipboardHistory()

    // Shared Links
    @Query("SELECT * FROM shared_links ORDER BY createdAt DESC LIMIT 50")
    fun observeSharedLinks(): Flow<List<SharedLinkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSharedLink(link: SharedLinkEntity)

    @Query("DELETE FROM shared_links WHERE id = :id")
    suspend fun deleteSharedLink(id: Long)

    // Security Audit Events
    @Query("SELECT * FROM security_events ORDER BY timestamp DESC LIMIT 150")
    fun observeSecurityEvents(): Flow<List<SecurityEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSecurityEvent(event: SecurityEventEntity)

    // --- Phase 6: Developer Workspaces & Build History ---
    @Query("SELECT * FROM developer_workspaces ORDER BY updatedAt DESC")
    fun observeWorkspaces(): Flow<List<DeveloperWorkspaceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkspace(workspace: DeveloperWorkspaceEntity)

    @Query("DELETE FROM developer_workspaces WHERE workspaceId = :workspaceId")
    suspend fun deleteWorkspace(workspaceId: String)

    @Query("SELECT * FROM build_history ORDER BY startedAt DESC LIMIT 50")
    fun observeBuildHistory(): Flow<List<BuildHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBuildRecord(record: BuildHistoryEntity)

    @Query("DELETE FROM build_history WHERE buildId = :buildId")
    suspend fun deleteBuildRecord(buildId: String)

    // --- Phase 7: Folder Synchronization ---
    @Query("SELECT * FROM sync_jobs ORDER BY updatedAt DESC")
    fun observeSyncJobs(): Flow<List<SyncJobEntity>>

    @Query("SELECT * FROM sync_jobs WHERE jobId = :jobId")
    suspend fun getSyncJob(jobId: String): SyncJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncJob(job: SyncJobEntity)

    @Query("UPDATE sync_jobs SET enabled = :enabled, updatedAt = :updatedAt WHERE jobId = :jobId")
    suspend fun setSyncJobEnabled(jobId: String, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE sync_jobs SET lastSyncAt = :timestamp, lastSyncSummary = :summary, updatedAt = :timestamp WHERE jobId = :jobId")
    suspend fun updateSyncJobResult(jobId: String, timestamp: Long, summary: String)

    @Query("DELETE FROM sync_jobs WHERE jobId = :jobId")
    suspend fun deleteSyncJob(jobId: String)

    @Query("SELECT * FROM sync_conflicts WHERE resolved = 0 ORDER BY detectedAt DESC")
    fun observeOpenSyncConflicts(): Flow<List<SyncConflictEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncConflict(conflict: SyncConflictEntity)

    @Query("UPDATE sync_conflicts SET resolved = 1, resolutionAction = :action WHERE conflictId = :conflictId")
    suspend fun resolveSyncConflict(conflictId: String, action: String)

    @Query("SELECT * FROM sync_history ORDER BY timestamp DESC LIMIT 50")
    fun observeSyncHistory(): Flow<List<SyncHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncHistory(entry: SyncHistoryEntity)
}

@Database(
    entities = [
        LocalDeviceEntity::class,
        PairedDeviceEntity::class,
        CapabilityPermissionEntity::class,
        TransferJobEntity::class,
        ClipboardEntryEntity::class,
        SharedLinkEntity::class,
        SecurityEventEntity::class,
        DeveloperWorkspaceEntity::class,
        BuildHistoryEntity::class,
        SyncJobEntity::class,
        SyncConflictEntity::class,
        SyncHistoryEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class ApexConnectDatabase : RoomDatabase() {
    abstract fun dao(): ApexConnectDao

    companion object {
        @Volatile
        private var INSTANCE: ApexConnectDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `developer_workspaces` (
                        `workspaceId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `projectType` TEXT NOT NULL,
                        `windowsPath` TEXT NOT NULL,
                        `androidUri` TEXT,
                        `gitRemoteUrl` TEXT,
                        `ideName` TEXT NOT NULL,
                        `defaultDevPort` INTEGER NOT NULL,
                        `pairedDeviceId` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`workspaceId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_developer_workspaces_updatedAt` ON `developer_workspaces` (`updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `build_history` (
                        `buildId` TEXT NOT NULL,
                        `workspaceId` TEXT NOT NULL,
                        `workspaceName` TEXT NOT NULL,
                        `taskId` TEXT NOT NULL,
                        `taskName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `exitCode` INTEGER,
                        `sanitizedLog` TEXT NOT NULL,
                        `artifactName` TEXT,
                        `artifactSha256` TEXT,
                        `artifactSizeBytes` INTEGER,
                        `startedAt` INTEGER NOT NULL,
                        `finishedAt` INTEGER,
                        PRIMARY KEY(`buildId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_build_history_workspaceId` ON `build_history` (`workspaceId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_build_history_startedAt` ON `build_history` (`startedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_jobs` (
                        `jobId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `deviceId` TEXT NOT NULL,
                        `deviceName` TEXT NOT NULL,
                        `androidFolderUri` TEXT NOT NULL,
                        `androidFolderLabel` TEXT NOT NULL,
                        `windowsFolderPath` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `deletionPolicy` TEXT NOT NULL,
                        `conflictStrategy` TEXT NOT NULL,
                        `scheduleMode` TEXT NOT NULL,
                        `excludeDevArtifacts` INTEGER NOT NULL,
                        `excludeSensitiveFiles` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastSyncAt` INTEGER,
                        `lastSyncSummary` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`jobId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_jobs_updatedAt` ON `sync_jobs` (`updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_conflicts` (
                        `conflictId` TEXT NOT NULL,
                        `jobId` TEXT NOT NULL,
                        `jobName` TEXT NOT NULL,
                        `relativePath` TEXT NOT NULL,
                        `phoneSizeBytes` INTEGER NOT NULL,
                        `pcSizeBytes` INTEGER NOT NULL,
                        `phoneModifiedAt` INTEGER NOT NULL,
                        `pcModifiedAt` INTEGER NOT NULL,
                        `phoneSha256` TEXT NOT NULL,
                        `pcSha256` TEXT NOT NULL,
                        `resolved` INTEGER NOT NULL,
                        `resolutionAction` TEXT,
                        `detectedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`conflictId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_conflicts_jobId` ON `sync_conflicts` (`jobId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_conflicts_resolved` ON `sync_conflicts` (`resolved`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `jobId` TEXT NOT NULL,
                        `jobName` TEXT NOT NULL,
                        `dryRun` INTEGER NOT NULL,
                        `uploadedCount` INTEGER NOT NULL,
                        `downloadedCount` INTEGER NOT NULL,
                        `skippedCount` INTEGER NOT NULL,
                        `conflictCount` INTEGER NOT NULL,
                        `protectedDeleteCount` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_history_jobId` ON `sync_history` (`jobId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_history_timestamp` ON `sync_history` (`timestamp`)")
            }
        }

        fun getInstance(context: Context): ApexConnectDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ApexConnectDatabase::class.java,
                    "apex_connect.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
