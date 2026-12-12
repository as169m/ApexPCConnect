package com.example.engine.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.core.security.DeveloperExclusionFilter
import com.example.core.security.DeviceIdentityManager
import com.example.core.security.PathSafetyValidator

enum class SyncDirection(val label: String, val description: String) {
    PHONE_TO_PC("Phone → PC", "Upload local Android changes to Windows"),
    PC_TO_PHONE("PC → Phone", "Download Windows changes to Android"),
    BIDIRECTIONAL("Bidirectional", "Sync additions and edits in both directions"),
    BACKUP_ONLY("Backup Only", "Additive phone-to-PC backup; never deletes")
}

enum class DeletionPolicy(val label: String, val description: String, val isDestructive: Boolean = false) {
    NEVER_PROPAGATE(
        "Never Propagate Deletion (Default)",
        "Safest mode — files deleted on one device remain intact on the other"
    ),
    ASK_BEFORE_DELETE(
        "Ask Before Deletion",
        "Holds every deletion for explicit per-file user confirmation"
    ),
    MOVE_TO_RECOVERY(
        "Move to .apex_recovery/",
        "Moves removed files into a recoverable archive folder instead of deleting"
    ),
    APPROVED_MIRROR(
        "Approved Mirror Mode",
        "Mirrors deletions strictly after dry-run preview & explicit confirmation",
        isDestructive = true
    )
}

enum class SyncConflictStrategy(val label: String) {
    ASK("Ask Every Time"),
    KEEP_BOTH("Keep Both (Conflict Copy)"),
    PREFER_NEWER_CHECKSUM("Prefer Newer Timestamp"),
    SKIP("Skip Conflicting Files")
}

enum class SyncScheduleMode(val label: String) {
    MANUAL("Manual Only"),
    TRUSTED_WIFI("On Trusted Wi-Fi"),
    SCHEDULED("Scheduled (WorkManager)")
}

data class FileInventoryItem(
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val sha256: String
)

sealed class SyncPlanAction {
    abstract val relativePath: String

    data class Upload(override val relativePath: String, val item: FileInventoryItem) : SyncPlanAction()
    data class Download(override val relativePath: String, val item: FileInventoryItem) : SyncPlanAction()
    data class SkipIdentical(override val relativePath: String) : SyncPlanAction()
    data class Conflict(
        override val relativePath: String,
        val phoneItem: FileInventoryItem,
        val pcItem: FileInventoryItem,
        val reason: String
    ) : SyncPlanAction()
    data class DeleteProtected(
        override val relativePath: String,
        val side: String,
        val policy: DeletionPolicy
    ) : SyncPlanAction()
    data class MoveToRecovery(
        override val relativePath: String,
        val side: String
    ) : SyncPlanAction()
    data class DeleteApprovedMirror(
        override val relativePath: String,
        val side: String
    ) : SyncPlanAction()
    data class Excluded(
        override val relativePath: String,
        val reason: String
    ) : SyncPlanAction()
}

data class SyncDryRunPlan(
    val actions: List<SyncPlanAction>,
    val rejectedUnsafePaths: List<String>
) {
    val uploads: List<SyncPlanAction.Upload> get() = actions.filterIsInstance<SyncPlanAction.Upload>()
    val downloads: List<SyncPlanAction.Download> get() = actions.filterIsInstance<SyncPlanAction.Download>()
    val skipped: List<SyncPlanAction.SkipIdentical> get() = actions.filterIsInstance<SyncPlanAction.SkipIdentical>()
    val conflicts: List<SyncPlanAction.Conflict> get() = actions.filterIsInstance<SyncPlanAction.Conflict>()
    val protectedDeletes: List<SyncPlanAction.DeleteProtected> get() = actions.filterIsInstance<SyncPlanAction.DeleteProtected>()
    val recoveryMoves: List<SyncPlanAction.MoveToRecovery> get() = actions.filterIsInstance<SyncPlanAction.MoveToRecovery>()
    val mirrorDeletes: List<SyncPlanAction.DeleteApprovedMirror> get() = actions.filterIsInstance<SyncPlanAction.DeleteApprovedMirror>()
    val excluded: List<SyncPlanAction.Excluded> get() = actions.filterIsInstance<SyncPlanAction.Excluded>()

    fun summaryLine(): String =
        "↑${uploads.size} upload • ↓${downloads.size} download • ${conflicts.size} conflicts • ${protectedDeletes.size + recoveryMoves.size} delete-protected • ${skipped.size} identical"
}

