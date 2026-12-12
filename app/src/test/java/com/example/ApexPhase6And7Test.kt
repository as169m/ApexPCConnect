package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.ApexConnectDatabase
import com.example.core.database.BuildHistoryEntity
import com.example.core.database.DeveloperWorkspaceEntity
import com.example.core.database.SyncConflictEntity
import com.example.core.database.SyncJobEntity
import com.example.engine.developer.ApprovedBuildTask
import com.example.engine.developer.BuildLogRedactor
import com.example.engine.developer.DevProjectType
import com.example.engine.developer.DevUrlLanHelper
import com.example.engine.sync.DeletionPolicy
import com.example.engine.sync.FileInventoryItem
import com.example.engine.sync.FolderSyncEngine
import com.example.engine.sync.SyncDirection
import com.example.engine.sync.SyncPlanAction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApexPhase6And7Test {

    @Test
    fun `build log redactor scrubs secrets tokens private keys and jwt while preserving normal output`() {
        val raw = """
            > Task :app:assembleDebug
            Using Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdef1234567890
            STRIPE_API_KEY=sk-live-1234567890abcdefghij1234
            DB_PASSWORD="SuperSecretPassword123!"
            GITHUB_TOKEN=ghp_1234567890abcdef1234567890abcdef1234
            AWS_KEY=AKIAIOSFODNN7EXAMPLE
            -----BEGIN RSA PRIVATE KEY-----
            MIIEowIBAAKCAQEAtestkeydata
            -----END RSA PRIVATE KEY-----
            BUILD SUCCESSFUL in 4s
        """.trimIndent()

        val sanitized = BuildLogRedactor.sanitize(raw)

        assertTrue(sanitized.contains("> Task :app:assembleDebug"))
        assertTrue(sanitized.contains("BUILD SUCCESSFUL in 4s"))
        assertFalse(sanitized.contains("SuperSecretPassword123"))
        assertFalse(sanitized.contains("sk-live-1234567890"))
        assertFalse(sanitized.contains("ghp_1234567890"))
        assertFalse(sanitized.contains("AKIAIOSFODNN7EXAMPLE"))
        assertFalse(sanitized.contains("MIIEowIBAAKCAQEAtestkeydata"))
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
        assertTrue(sanitized.contains("[REDACTED_PRIVATE_KEY]"))
        assertTrue(sanitized.contains("[REDACTED_TOKEN]"))
    }

    @Test
    fun `dev url lan helper rewrites loopback urls and blocks unsafe schemes or bad ips`() {
        val rewritten = DevUrlLanHelper.rewriteLocalhostToLan("http://localhost:5173/dashboard?tab=1", "192.168.1.42")
        assertTrue(rewritten.isSuccess)
        val ok = rewritten.getOrThrow()
        assertEquals("http://192.168.1.42:5173/dashboard?tab=1", ok.lanUrl)
        assertEquals("192.168.1.42", ok.targetHost)
        assertEquals(5173, ok.targetPort)
        assertTrue(ok.wasRewritten)

        val loopbackZero = DevUrlLanHelper.rewriteLocalhostToLan("http://0.0.0.0:3000/api", "10.0.0.15")
        assertTrue(loopbackZero.isSuccess)
        assertEquals("http://10.0.0.15:3000/api", loopbackZero.getOrThrow().lanUrl)

        val loopback127 = DevUrlLanHelper.rewriteLocalhostToLan("https://127.0.0.1:8443/health", "192.168.1.50")
        assertTrue(loopback127.isSuccess)
        assertEquals("https://192.168.1.50:8443/health", loopback127.getOrThrow().lanUrl)

        assertTrue(DevUrlLanHelper.rewriteLocalhostToLan("javascript:alert(1)", "192.168.1.42").isFailure)
        assertTrue(DevUrlLanHelper.rewriteLocalhostToLan("file:///etc/passwd", "192.168.1.42").isFailure)
        assertTrue(DevUrlLanHelper.rewriteLocalhostToLan("http://localhost:3000", "999.999.1.1").isFailure)
    }

    @Test
    fun `approved build task registry allows fixed non-shell tasks and blocks arbitrary commands`() {
        assertTrue(ApprovedBuildTask.isApprovedTask("gradle.assembleDebug"))
        assertTrue(ApprovedBuildTask.isApprovedTask("gradle.testDebugUnitTest"))
        assertTrue(ApprovedBuildTask.isApprovedTask("npm.build"))
        assertTrue(ApprovedBuildTask.isApprovedTask("pytest.unit"))
        assertTrue(ApprovedBuildTask.isApprovedTask("project.backup"))

        assertFalse(ApprovedBuildTask.isApprovedTask("cmd.exe /c whoami"))
        assertFalse(ApprovedBuildTask.isApprovedTask("powershell -Command rm -rf /"))
        assertFalse(ApprovedBuildTask.isApprovedTask("bash -c curl evil.test"))

        val androidTasks = ApprovedBuildTask.tasksFor(DevProjectType.ANDROID_STUDIO)
        assertTrue(androidTasks.any { it.id == "gradle.assembleDebug" && it.producesApk })
    }

    @Test
    fun `folder sync engine skips identical hashes despite clock skew and flags real conflicts`() {
        val phone = mapOf(
            "docs/readme.md" to FileInventoryItem("docs/readme.md", 120, modifiedAtMs = 1_000_000L, sha256 = "aaa111"),
            "notes/todo.txt" to FileInventoryItem("notes/todo.txt", 240, modifiedAtMs = 2_000_000L, sha256 = "phone_new_hash"),
            "photos/new.jpg" to FileInventoryItem("photos/new.jpg", 5000, modifiedAtMs = 3_000_000L, sha256 = "new_phone_hash")
        )
        val pc = mapOf(
            // Different timestamp (clock skew) but identical SHA-256 -> must skip cleanly
            "docs/readme.md" to FileInventoryItem("docs/readme.md", 120, modifiedAtMs = 9_999_999L, sha256 = "aaa111"),
            // Diverged on both sides since baseline -> must surface Conflict, never silent overwrite
            "notes/todo.txt" to FileInventoryItem("notes/todo.txt", 260, modifiedAtMs = 2_005_000L, sha256 = "pc_new_hash")
        )
        val baseline = mapOf(
            "docs/readme.md" to "aaa111",
            "notes/todo.txt" to "base_old_hash"
        )

        val plan = FolderSyncEngine.computePlan(
            direction = SyncDirection.BIDIRECTIONAL,
            deletionPolicy = DeletionPolicy.NEVER_PROPAGATE,
            phoneInventory = phone,
            pcInventory = pc,
            lastBaselineHashes = baseline
        )

        assertEquals(listOf("docs/readme.md"), plan.skipped.map { it.relativePath })
        assertEquals(listOf("photos/new.jpg"), plan.uploads.map { it.relativePath })
        assertEquals(1, plan.conflicts.size)
        assertEquals("notes/todo.txt", plan.conflicts.first().relativePath)
    }

    @Test
    fun `folder sync engine enforces deletion policies safely and rejects traversal and secrets`() {
        val phone = mapOf(
            "kept_on_phone.txt" to FileInventoryItem("kept_on_phone.txt", 100, 1000L, "base_hash_1"),
            "../evil.txt" to FileInventoryItem("../evil.txt", 10, 1000L, "bad1"),
            "CON.txt" to FileInventoryItem("CON.txt", 10, 1000L, "bad2"),
            "app/node_modules/pkg/index.js" to FileInventoryItem("app/node_modules/pkg/index.js", 50, 1000L, "nm1"),
            "backend/.env" to FileInventoryItem("backend/.env", 50, 1000L, "env1"),
            "certs/server.key" to FileInventoryItem("certs/server.key", 50, 1000L, "key1")
        )
        val baseline = mapOf("kept_on_phone.txt" to "base_hash_1")

        // Default policy: NEVER_PROPAGATE protects file deleted on PC
        val protectedPlan = FolderSyncEngine.computePlan(
            direction = SyncDirection.BIDIRECTIONAL,
            deletionPolicy = DeletionPolicy.NEVER_PROPAGATE,
            phoneInventory = phone,
            pcInventory = emptyMap(),
            lastBaselineHashes = baseline
        )
        assertEquals(setOf("../evil.txt", "CON.txt"), protectedPlan.rejectedUnsafePaths.toSet())
        assertEquals(
            setOf("app/node_modules/pkg/index.js", "backend/.env", "certs/server.key"),
            protectedPlan.excluded.map { it.relativePath }.toSet()
        )
        assertEquals(1, protectedPlan.protectedDeletes.size)
        assertEquals("kept_on_phone.txt", protectedPlan.protectedDeletes.first().relativePath)
        assertTrue(protectedPlan.mirrorDeletes.isEmpty())

        // MOVE_TO_RECOVERY stages deletion into .apex_recovery/
        val recoveryPlan = FolderSyncEngine.computePlan(
            direction = SyncDirection.BIDIRECTIONAL,
            deletionPolicy = DeletionPolicy.MOVE_TO_RECOVERY,
            phoneInventory = mapOf("kept_on_phone.txt" to phone.getValue("kept_on_phone.txt")),
            pcInventory = emptyMap(),
            lastBaselineHashes = baseline
        )
        assertEquals(1, recoveryPlan.recoveryMoves.size)
        assertTrue(recoveryPlan.actions.first() is SyncPlanAction.MoveToRecovery)

        // APPROVED_MIRROR explicitly plans mirror delete only when selected
        val mirrorPlan = FolderSyncEngine.computePlan(
            direction = SyncDirection.BIDIRECTIONAL,
            deletionPolicy = DeletionPolicy.APPROVED_MIRROR,
            phoneInventory = mapOf("kept_on_phone.txt" to phone.getValue("kept_on_phone.txt")),
            pcInventory = emptyMap(),
            lastBaselineHashes = baseline
        )
        assertEquals(1, mirrorPlan.mirrorDeletes.size)
    }

    @Test
    fun `room v2 database persists developer workspaces builds sync jobs and conflicts`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ApexConnectDatabase::class.java
        ).allowMainThreadQueries().build()

        try {
            val dao = db.dao()
            val now = 1_796_990_000_000L

            dao.upsertWorkspace(
                DeveloperWorkspaceEntity(
                    workspaceId = "ws-test-1",
                    name = "AttendanceApp",
                    projectType = DevProjectType.ANDROID_STUDIO.name,
                    windowsPath = "C:\\Projects\\AttendanceApp",
                    androidUri = null,
                    gitRemoteUrl = null,
                    ideName = "Android Studio",
                    defaultDevPort = 8080,
                    pairedDeviceId = "win-1",
                    createdAt = now,
                    updatedAt = now
                )
            )
            dao.upsertBuildRecord(
                BuildHistoryEntity(
                    buildId = "bld-test-1",
                    workspaceId = "ws-test-1",
                    workspaceName = "AttendanceApp",
                    taskId = "gradle.assembleDebug",
                    taskName = "Gradle Debug APK",
                    status = "SUCCEEDED",
                    exitCode = 0,
                    sanitizedLog = BuildLogRedactor.sanitize("BUILD SUCCESSFUL"),
                    artifactName = "app-debug.apk",
                    artifactSha256 = "deadbeef",
                    artifactSizeBytes = 4_200_000L,
                    startedAt = now,
                    finishedAt = now + 5000L
                )
            )
            dao.upsertSyncJob(
                SyncJobEntity(
                    jobId = "sync-test-1",
                    name = "Documents Backup",
                    deviceId = "win-1",
                    deviceName = "DevPC",
                    androidFolderUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments",
                    androidFolderLabel = "Documents",
                    windowsFolderPath = "C:\\Users\\Dev\\Sync\\Documents",
                    direction = SyncDirection.BIDIRECTIONAL.name,
                    deletionPolicy = DeletionPolicy.NEVER_PROPAGATE.name,
                    conflictStrategy = "ASK",
                    scheduleMode = "MANUAL",
                    excludeDevArtifacts = true,
                    excludeSensitiveFiles = true,
                    enabled = true,
                    lastSyncAt = null,
                    lastSyncSummary = null,
                    createdAt = now,
                    updatedAt = now
                )
            )
            dao.upsertSyncConflict(
                SyncConflictEntity(
                    conflictId = "sync-test-1:notes.txt",
                    jobId = "sync-test-1",
                    jobName = "Documents Backup",
                    relativePath = "notes.txt",
                    phoneSizeBytes = 128L,
                    pcSizeBytes = 140L,
                    phoneModifiedAt = now,
                    pcModifiedAt = now + 100L,
                    phoneSha256 = "hash_phone",
                    pcSha256 = "hash_pc",
                    detectedAt = now
                )
            )

            assertEquals(1, dao.observeWorkspaces().first().size)
            assertEquals("app-debug.apk", dao.observeBuildHistory().first().first().artifactName)
            assertEquals(1, dao.observeSyncJobs().first().size)
            assertEquals(1, dao.observeOpenSyncConflicts().first().size)

            dao.resolveSyncConflict("sync-test-1:notes.txt", "KEEP_BOTH")
            assertTrue(dao.observeOpenSyncConflicts().first().isEmpty())
        } finally {
            db.close()
        }
    }
}
