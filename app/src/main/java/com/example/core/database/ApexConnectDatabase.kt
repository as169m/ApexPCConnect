package com.example.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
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
}

@Database(
    entities = [
        LocalDeviceEntity::class,
        PairedDeviceEntity::class,
        CapabilityPermissionEntity::class,
        TransferJobEntity::class,
        ClipboardEntryEntity::class,
        SharedLinkEntity::class,
        SecurityEventEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ApexConnectDatabase : RoomDatabase() {
    abstract fun dao(): ApexConnectDao

    companion object {
        @Volatile
        private var INSTANCE: ApexConnectDatabase? = null

        fun getInstance(context: Context): ApexConnectDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ApexConnectDatabase::class.java,
                    "apex_connect.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