/**
 * Deterministic incremental folder synchronization planner.
 * Relies on SHA-256 content hashes + last baseline hashes (not raw timestamps alone)
 * so clock skew between Android and Windows never triggers silent data loss.
 */
object FolderSyncEngine {

    fun computePlan(
        direction: SyncDirection,
        deletionPolicy: DeletionPolicy,
        phoneInventory: Map<String, FileInventoryItem>,
        pcInventory: Map<String, FileInventoryItem>,
        lastBaselineHashes: Map<String, String> = emptyMap(),
        excludeDevArtifacts: Boolean = true,
        excludeSensitiveFiles: Boolean = true
    ): SyncDryRunPlan {
        val actions = mutableListOf<SyncPlanAction>()
        val unsafePaths = mutableListOf<String>()

        val allPaths = (phoneInventory.keys + pcInventory.keys).toSortedSet()
        for (rawPath in allPaths) {
            if (!PathSafetyValidator.isSafeRelativePath(rawPath)) {
                unsafePaths += rawPath
                continue
            }

            val exclusionReason = checkExclusion(rawPath, excludeDevArtifacts, excludeSensitiveFiles)
            if (exclusionReason != null) {
                actions += SyncPlanAction.Excluded(rawPath, exclusionReason)
                continue
            }

            val phoneItem = phoneInventory[rawPath]
            val pcItem = pcInventory[rawPath]
            val baselineHash = lastBaselineHashes[rawPath]

            when {
                // Present on both devices
                phoneItem != null && pcItem != null -> {
                    if (phoneItem.sha256.equals(pcItem.sha256, ignoreCase = true)) {
                        actions += SyncPlanAction.SkipIdentical(rawPath)
                    } else {
                        val phoneChangedSinceBase = baselineHash == null || !phoneItem.sha256.equals(baselineHash, true)
                        val pcChangedSinceBase = baselineHash == null || !pcItem.sha256.equals(baselineHash, true)

                        when (direction) {
                            SyncDirection.PHONE_TO_PC, SyncDirection.BACKUP_ONLY -> {
                                if (pcChangedSinceBase && baselineHash != null) {
                                    actions += SyncPlanAction.Conflict(rawPath, phoneItem, pcItem, "PC copy diverged from last sync baseline")
                                } else {
                                    actions += SyncPlanAction.Upload(rawPath, phoneItem)
                                }
                            }
                            SyncDirection.PC_TO_PHONE -> {
                                if (phoneChangedSinceBase && baselineHash != null) {
                                    actions += SyncPlanAction.Conflict(rawPath, phoneItem, pcItem, "Phone copy diverged from last sync baseline")
                                } else {
                                    actions += SyncPlanAction.Download(rawPath, pcItem)
                                }
                            }
                            SyncDirection.BIDIRECTIONAL -> {
                                when {
                                    phoneChangedSinceBase && !pcChangedSinceBase ->
                                        actions += SyncPlanAction.Upload(rawPath, phoneItem)
                                    pcChangedSinceBase && !phoneChangedSinceBase ->
                                        actions += SyncPlanAction.Download(rawPath, pcItem)
                                    else ->
                                        actions += SyncPlanAction.Conflict(
                                            rawPath,
                                            phoneItem,
                                            pcItem,
                                            "Both Android and Windows copies differ (SHA-256 mismatch)"
                                        )
                                }
                            }
                        }
                    }
                }

                // Only on Phone
                phoneItem != null && pcItem == null -> {
                    val wasDeletedOnPc = baselineHash != null && phoneItem.sha256.equals(baselineHash, true)
                    if (wasDeletedOnPc && direction != SyncDirection.BACKUP_ONLY && direction != SyncDirection.PHONE_TO_PC) {
                        actions += handleDeletion(rawPath, side = "PHONE", deletionPolicy)
                    } else if (direction != SyncDirection.PC_TO_PHONE) {
                        actions += SyncPlanAction.Upload(rawPath, phoneItem)
                    } else {
                        actions += handleDeletion(rawPath, side = "PHONE", deletionPolicy)
                    }
                }

                // Only on PC
                phoneItem == null && pcItem != null -> {
                    val wasDeletedOnPhone = baselineHash != null && pcItem.sha256.equals(baselineHash, true)
                    if (wasDeletedOnPhone && direction != SyncDirection.BACKUP_ONLY && direction != SyncDirection.PC_TO_PHONE) {
                        actions += handleDeletion(rawPath, side = "PC", deletionPolicy)
                    } else if (direction == SyncDirection.PC_TO_PHONE || direction == SyncDirection.BIDIRECTIONAL) {
                        actions += SyncPlanAction.Download(rawPath, pcItem)
                    } else if (direction == SyncDirection.PHONE_TO_PC) {
                        actions += handleDeletion(rawPath, side = "PC", deletionPolicy)
                    } else {
                        // BACKUP_ONLY never deletes files on PC
                        actions += SyncPlanAction.SkipIdentical(rawPath)
                    }
                }
            }
        }

        return SyncDryRunPlan(actions = actions, rejectedUnsafePaths = unsafePaths)
    }

