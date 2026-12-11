package com.example.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.OpenableColumns
import com.example.core.database.ApexConnectDao
import com.example.core.database.ApexPreferencesStore
import com.example.core.database.ApexUserPreferences
import com.example.core.database.CapabilityPermissionEntity
import com.example.core.database.ClipboardEntryEntity
import com.example.core.database.LocalDeviceEntity
import com.example.core.database.PairedDeviceEntity
import com.example.core.database.SecurityEventEntity
import com.example.core.database.SharedLinkEntity
import com.example.core.database.TransferJobEntity
import com.example.core.protocol.MessageType
import com.example.core.protocol.PairingInvitation
import com.example.core.protocol.ProtocolConstants
import com.example.core.protocol.ProtocolEnvelope
import com.example.core.protocol.ProtocolErrorCode
import com.example.core.protocol.ReplayGuard
import com.example.core.protocol.SasVerifier
import com.example.core.security.AllowlistedCommand
import com.example.core.security.ApexCapability
import com.example.core.security.ClipboardSecurityGuard
import com.example.core.security.DeviceCategory
import com.example.core.security.DeviceIdentityManager
import com.example.core.security.DevicePlatform
import com.example.core.security.PathSafetyValidator
import com.example.core.security.TrustStatus
import com.example.engine.discovery.DiscoveredDevice
import com.example.engine.discovery.DiscoveryStatus
import com.example.engine.discovery.LanDiscoveryEngine
import com.example.engine.telemetry.DeviceTelemetryProvider
import com.example.engine.telemetry.LocalPhoneTelemetry
import com.example.engine.telemetry.RemotePcMetrics
import com.example.engine.transport.ActiveSessionInfo
import com.example.engine.transport.DiagnosticCheckResult
import com.example.engine.transport.SecureControlTransport
import com.example.ui.theme.ApexThemePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class PendingPairingSession(
    val invitation: PairingInvitation,
    val sasCode: String,
    val category: DeviceCategory = DeviceCategory.DEVELOPMENT_PC
)

sealed class AuthorizationDecision {
    data object Allowed : AuthorizationDecision()
    data class Denied(val errorCode: ProtocolErrorCode, val reason: String) : AuthorizationDecision()
}

