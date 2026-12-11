package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.database.ApexConnectDatabase
import com.example.core.database.ApexPreferencesStore
import com.example.core.database.ApexUserPreferences
import com.example.core.database.CapabilityPermissionEntity
import com.example.core.database.ClipboardEntryEntity
import com.example.core.database.LocalDeviceEntity
import com.example.core.database.PairedDeviceEntity
import com.example.core.database.SecurityEventEntity
import com.example.core.database.SharedLinkEntity
import com.example.core.database.TransferJobEntity
import com.example.core.protocol.PairingInvitation
import com.example.core.protocol.ProtocolConstants
import com.example.core.protocol.ReplayGuard
import com.example.core.security.ApexCapability
import com.example.core.security.DeviceCategory
import com.example.core.security.DeviceIdentityManager
import com.example.core.security.DevicePlatform
import com.example.data.ApexConnectRepository
import com.example.data.PendingPairingSession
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ApexUiState(
    val localDevice: LocalDeviceEntity? = null,
    val hardwareBackedKeystore: Boolean = false,
    val preferences: ApexUserPreferences = ApexUserPreferences(),
    val phoneTelemetry: LocalPhoneTelemetry? = null,
    val remotePcMetrics: RemotePcMetrics? = null,
    val discoveredDevices: List<DiscoveredDevice> = emptyList(),
    val discoveryStatus: DiscoveryStatus = DiscoveryStatus(),
    val pairedDevices: List<PairedDeviceEntity> = emptyList(),
    val capabilitiesByDevice: Map<String, Map<String, Boolean>> = emptyMap(),
    val activeSession: ActiveSessionInfo? = null,
    val pendingPairing: PendingPairingSession? = null,
    val localInvitation: PairingInvitation? = null,
    val transfers: List<TransferJobEntity> = emptyList(),
    val clipboardEntries: List<ClipboardEntryEntity> = emptyList(),
    val sharedLinks: List<SharedLinkEntity> = emptyList(),
    val securityEvents: List<SecurityEventEntity> = emptyList(),
    val diagnostics: List<DiagnosticCheckResult> = emptyList(),
    val isRunningDiagnostics: Boolean = false
)

class ApexConnectViewModel(application: Application) : AndroidViewModel(application) {
    private val db = ApexConnectDatabase.getInstance(application)
    private val prefsStore = ApexPreferencesStore(application)
    private val identityManager = DeviceIdentityManager()
    private val telemetryProvider = DeviceTelemetryProvider(application)
    private val discoveryEngine = LanDiscoveryEngine(application, viewModelScope)
    private val transport = SecureControlTransport(identityManager, viewModelScope)
    private val replayGuard = ReplayGuard()

    val repository = ApexConnectRepository(
        context = application,
        dao = db.dao(),
        prefsStore = prefsStore,
        identityManager = identityManager,
        telemetryProvider = telemetryProvider,
        discoveryEngine = discoveryEngine,
        transport = transport,
        replayGuard = replayGuard,
        scope = viewModelScope
    )

    private val _diagnostics = MutableStateFlow<List<DiagnosticCheckResult>>(emptyList())
    private val _isRunningDiagnostics = MutableStateFlow(false)

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val coreDataFlow = combine(
        repository.localDevice,
        repository.preferences,
        repository.phoneTelemetry,
        repository.remotePcMetrics,
        repository.activeSession
    ) { local, prefs, phone, pc, session ->
        CoreSlice(local, prefs, phone, pc, session)
    }

    private val deviceDataFlow = combine(
        repository.discoveredDevices,
        repository.discoveryStatus,
        repository.pairedDevices,
        repository.allCapabilities,
        repository.pendingPairing
    ) { discovered, discStatus, paired, caps, pending ->
        DeviceSlice(discovered, discStatus, paired, caps, pending)
    }

    private val activityDataFlow = combine(
        repository.transfers,
        repository.clipboardEntries,
        repository.sharedLinks,
        repository.securityEvents,
        repository.localInvitation
    ) { transfers, clip, links, events, invite ->
        ActivitySlice(transfers, clip, links, events, invite)
    }