    private fun handleDeletion(path: String, side: String, policy: DeletionPolicy): SyncPlanAction {
        return when (policy) {
            DeletionPolicy.NEVER_PROPAGATE, DeletionPolicy.ASK_BEFORE_DELETE ->
                SyncPlanAction.DeleteProtected(path, side, policy)
            DeletionPolicy.MOVE_TO_RECOVERY ->
                SyncPlanAction.MoveToRecovery(path, side)
            DeletionPolicy.APPROVED_MIRROR ->
                SyncPlanAction.DeleteApprovedMirror(path, side)
        }
    }

    private fun checkExclusion(
        relativePath: String,
        excludeDevArtifacts: Boolean,
        excludeSensitiveFiles: Boolean
    ): String? {
        val segments = relativePath.replace('\\', '/').split('/')
        val fileName = segments.lastOrNull().orEmpty()
        if (excludeSensitiveFiles && DeveloperExclusionFilter.isSensitiveFile(fileName)) {
            return "Excluded sensitive credential file ($fileName)"
        }
        if (excludeDevArtifacts && segments.any { it in DeveloperExclusionFilter.defaultIgnoredDirs }) {
            return "Excluded generated dev directory"
        }
        return null
    }

    /**
     * Scans a user-authorized Android Storage Access Framework tree URI (OpenDocumentTree)
     * with bounded traversal depth and streaming SHA-256 hashing.
     */
    fun scanAndroidSafTree(
        context: Context,
        treeUri: Uri,
        maxFiles: Int = 250
    ): Map<String, FileInventoryItem> {
        val result = linkedMapOf<String, FileInventoryItem>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return result

        fun walk(parentDocId: String, prefix: String, depth: Int) {
            if (depth > 8 || result.size >= maxFiles) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && result.size < maxFiles) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        val size = cursor.getLong(3)
                        val modified = cursor.getLong(4)
                        val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (!PathSafetyValidator.isSafeRelativePath(relPath)) continue

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (name !in DeveloperExclusionFilter.defaultIgnoredDirs) {
                                walk(docId, relPath, depth + 1)
                            }
                        } else {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val sha = context.contentResolver.openInputStream(docUri)?.use { stream ->
                                DeviceIdentityManager.computeStreamingSha256(stream)
                            } ?: continue
                            result[relPath] = FileInventoryItem(
                                relativePath = relPath,
                                sizeBytes = size,
                                modifiedAtMs = modified,
                                sha256 = sha
                            )
                        }
                    }
                }
            }
        }

        walk(rootDocId, "", 0)
        return result
    }
}