class ApexConnectRepository(
    private val context: Context,
    private val dao: ApexConnectDao,
    private val prefsStore: ApexPreferencesStore,
    val identityManager: DeviceIdentityManager,
    private val telemetryProvider: DeviceTelemetryProvider,
    private val discoveryEngine: LanDiscoveryEngine,
    private val transport: SecureControlTransport,
    private val replayGuard: ReplayGuard,
    private val scope: CoroutineScope
) {
    val localDevice: Flow<LocalDeviceEntity?> = dao.observeLocalDevice()
    val pairedDevices: Flow<List<PairedDeviceEntity>> = dao.observePairedDevices()
    val allCapabilities: Flow<List<CapabilityPermissionEntity>> = dao.observeAllCapabilities()
    val transfers: Flow<List<TransferJobEntity>> = dao.observeTransfers()
    val clipboardEntries: Flow<List<ClipboardEntryEntity>> = dao.observeClipboardEntries()
    val sharedLinks: Flow<List<SharedLinkEntity>> = dao.observeSharedLinks()
    val securityEvents: Flow<List<SecurityEventEntity>> = dao.observeSecurityEvents()
    val preferences: Flow<ApexUserPreferences> = prefsStore.preferences

    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = discoveryEngine.discoveredDevices
    val discoveryStatus: StateFlow<DiscoveryStatus> = discoveryEngine.status
    val activeSession: StateFlow<ActiveSessionInfo?> = transport.session

    private val _phoneTelemetry = MutableStateFlow(telemetryProvider.snapshot())
    val phoneTelemetry: StateFlow<LocalPhoneTelemetry> = _phoneTelemetry.asStateFlow()

    private val _remotePcMetrics = MutableStateFlow<RemotePcMetrics?>(null)
    val remotePcMetrics: StateFlow<RemotePcMetrics?> = _remotePcMetrics.asStateFlow()

    private val _pendingPairing = MutableStateFlow<PendingPairingSession?>(null)
    val pendingPairing: StateFlow<PendingPairingSession?> = _pendingPairing.asStateFlow()

    private val _localInvitation = MutableStateFlow<PairingInvitation?>(null)
    val localInvitation: StateFlow<PairingInvitation?> = _localInvitation.asStateFlow()

    init {
        scope.launch {
            transport.incomingEnvelopes.collect { (authenticatedPeerId, envelope) ->
                handleIncomingEnvelope(authenticatedPeerId, envelope)
            }
        }
    }

    suspend fun ensureLocalIdentityInitialized(): LocalDeviceEntity = withContext(Dispatchers.IO) {
        val existing = dao.getLocalDevice()
        if (existing != null) {
            return@withContext existing
        }
        val keyPair = identityManager.getOrCreateKeyPair()
        val fingerprint = identityManager.computeFingerprint(keyPair.public)
        val entity = LocalDeviceEntity(
            id = 1,
            deviceId = "android-${UUID.randomUUID()}",
            displayName = DeviceIdentityManager.defaultDeviceName(),
            fingerprint = fingerprint,
            platform = "ANDROID",
            protocolVersion = ProtocolConstants.PROTOCOL_VERSION,
            createdAt = System.currentTimeMillis()
        )
        dao.upsertLocalDevice(entity)
        logSecurityEvent(
            severity = "INFO",
            eventType = "IDENTITY_CREATED",
            deviceId = entity.deviceId,
            summary = "Generated persistent EC P-256 identity (${identityManager.compactFingerprint(fingerprint)})"
        )
        entity
    }

    fun refreshPhoneTelemetry() {
        _phoneTelemetry.value = telemetryProvider.snapshot()
    }

    suspend fun startLanDiscovery() {
        val me = ensureLocalIdentityInitialized()
        val prefs = prefsStore.preferences.first()
        discoveryEngine.startDiscovery(
            myDeviceId = me.deviceId,
            myDisplayName = me.displayName,
            myFingerprintPrefix = identityManager.compactFingerprint(me.fingerprint),
            advertiseSelf = prefs.discoverableOnLan
        )
    }

    suspend fun triggerDiscoveryRefresh() {
        val me = ensureLocalIdentityInitialized()
        refreshPhoneTelemetry()
        discoveryEngine.sendManualProbe(
            myDeviceId = me.deviceId,
            myDisplayName = me.displayName,
            myFingerprintPrefix = identityManager.compactFingerprint(me.fingerprint)
        )
    }

    fun stopLanDiscovery() {
        discoveryEngine.stopDiscovery()
    }

    suspend fun generateLocalPairingInvitation(): PairingInvitation {
        val me = ensureLocalIdentityInitialized()
        val ip = telemetryProvider.readLocalLanIpv4().first ?: "0.0.0.0"
        val invitation = PairingInvitation(
            deviceId = me.deviceId,
            displayName = me.displayName,
            platform = "ANDROID",
            host = ip,
            port = ProtocolConstants.DEFAULT_CONTROL_PORT,
            fingerprint = me.fingerprint
        )
        _localInvitation.value = invitation
        logSecurityEvent(
            severity = "INFO",
            eventType = "PAIRING_INVITE_CREATED",
            deviceId = me.deviceId,
            summary = "Created short-lived 180s pairing invitation on $ip:${invitation.port}"
        )
        return invitation
    }

    suspend fun beginPairingFromInvitation(rawJson: String): Result<PendingPairingSession> {
        val invitation = PairingInvitation.parse(rawJson)
            ?: return Result.failure(IllegalArgumentException("Invalid Apex Connect pairing payload"))
        if (invitation.isExpired()) {
            logSecurityEvent("WARN", "PAIRING_EXPIRED", invitation.deviceId, "Rejected expired pairing invitation from ${invitation.displayName}")
            return Result.failure(IllegalStateException("Pairing invitation has expired (${ProtocolErrorCode.ERR_PAIRING_EXPIRED.wireCode})"))
        }
        if (!replayGuard.recordPairingAttemptAllowed(invitation.deviceId)) {
            logSecurityEvent("WARN", "PAIRING_THROTTLED", invitation.deviceId, "Rate-limited repeated pairing attempts for ${invitation.displayName}")
            return Result.failure(IllegalStateException("Too many pairing attempts; wait before retrying"))
        }
        val me = ensureLocalIdentityInitialized()
        val sas = SasVerifier.deriveVerificationCode(
            initiatorDeviceId = me.deviceId,
            responderDeviceId = invitation.deviceId,
            initiatorFingerprint = me.fingerprint,
            responderFingerprint = invitation.fingerprint,
            inviteNonce = invitation.inviteNonce
        )
        val pending = PendingPairingSession(invitation = invitation, sasCode = sas)
        _pendingPairing.value = pending
        return Result.success(pending)
    }

    suspend fun beginManualPairing(
        displayName: String,
        host: String,
        port: Int,
        fingerprint: String,
        platform: DevicePlatform = DevicePlatform.WINDOWS,
        category: DeviceCategory = DeviceCategory.DEVELOPMENT_PC
    ): Result<PendingPairingSession> {
        val cleanHost = host.trim()
        val cleanFp = fingerprint.trim().uppercase()
        if (cleanHost.isBlank()) return Result.failure(IllegalArgumentException("Enter a valid LAN IP address or hostname"))
        if (port !in 1..65535) return Result.failure(IllegalArgumentException("Port must be between 1 and 65535"))
        if (cleanFp.length < 16) {
            return Result.failure(IllegalArgumentException("Identity fingerprint required — IP address alone is never trusted"))
        }
        val peerId = "peer-${UUID.nameUUIDFromBytes(cleanFp.toByteArray(Charsets.UTF_8))}"
        val invitation = PairingInvitation(
            deviceId = peerId,
            displayName = displayName.trim().ifBlank { "Windows Workstation" },
            platform = platform.name,
            host = cleanHost,
            port = port,
            fingerprint = cleanFp
        )
        val me = ensureLocalIdentityInitialized()
        val sas = SasVerifier.deriveVerificationCode(
            initiatorDeviceId = me.deviceId,
            responderDeviceId = invitation.deviceId,
            initiatorFingerprint = me.fingerprint,
            responderFingerprint = invitation.fingerprint,
            inviteNonce = invitation.inviteNonce
        )
        val pending = PendingPairingSession(invitation = invitation, sasCode = sas, category = category)
        _pendingPairing.value = pending
        return Result.success(pending)
    }

    suspend fun beginPairingFromDiscovered(device: DiscoveredDevice): Result<PendingPairingSession> {
        return beginManualPairing(
            displayName = device.displayName,
            host = device.host,
            port = device.port,
            fingerprint = device.fingerprintPrefix,
            platform = device.platform,
            category = if (device.platform == DevicePlatform.WINDOWS) DeviceCategory.DEVELOPMENT_PC else DeviceCategory.PERSONAL_PHONE
        )
    }

    fun cancelPendingPairing() {
        _pendingPairing.value = null
    }

    /**
     * Finalizes mutual pairing after explicit user SAS confirmation.
     * Enforces deny-by-default: only baseline read capabilities are initially enabled.
     */
    suspend fun confirmPendingPairing(
        selectedCapabilities: Set<ApexCapability>,
        category: DeviceCategory
    ): Result<PairedDeviceEntity> = withContext(Dispatchers.IO) {
        val pending = _pendingPairing.value
            ?: return@withContext Result.failure(IllegalStateException("No active pairing session"))
        if (pending.invitation.isExpired()) {
            _pendingPairing.value = null
            return@withContext Result.failure(IllegalStateException("Pairing invitation expired"))
        }

        val now = System.currentTimeMillis()
        val device = PairedDeviceEntity(
            deviceId = pending.invitation.deviceId,
            displayName = pending.invitation.displayName,
            platform = pending.invitation.platform,
            category = category.name,
            fingerprint = pending.invitation.fingerprint,
            lastAddress = pending.invitation.host,
            port = pending.invitation.port,
            protocolVersion = pending.invitation.version,
            trustStatus = TrustStatus.TRUSTED.name,
            pairedAt = now,
            lastConnectedAt = null
        )
        dao.upsertPairedDevice(device)

        val permissions = ApexCapability.entries.map { cap ->
            CapabilityPermissionEntity(
                deviceId = device.deviceId,
                capabilityId = cap.id,
                granted = cap in selectedCapabilities,
                updatedAt = now
            )
        }
        dao.upsertCapabilities(permissions)
        _pendingPairing.value = null

        logSecurityEvent(
            severity = "INFO",
            eventType = "DEVICE_PAIRED",
            deviceId = device.deviceId,
            summary = "Paired ${device.displayName} (SAS ${pending.sasCode}) with ${selectedCapabilities.size}/${ApexCapability.entries.size} capabilities"
        )
        Result.success(device)
    }

    suspend fun connectToPairedDevice(device: PairedDeviceEntity): Result<ActiveSessionInfo> {
        val prefs = prefsStore.preferences.first()
        if (prefs.emergencyStopActive) {
            return Result.failure(IllegalStateException("Emergency Stop is active. Resume operations first."))
        }
        if (device.trustStatus != TrustStatus.TRUSTED.name) {
            return Result.failure(SecurityException("Device trust is ${device.trustStatus}; reconnect denied"))
        }
        val me = ensureLocalIdentityInitialized()
        val result = transport.connectToPinnedPeer(
            localDeviceId = me.deviceId,
            localDisplayName = me.displayName,
            peerDeviceId = device.deviceId,
            peerDisplayName = device.displayName,
            peerHost = device.lastAddress,
            peerPort = device.port,
            expectedFingerprint = device.fingerprint
        )
        result.onSuccess {
            dao.updateConnectionEndpoint(device.deviceId, System.currentTimeMillis(), device.lastAddress, device.port)
            logSecurityEvent("INFO", "SESSION_AUTHENTICATED", device.deviceId, "Authenticated session established with ${device.displayName} at ${device.lastAddress}:${device.port}")
        }.onFailure { err ->
            logSecurityEvent("WARN", "CONNECTION_FAILED", device.deviceId, "Connection to ${device.displayName} (${device.lastAddress}:${device.port}) failed: ${err.message}")
        }
        return result
    }

    fun disconnectActiveSession() {
        val active = transport.session.value
        transport.disconnect()
        _remotePcMetrics.value = null
        if (active != null) {
            scope.launch(Dispatchers.IO) {
                logSecurityEvent("INFO", "SESSION_CLOSED", active.peerDeviceId, "Closed session with ${active.peerDisplayName}")
            }
        }
    }

    suspend fun toggleCapability(deviceId: String, capability: ApexCapability, granted: Boolean) {
        val now = System.currentTimeMillis()
        dao.upsertCapability(
            CapabilityPermissionEntity(
                deviceId = deviceId,
                capabilityId = capability.id,
                granted = granted,
                updatedAt = now
            )
        )
        if (capability == ApexCapability.REMOTE_INPUT && !granted) {
            transport.setRemoteInputActive(false)
        }
        logSecurityEvent(
            severity = if (granted && capability.risk.name == "CRITICAL") "WARN" else "INFO",
            eventType = if (granted) "CAPABILITY_GRANTED" else "CAPABILITY_REVOKED",
            deviceId = deviceId,
            summary = "${if (granted) "Enabled" else "Revoked"} ${capability.id} for device"
        )
    }

    suspend fun renamePairedDevice(deviceId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isNotEmpty()) {
            dao.renamePairedDevice(deviceId, clean)
        }
    }

    suspend fun revokeDeviceTrust(deviceId: String) {
        val now = System.currentTimeMillis()
        dao.updateTrustStatus(deviceId, TrustStatus.REVOKED.name)
        dao.revokeAllCapabilitiesForDevice(deviceId, now)
        if (transport.session.value?.peerDeviceId == deviceId) {
            transport.disconnect()
            _remotePcMetrics.value = null
        }
        logSecurityEvent(
            severity = "CRITICAL",
            eventType = "TRUST_REVOKED",
            deviceId = deviceId,
            summary = "Revoked device trust, terminated active session, and cleared capabilities"
        )
    }

    suspend fun forgetDevice(deviceId: String) {
        if (transport.session.value?.peerDeviceId == deviceId) {
            transport.disconnect()
            _remotePcMetrics.value = null
        }
        dao.deleteCapabilitiesForDevice(deviceId)
        dao.deletePairedDevice(deviceId)
        logSecurityEvent("WARN", "DEVICE_FORGOTTEN", deviceId, "Removed device and pinned identity from local trust store")
    }

    /**
     * Authorizes any incoming request based on transport-authenticated peer identity (never envelope claim alone).
     */
    suspend fun authorizeRequest(
        authenticatedPeerId: String,
        capabilityId: String,
        nonce: String?,
        timestampMs: Long
    ): AuthorizationDecision {
        val prefs = prefsStore.preferences.first()
        if (prefs.emergencyStopActive) {
            return AuthorizationDecision.Denied(ProtocolErrorCode.ERR_EMERGENCY_STOP, "Emergency Stop is active")
        }
        val peer = dao.getPairedDevice(authenticatedPeerId)
        if (peer == null || peer.trustStatus != TrustStatus.TRUSTED.name) {
            return AuthorizationDecision.Denied(ProtocolErrorCode.ERR_UNTRUSTED_PEER, "Peer is not trusted")
        }
        if (!replayGuard.validateFreshness(authenticatedPeerId, nonce, timestampMs)) {
            return AuthorizationDecision.Denied(ProtocolErrorCode.ERR_REPLAY_DETECTED, "Stale timestamp or replayed nonce")
        }
        val granted = dao.isCapabilityGranted(authenticatedPeerId, capabilityId) == true
        if (!granted) {
            return AuthorizationDecision.Denied(ProtocolErrorCode.ERR_CAPABILITY_DENIED, "Capability $capabilityId not approved")
        }
        return AuthorizationDecision.Allowed
    }

    suspend fun activateEmergencyStop() {
        val now = System.currentTimeMillis()
        val activePeer = transport.session.value
        if (activePeer != null) {
            val me = ensureLocalIdentityInitialized()
            transport.sendEnvelope(
                ProtocolEnvelope(
                    messageType = MessageType.EMERGENCY_STOP,
                    sourceDeviceId = me.deviceId,
                    targetDeviceId = activePeer.peerDeviceId,
                    payload = mapOf("reason" to "User activated Emergency Stop")
                )
            )
        }
        transport.setRemoteInputActive(false)
        transport.disconnect()
        _remotePcMetrics.value = null
        dao.pauseAllActiveTransfers(now)
        prefsStore.setEmergencyStop(true)
        logSecurityEvent(
            severity = "CRITICAL",
            eventType = "EMERGENCY_STOP_ACTIVATED",
            deviceId = activePeer?.peerDeviceId,
            summary = "Emergency Stop halted remote input, disconnected sessions, and paused active transfers"
        )
    }

    suspend fun resumeFromEmergencyStop() {
        prefsStore.setEmergencyStop(false)
        logSecurityEvent(
            severity = "INFO",
            eventType = "EMERGENCY_STOP_CLEARED",
            deviceId = null,
            summary = "User manually resumed Apex Connect operations"
        )
    }

    /**
     * Stage a user-selected Android Storage Access Framework document URI for integrity-verified transfer.
     * Uses streaming SHA-256 so large files are never loaded into memory.
     */
    suspend fun stageFileTransferFromUri(
        uri: Uri,
        targetDevice: PairedDeviceEntity?,
        conflictPolicy: String
    ): Result<TransferJobEntity> = withContext(Dispatchers.IO) {
        val prefs = prefsStore.preferences.first()
        if (prefs.emergencyStopActive) {
            return@withContext Result.failure(IllegalStateException("Emergency Stop active"))
        }
        val resolver = context.contentResolver
        var fileName = "shared_file_${System.currentTimeMillis()}"
        var fileSize = 0L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) fileName = cursor.getString(nameIdx)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
            }
        }

        if (!PathSafetyValidator.isSafeRelativePath(fileName)) {
            logSecurityEvent("WARN", "UNSAFE_FILENAME_REJECTED", targetDevice?.deviceId, "Rejected unsafe transfer path: $fileName")
            return@withContext Result.failure(SecurityException("Unsafe filename rejected (${ProtocolErrorCode.ERR_INVALID_PATH.wireCode})"))
        }

        val sha256 = resolver.openInputStream(uri)?.use { stream ->
            DeviceIdentityManager.computeStreamingSha256(stream)
        } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected file URI"))

        val now = System.currentTimeMillis()
        val active = transport.session.value
        val deviceId = targetDevice?.deviceId ?: active?.peerDeviceId ?: "queued-local"
        val deviceName = targetDevice?.displayName ?: active?.peerDisplayName ?: "Awaiting Connected PC"
        val status = if (active != null && active.peerDeviceId == deviceId) "AWAITING_APPROVAL" else "QUEUED"

        val job = TransferJobEntity(
            transferId = UUID.randomUUID().toString(),
            deviceId = deviceId,
            deviceName = deviceName,
            direction = "SEND",
            fileName = fileName,
            relativePath = fileName,
            totalBytes = fileSize,
            transferredBytes = 0L,
            sha256 = sha256,
            status = status,
            conflictPolicy = conflictPolicy,
            createdAt = now,
            updatedAt = now
        )
        dao.upsertTransfer(job)

        if (active != null && active.peerDeviceId == deviceId) {
            val me = ensureLocalIdentityInitialized()
            transport.sendEnvelope(
                ProtocolEnvelope(
                    messageType = MessageType.REQUEST,
                    sourceDeviceId = me.deviceId,
                    targetDeviceId = deviceId,
                    capability = ApexCapability.FILE_SEND.id,
                    payload = mapOf(
                        "transferId" to job.transferId,
                        "fileName" to job.fileName,
                        "relativePath" to job.relativePath,
                        "totalBytes" to job.totalBytes,
                        "sha256" to job.sha256,
                        "chunkSize" to ProtocolConstants.DEFAULT_CHUNK_SIZE,
                        "conflictPolicy" to conflictPolicy
                    )
                )
            )
        }
        Result.success(job)
    }

    suspend fun updateTransferStatus(transferId: String, newStatus: String) {
        dao.updateTransferProgress(transferId, newStatus, 0L, System.currentTimeMillis())
    }

    suspend fun clearCompletedTransfers() = dao.clearCompletedTransfers()

    suspend fun shareClipboardText(rawText: String, forceOverrideSensitive: Boolean = false): Result<String> {
        val prefs = prefsStore.preferences.first()
        if (prefs.emergencyStopActive) {
            return Result.failure(IllegalStateException("Emergency Stop active"))
        }
        val text = rawText.trim()
        if (text.isEmpty()) return Result.failure(IllegalArgumentException("Clipboard content is empty"))
        if (text.toByteArray(Charsets.UTF_8).size > ClipboardSecurityGuard.MAX_CLIPBOARD_BYTES) {
            return Result.failure(IllegalArgumentException("Clipboard payload exceeds 64 KiB security limit"))
        }
        val inspection = ClipboardSecurityGuard.inspect(text)
        if (inspection.isSensitive && prefs.autoRedactSensitiveClipboard && !forceOverrideSensitive) {
            logSecurityEvent(
                severity = "WARN",
                eventType = "CLIPBOARD_SECRET_BLOCKED",
                deviceId = transport.session.value?.peerDeviceId,
                summary = "Blocked sensitive clipboard sync: ${inspection.reason}"
            )
            return Result.failure(SecurityException("Blocked: ${inspection.reason}. Sensitive values are excluded from automatic sync."))
        }

        val me = ensureLocalIdentityInitialized()
        if (prefs.clipboardHistoryEnabled && !inspection.isSensitive) {
            dao.insertClipboardEntry(
                ClipboardEntryEntity(
                    sourceDeviceId = me.deviceId,
                    sourceDeviceName = me.displayName,
                    contentPreview = inspection.truncatedPreview,
                    contentType = inspection.contentType,
                    sensitiveBlocked = false,
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        if (inspection.contentType == "URL") {
            dao.insertSharedLink(
                SharedLinkEntity(
                    sourceDeviceId = me.deviceId,
                    sourceDeviceName = me.displayName,
                    url = text,
                    title = text.removePrefix("https://").removePrefix("http://").take(48),
                    schemeSafe = ClipboardSecurityGuard.isSafeHttpUri(text),
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        val active = transport.session.value
        return if (active != null) {
            val sendRes = transport.sendEnvelope(
                ProtocolEnvelope(
                    messageType = MessageType.EVENT,
                    sourceDeviceId = me.deviceId,
                    targetDeviceId = active.peerDeviceId,
                    capability = ApexCapability.CLIPBOARD_WRITE.id,
                    payload = mapOf(
                        "content" to text,
                        "contentType" to inspection.contentType
                    )
                )
            )
            if (sendRes.isSuccess) Result.success("Sent securely to ${active.peerDisplayName}")
            else Result.failure(sendRes.exceptionOrNull() ?: IllegalStateException("Send failed"))
        } else {
            Result.success("Saved to local Apex clipboard inbox (connect a paired PC to push over LAN)")
        }
    }

    fun readAndroidClipboardForeground(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    fun copyToAndroidClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    suspend fun togglePinClipboard(id: Long, pinned: Boolean) = dao.setClipboardPinned(id, pinned)
    suspend fun deleteClipboardEntry(id: Long) = dao.deleteClipboardEntry(id)
    suspend fun clearClipboardHistory() = dao.clearClipboardHistory()
    suspend fun deleteSharedLink(id: Long) = dao.deleteSharedLink(id)

    suspend fun sendRemoteCommand(
        capability: ApexCapability,
        action: String,
        params: Map<String, Any?> = emptyMap()
    ): Result<String> {
        val prefs = prefsStore.preferences.first()
        if (prefs.emergencyStopActive) {
            return Result.failure(IllegalStateException("Emergency Stop is active"))
        }
        val active = transport.session.value
            ?: return Result.failure(IllegalStateException("Connect to a paired Windows PC first"))

        val granted = dao.isCapabilityGranted(active.peerDeviceId, capability.id) == true
        if (!granted) {
            logSecurityEvent("WARN", "LOCAL_CAPABILITY_GATE", active.peerDeviceId, "Blocked $action because ${capability.id} is disabled")
            return Result.failure(SecurityException("Enable '${capability.displayName}' for ${active.peerDisplayName} first"))
        }

        if (capability == ApexCapability.SYSTEM_COMMAND_INVOKE) {
            val cmdId = params["commandId"] as? String ?: ""
            if (!AllowlistedCommand.isAllowlisted(cmdId)) {
                return Result.failure(SecurityException("Command '$cmdId' is not in the allowlisted registry"))
            }
        }

        val me = ensureLocalIdentityInitialized()
        val result = transport.sendEnvelope(
            ProtocolEnvelope(
                messageType = MessageType.REQUEST,
                sourceDeviceId = me.deviceId,
                targetDeviceId = active.peerDeviceId,
                capability = capability.id,
                payload = mapOf("action" to action) + params
            )
        )
        return result.map { "Dispatched $action to ${active.peerDisplayName}" }
    }

    fun setRemoteInputSession(active: Boolean) {
        transport.setRemoteInputActive(active)
    }

    fun triggerLocalHapticPulse(durationMs: Long = 60L) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(durationMs)
                }
            }
        }
    }

    suspend fun runDiagnostics(probeHost: String?, probePort: Int): List<DiagnosticCheckResult> {
        val me = ensureLocalIdentityInitialized()
        val telemetry = telemetryProvider.snapshot()
        _phoneTelemetry.value = telemetry
        val results = mutableListOf<DiagnosticCheckResult>()

        results += DiagnosticCheckResult(
            title = "Local Network Interface",
            passed = telemetry.localIpv4Address != null,
            detail = if (telemetry.localIpv4Address != null) {
                "${telemetry.networkType} (${telemetry.networkInterfaceName}) • ${telemetry.localIpv4Address}"
            } else {
                "No active LAN IPv4 address detected — connect to local Wi-Fi or hotspot"
            }
        )

        val discState = discoveryEngine.status.value
        results += DiagnosticCheckResult(
            title = "mDNS / Android NSD Service",
            passed = discState.nsdAvailable,
            detail = if (discState.nsdAvailable) {
                "Service type _apexconnect._tcp. • Scanning=${discState.isScanning}, Advertising=${discState.isAdvertising}"
            } else {
                "NSD service unavailable on this device"
            }
        )

        results += transport.runLoopbackProtocolSelfCheck(me.deviceId)

        val prefs = prefsStore.preferences.first()
        results += DiagnosticCheckResult(
            title = "Emergency Stop & Capability Gate",
            passed = true,
            detail = if (prefs.emergencyStopActive) {
                "Emergency Stop ACTIVE — all remote sessions & transfers halted"
            } else {
                "Deny-by-default authorization active; Emergency Stop armed"
            }
        )

        if (!probeHost.isNullOrBlank()) {
            results += transport.probeTcpReachability(probeHost.trim(), probePort)
        }

        return results
    }

    suspend fun setTheme(preset: ApexThemePreset) = prefsStore.setTheme(preset)
    suspend fun setDiscoverable(enabled: Boolean) {
        prefsStore.setDiscoverable(enabled)
        if (enabled) startLanDiscovery() else stopLanDiscovery()
    }
    suspend fun setWifiOnlyTransfers(enabled: Boolean) = prefsStore.setWifiOnlyTransfers(enabled)
    suspend fun setClipboardHistoryEnabled(enabled: Boolean) = prefsStore.setClipboardHistoryEnabled(enabled)
    suspend fun setAutoRedactClipboard(enabled: Boolean) = prefsStore.setAutoRedactClipboard(enabled)
    suspend fun setNotificationMirrorEnabled(enabled: Boolean) = prefsStore.setNotificationMirrorEnabled(enabled)
    suspend fun setOnboardingCompleted(completed: Boolean) = prefsStore.setOnboardingCompleted(completed)
    suspend fun setConflictPolicy(policy: String) = prefsStore.setConflictPolicy(policy)

    private suspend fun handleIncomingEnvelope(authenticatedPeerId: String, envelope: ProtocolEnvelope) {
        when (envelope.messageType) {
            MessageType.EMERGENCY_STOP -> {
                transport.setRemoteInputActive(false)
                transport.disconnect()
                logSecurityEvent("CRITICAL", "PEER_EMERGENCY_STOP", authenticatedPeerId, "Peer activated Emergency Stop; session terminated")
            }
            MessageType.PING -> {
                val me = ensureLocalIdentityInitialized()
                transport.sendEnvelope(
                    ProtocolEnvelope(
                        messageType = MessageType.PONG,
                        correlationId = envelope.messageId,
                        sourceDeviceId = me.deviceId,
                        targetDeviceId = authenticatedPeerId,
                        status = "success"
                    )
                )
            }
            MessageType.RESPONSE, MessageType.EVENT -> {
                when (envelope.capability) {
                    ApexCapability.SYSTEM_METRICS_READ.id -> {
                        val p = envelope.payload
                        val active = transport.session.value
                        _remotePcMetrics.value = RemotePcMetrics(
                            deviceId = authenticatedPeerId,
                            deviceName = active?.peerDisplayName ?: "Windows PC",
                            available = true,
                            cpuPercent = (p["cpuPercent"] as? Number)?.toFloat(),
                            cpuCoreCount = (p["cpuCoreCount"] as? Number)?.toInt(),
                            processorName = p["processorName"] as? String,
                            memoryUsedGb = (p["memoryUsedGb"] as? Number)?.toFloat(),
                            memoryTotalGb = (p["memoryTotalGb"] as? Number)?.toFloat(),
                            diskFreeGb = (p["diskFreeGb"] as? Number)?.toFloat(),
                            diskTotalGb = (p["diskTotalGb"] as? Number)?.toFloat(),
                            networkDownMbps = (p["networkDownMbps"] as? Number)?.toFloat(),
                            networkUpMbps = (p["networkUpMbps"] as? Number)?.toFloat(),
                            uptimeHours = (p["uptimeHours"] as? Number)?.toFloat(),
                            osVersion = p["osVersion"] as? String,
                            laptopBatteryPercent = (p["laptopBatteryPercent"] as? Number)?.toInt(),
                            gpuPercent = (p["gpuPercent"] as? Number)?.toFloat(),
                            cpuTempCelsius = (p["cpuTempCelsius"] as? Number)?.toFloat(),
                            sampledAt = System.currentTimeMillis()
                        )
                    }
                    ApexCapability.CLIPBOARD_READ.id, ApexCapability.CLIPBOARD_WRITE.id -> {
                        val content = envelope.payload["content"] as? String ?: return
                        val inspection = ClipboardSecurityGuard.inspect(content)
                        val prefs = prefsStore.preferences.first()
                        if (inspection.isSensitive && prefs.autoRedactSensitiveClipboard) {
                            logSecurityEvent("WARN", "INCOMING_SECRET_REDACTED", authenticatedPeerId, "Redacted incoming sensitive clipboard item")
                            return
                        }
                        if (prefs.clipboardHistoryEnabled) {
                            dao.insertClipboardEntry(
                                ClipboardEntryEntity(
                                    sourceDeviceId = authenticatedPeerId,
                                    sourceDeviceName = transport.session.value?.peerDisplayName ?: "Paired PC",
                                    contentPreview = inspection.truncatedPreview,
                                    contentType = inspection.contentType,
                                    sensitiveBlocked = false,
                                    createdAt = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            }
            MessageType.REQUEST -> {
                val cap = envelope.capability ?: return
                val decision = authorizeRequest(authenticatedPeerId, cap, envelope.nonce, envelope.timestamp)
                val me = ensureLocalIdentityInitialized()
                when (decision) {
                    is AuthorizationDecision.Denied -> {
                        logSecurityEvent("WARN", "REQUEST_DENIED", authenticatedPeerId, "Denied $cap: ${decision.reason}")
                        transport.sendEnvelope(
                            ProtocolEnvelope(
                                messageType = MessageType.RESPONSE,
                                correlationId = envelope.messageId,
                                sourceDeviceId = me.deviceId,
                                targetDeviceId = authenticatedPeerId,
                                status = "denied",
                                errorCode = decision.errorCode.wireCode,
                                errorMessage = decision.reason
                            )
                        )
                    }
                    AuthorizationDecision.Allowed -> {
                        if (cap == ApexCapability.DEVICE_BATTERY_READ.id) {
                            val snap = telemetryProvider.snapshot()
                            transport.sendEnvelope(
                                ProtocolEnvelope(
                                    messageType = MessageType.RESPONSE,
                                    correlationId = envelope.messageId,
                                    sourceDeviceId = me.deviceId,
                                    targetDeviceId = authenticatedPeerId,
                                    capability = cap,
                                    status = "success",
                                    payload = mapOf(
                                        "batteryPercent" to snap.batteryPercent,
                                        "isCharging" to snap.isCharging,
                                        "storageFreeBytes" to snap.storageFreeBytes,
                                        "storageTotalBytes" to snap.storageTotalBytes,
                                        "networkType" to snap.networkType
                                    )
                                )
                            )
                        } else if (cap == ApexCapability.DEVICE_FIND.id) {
                            triggerLocalHapticPulse(500L)
                            logSecurityEvent("INFO", "FIND_DEVICE_TRIGGERED", authenticatedPeerId, "Peer triggered Find Device alert")
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    suspend fun logSecurityEvent(severity: String, eventType: String, deviceId: String?, summary: String) {
        dao.insertSecurityEvent(
            SecurityEventEntity(
                severity = severity,
                eventType = eventType,
                deviceId = deviceId,
                summary = summary,
                timestamp = System.currentTimeMillis()
            )
        )
    }
}