    val uiState: StateFlow<ApexUiState> = combine(
        coreDataFlow,
        deviceDataFlow,
        activityDataFlow,
        _diagnostics,
        _isRunningDiagnostics
    ) { core, devices, activity, diag, diagBusy ->
        val capMap = devices.capabilities
            .groupBy { it.deviceId }
            .mapValues { (_, list) -> list.associate { it.capabilityId to it.granted } }

        ApexUiState(
            localDevice = core.localDevice,
            hardwareBackedKeystore = identityManager.isHardwareBacked(),
            preferences = core.preferences,
            phoneTelemetry = core.phoneTelemetry,
            remotePcMetrics = core.remotePcMetrics,
            discoveredDevices = devices.discovered,
            discoveryStatus = devices.discoveryStatus,
            pairedDevices = devices.paired,
            capabilitiesByDevice = capMap,
            activeSession = core.activeSession,
            pendingPairing = devices.pendingPairing,
            localInvitation = activity.localInvitation,
            transfers = activity.transfers,
            clipboardEntries = activity.clipboard,
            sharedLinks = activity.links,
            securityEvents = activity.securityEvents,
            diagnostics = diag,
            isRunningDiagnostics = diagBusy
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ApexUiState(phoneTelemetry = telemetryProvider.snapshot())
    )

    init {
        viewModelScope.launch {
            repository.ensureLocalIdentityInitialized()
            repository.refreshPhoneTelemetry()
            repository.startLanDiscovery()
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.stopLanDiscovery()
        repository.disconnectActiveSession()
    }

    fun refreshTelemetryAndLan() {
        viewModelScope.launch {
            repository.triggerDiscoveryRefresh()
            emitMessage("Refreshed LAN discovery & device telemetry")
        }
    }

    fun generatePairingInvitation() {
        viewModelScope.launch {
            repository.generateLocalPairingInvitation()
            emitMessage("Generated 180s pairing invitation")
        }
    }

    fun importPairingInvitation(rawJson: String) {
        viewModelScope.launch {
            repository.beginPairingFromInvitation(rawJson)
                .onFailure { emitMessage(it.message ?: "Invalid pairing invitation") }
        }
    }

    fun startManualPairing(
        displayName: String,
        host: String,
        portText: String,
        fingerprint: String,
        platform: DevicePlatform,
        category: DeviceCategory
    ) {
        val port = portText.toIntOrNull() ?: ProtocolConstants.DEFAULT_CONTROL_PORT
        viewModelScope.launch {
            repository.beginManualPairing(displayName, host, port, fingerprint, platform, category)
                .onFailure { emitMessage(it.message ?: "Manual pairing validation failed") }
        }
    }

    fun startDiscoveredPairing(device: DiscoveredDevice) {
        viewModelScope.launch {
            repository.beginPairingFromDiscovered(device)
                .onFailure { emitMessage(it.message ?: "Could not start pairing") }
        }
    }

    fun cancelPendingPairing() = repository.cancelPendingPairing()

    fun confirmPendingPairing(selectedCapabilities: Set<ApexCapability>, category: DeviceCategory) {
        viewModelScope.launch {
            repository.confirmPendingPairing(selectedCapabilities, category)
                .onSuccess { emitMessage("Paired ${it.displayName} with pinned cryptographic identity") }
                .onFailure { emitMessage(it.message ?: "Pairing failed") }
        }
    }

    fun connectToDevice(device: PairedDeviceEntity) {
        viewModelScope.launch {
            emitMessage("Connecting to ${device.displayName} at ${device.lastAddress}:${device.port}…")
            repository.connectToPairedDevice(device)
                .onSuccess { emitMessage("Encrypted session active with ${device.displayName}") }
                .onFailure { emitMessage(it.message ?: "Connection failed") }
        }
    }

    fun disconnectSession() {
        repository.disconnectActiveSession()
        emitMessage("Disconnected active session")
    }

    fun toggleCapability(deviceId: String, capability: ApexCapability, granted: Boolean) {
        viewModelScope.launch {
            repository.toggleCapability(deviceId, capability, granted)
        }
    }

    fun renameDevice(deviceId: String, newName: String) {
        viewModelScope.launch {
            repository.renamePairedDevice(deviceId, newName)
            emitMessage("Updated device name")
        }
    }

    fun revokeTrust(deviceId: String) {
        viewModelScope.launch {
            repository.revokeDeviceTrust(deviceId)
            emitMessage("Trust revoked and active sessions terminated")
        }
    }

    fun forgetDevice(deviceId: String) {
        viewModelScope.launch {
            repository.forgetDevice(deviceId)
            emitMessage("Device removed from trust store")
        }
    }

    fun activateEmergencyStop() {
        viewModelScope.launch {
            repository.activateEmergencyStop()
            repository.triggerLocalHapticPulse(180L)
            emitMessage("EMERGENCY STOP ACTIVE: Sessions & transfers halted")
        }
    }

    fun resumeFromEmergencyStop() {
        viewModelScope.launch {
            repository.resumeFromEmergencyStop()
            emitMessage("Operations resumed")
        }
    }

    fun stageFileFromUri(uri: Uri, targetDevice: PairedDeviceEntity? = null) {
        viewModelScope.launch {
            val policy = uiState.value.preferences.conflictPolicy
            repository.stageFileTransferFromUri(uri, targetDevice, policy)
                .onSuccess { emitMessage("Staged ${it.fileName} (SHA-256 verified locally)") }
                .onFailure { emitMessage(it.message ?: "Could not stage file") }
        }
    }

    fun updateTransferStatus(transferId: String, status: String) {
        viewModelScope.launch { repository.updateTransferStatus(transferId, status) }
    }

    fun clearCompletedTransfers() {
        viewModelScope.launch {
            repository.clearCompletedTransfers()
            emitMessage("Cleared finished transfers")
        }
    }

    fun sendClipboardText(text: String, overrideSensitive: Boolean = false) {
        viewModelScope.launch {
            repository.shareClipboardText(text, overrideSensitive)
                .onSuccess { emitMessage(it) }
                .onFailure { emitMessage(it.message ?: "Clipboard share blocked") }
        }
    }

    fun sendCurrentAndroidClipboard() {
        val current = repository.readAndroidClipboardForeground()
        if (current.isNullOrBlank()) {
            emitMessage("Android clipboard is empty or restricted")
            return
        }
        sendClipboardText(current)
    }

    fun copyToClipboard(label: String, content: String) {
        repository.copyToAndroidClipboard(label, content)
        emitMessage("Copied to Android clipboard")
    }

    fun togglePinClipboard(id: Long, pinned: Boolean) {
        viewModelScope.launch { repository.togglePinClipboard(id, pinned) }
    }

    fun deleteClipboardEntry(id: Long) {
        viewModelScope.launch { repository.deleteClipboardEntry(id) }
    }

    fun clearClipboardHistory() {
        viewModelScope.launch {
            repository.clearClipboardHistory()
            emitMessage("Cleared clipboard history")
        }
    }

    fun deleteSharedLink(id: Long) {
        viewModelScope.launch { repository.deleteSharedLink(id) }
    }

    fun dispatchRemoteAction(capability: ApexCapability, action: String, params: Map<String, Any?> = emptyMap()) {
        viewModelScope.launch {
            repository.sendRemoteCommand(capability, action, params)
                .onSuccess {
                    if (action != "pointer.move") emitMessage(it)
                }
                .onFailure { emitMessage(it.message ?: "Remote action blocked") }
        }
    }

    fun setRemoteInputSession(active: Boolean) {
        repository.setRemoteInputSession(active)
        emitMessage(if (active) "Remote input session armed" else "Remote input session stopped")
    }

    fun triggerHapticPulse() = repository.triggerLocalHapticPulse(120L)

    fun runDiagnostics(probeHost: String? = null, probePortText: String = "51420") {
        val port = probePortText.toIntOrNull() ?: ProtocolConstants.DEFAULT_CONTROL_PORT
        viewModelScope.launch {
            _isRunningDiagnostics.value = true
            _diagnostics.value = repository.runDiagnostics(probeHost, port)
            _isRunningDiagnostics.value = false
        }
    }

    fun setTheme(preset: ApexThemePreset) {
        viewModelScope.launch { repository.setTheme(preset) }
    }

    fun setDiscoverable(enabled: Boolean) {
        viewModelScope.launch { repository.setDiscoverable(enabled) }
    }

    fun setWifiOnlyTransfers(enabled: Boolean) {
        viewModelScope.launch { repository.setWifiOnlyTransfers(enabled) }
    }

    fun setClipboardHistoryEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setClipboardHistoryEnabled(enabled) }
    }

    fun setAutoRedactClipboard(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoRedactClipboard(enabled) }
    }

    fun setNotificationMirrorEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setNotificationMirrorEnabled(enabled) }
    }

    fun completeOnboarding() {
        viewModelScope.launch { repository.setOnboardingCompleted(true) }
    }

    fun setConflictPolicy(policy: String) {
        viewModelScope.launch { repository.setConflictPolicy(policy) }
    }

    fun handleIncomingShareText(sharedText: String) {
        sendClipboardText(sharedText)
    }

    private fun emitMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }

    private data class CoreSlice(
        val localDevice: LocalDeviceEntity?,
        val preferences: ApexUserPreferences,
        val phoneTelemetry: LocalPhoneTelemetry,
        val remotePcMetrics: RemotePcMetrics?,
        val activeSession: ActiveSessionInfo?
    )

    private data class DeviceSlice(
        val discovered: List<DiscoveredDevice>,
        val discoveryStatus: DiscoveryStatus,
        val paired: List<PairedDeviceEntity>,
        val capabilities: List<CapabilityPermissionEntity>,
        val pendingPairing: PendingPairingSession?
    )

    private data class ActivitySlice(
        val transfers: List<TransferJobEntity>,
        val clipboard: List<ClipboardEntryEntity>,
        val links: List<SharedLinkEntity>,
        val securityEvents: List<SecurityEventEntity>,
        val localInvitation: PairingInvitation?
    )
}
