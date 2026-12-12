package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.security.ApexCapability
import com.example.ui.components.ApexSurfaceCard
import com.example.ui.components.FingerprintCodeBox
import com.example.ui.components.StatusPill
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeveloperWorkstationScreen
import com.example.ui.screens.DevicesAndPairingScreen
import com.example.ui.screens.RemoteAndMonitorScreen
import com.example.ui.screens.SecurityAndSettingsScreen
import com.example.ui.screens.TransfersAndClipboardScreen
import com.example.ui.theme.ApexConnectTheme
import com.example.ui.theme.ApexConnected

enum class ApexDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    DASHBOARD("dashboard", "Home", Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
    DEVICES("devices", "Devices", Icons.Filled.Devices, Icons.Outlined.Devices),
    TRANSFERS("transfers", "Transfer", Icons.Filled.SwapHoriz, Icons.Outlined.SwapHoriz),
    REMOTE("remote", "Remote", Icons.Filled.Gamepad, Icons.Outlined.Gamepad),
    SECURITY("security", "Security", Icons.Filled.Security, Icons.Outlined.Security)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApexConnectApp(
    viewModel: ApexConnectViewModel,
    requestedTab: String? = null,
    onTabRequestHandled: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var currentDestination by remember { mutableStateOf(ApexDestination.DASHBOARD) }
    var showDeveloperStudio by remember { mutableStateOf(false) }

    LaunchedEffect(requestedTab) {
        when (requestedTab?.lowercase()) {
            "dashboard" -> {
                showDeveloperStudio = false
                currentDestination = ApexDestination.DASHBOARD
                onTabRequestHandled()
            }
            "devices" -> {
                showDeveloperStudio = false
                currentDestination = ApexDestination.DEVICES
                onTabRequestHandled()
            }
            "transfers" -> {
                showDeveloperStudio = false
                currentDestination = ApexDestination.TRANSFERS
                onTabRequestHandled()
            }
            "remote" -> {
                showDeveloperStudio = false
                currentDestination = ApexDestination.REMOTE
                onTabRequestHandled()
            }
            "security" -> {
                showDeveloperStudio = false
                currentDestination = ApexDestination.SECURITY
                onTabRequestHandled()
            }
            "developer" -> {
                showDeveloperStudio = true
                onTabRequestHandled()
            }
        }
    }

    val safFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.stageFileFromUri(uri)
            showDeveloperStudio = false
            currentDestination = ApexDestination.TRANSFERS
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    ApexConnectTheme(preset = state.preferences.themePreset) {
        if (!state.preferences.onboardingCompleted) {
            OnboardingScreen(
                state = state,
                onComplete = viewModel::completeOnboarding
            )
            return@ApexConnectTheme
        }

        if (showDeveloperStudio) {
            BackHandler { showDeveloperStudio = false }
        } else if (currentDestination != ApexDestination.DASHBOARD) {
            BackHandler { currentDestination = ApexDestination.DASHBOARD }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    if (showDeveloperStudio) {
                        TopAppBar(
                            title = { Text("Developer Workstation") },
                            navigationIcon = {
                                IconButton(
                                    onClick = { showDeveloperStudio = false },
                                    modifier = Modifier.testTag("dev_studio_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back to dashboard"
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        )
                    }
                },
                bottomBar = {
                    if (!useNavRail && !showDeveloperStudio) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            ApexDestination.entries.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    modifier = Modifier.testTag("nav_${dest.route}"),
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label
                                        )
                                    },
                                    label = { Text(dest.label) }
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavRail && !showDeveloperStudio) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            ApexDestination.entries.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    modifier = Modifier.testTag("rail_${dest.route}"),
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label
                                        )
                                    },
                                    label = { Text(dest.label) }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 860.dp)
                        ) {
                            if (showDeveloperStudio) {
                                DeveloperWorkstationScreen(
                                    state = state,
                                    onCreateWorkspace = viewModel::createWorkspace,
                                    onDeleteWorkspace = viewModel::deleteWorkspace,
                                    onOpenWorkspaceOnPc = viewModel::openWorkspaceOnPc,
                                    onRunBuildTask = viewModel::runApprovedBuildTask,
                                    onDeleteBuildRecord = viewModel::deleteBuildRecord,
                                    onProbeDevUrl = viewModel::probeDevServerUrl,
                                    onCopyText = viewModel::copyToClipboard,
                                    onSendLinkToInbox = { url -> viewModel.sendClipboardText(url) }
                                )
                            } else {
                                when (currentDestination) {
                                    ApexDestination.DASHBOARD -> DashboardScreen(
                                        state = state,
                                        onNavigateDevices = { currentDestination = ApexDestination.DEVICES },
                                        onNavigateTransfers = { currentDestination = ApexDestination.TRANSFERS },
                                        onNavigateRemote = { currentDestination = ApexDestination.REMOTE },
                                        onNavigateDeveloper = { showDeveloperStudio = true },
                                        onNavigateSecurity = { currentDestination = ApexDestination.SECURITY },
                                        onRefreshLan = viewModel::refreshTelemetryAndLan,
                                        onPickFileToSend = { safFilePicker.launch(arrayOf("*/*")) },
                                        onSendClipboardNow = viewModel::sendCurrentAndroidClipboard,
                                        onFindPc = {
                                            viewModel.dispatchRemoteAction(ApexCapability.DEVICE_FIND, "device.find.alert")
                                        },
                                        onEmergencyStop = viewModel::activateEmergencyStop,
                                        onResumeEmergencyStop = viewModel::resumeFromEmergencyStop,
                                        onDisconnect = viewModel::disconnectSession
                                    )

                                    ApexDestination.DEVICES -> DevicesAndPairingScreen(
                                        state = state,
                                        onRefreshDiscovery = viewModel::refreshTelemetryAndLan,
                                        onGenerateLocalInvite = viewModel::generatePairingInvitation,
                                        onCopyText = viewModel::copyToClipboard,
                                        onImportInvitation = viewModel::importPairingInvitation,
                                        onStartManualPairing = viewModel::startManualPairing,
                                        onPairDiscovered = viewModel::startDiscoveredPairing,
                                        onConfirmPairing = viewModel::confirmPendingPairing,
                                        onCancelPairing = viewModel::cancelPendingPairing,
                                        onConnectDevice = viewModel::connectToDevice,
                                        onDisconnect = viewModel::disconnectSession,
                                        onToggleCapability = viewModel::toggleCapability,
                                        onRevokeTrust = viewModel::revokeTrust,
                                        onForgetDevice = viewModel::forgetDevice
                                    )

                                    ApexDestination.TRANSFERS -> TransfersAndClipboardScreen(
                                        state = state,
                                        onPickFileToSend = { safFilePicker.launch(arrayOf("*/*")) },
                                        onSetConflictPolicy = viewModel::setConflictPolicy,
                                        onUpdateTransferStatus = viewModel::updateTransferStatus,
                                        onClearCompletedTransfers = viewModel::clearCompletedTransfers,
                                        onCreateSyncJob = viewModel::createSyncJob,
                                        onToggleSyncJob = viewModel::toggleSyncJobEnabled,
                                        onRunDryRun = viewModel::runSyncDryRun,
                                        onDeleteSyncJob = viewModel::deleteSyncJob,
                                        onResolveConflict = viewModel::resolveSyncConflict,
                                        onSendClipboardText = viewModel::sendClipboardText,
                                        onSendCurrentAndroidClipboard = viewModel::sendCurrentAndroidClipboard,
                                        onCopyText = viewModel::copyToClipboard,
                                        onTogglePinClipboard = viewModel::togglePinClipboard,
                                        onDeleteClipboard = viewModel::deleteClipboardEntry,
                                        onClearClipboard = viewModel::clearClipboardHistory,
                                        onDeleteLink = viewModel::deleteSharedLink
                                    )

                                    ApexDestination.REMOTE -> RemoteAndMonitorScreen(
                                        state = state,
                                        onDispatchRemote = viewModel::dispatchRemoteAction,
                                        onSetRemoteInputSession = viewModel::setRemoteInputSession,
                                        onTriggerHaptic = viewModel::triggerHapticPulse
                                    )

                                    ApexDestination.SECURITY -> SecurityAndSettingsScreen(
                                        state = state,
                                        onCopyText = viewModel::copyToClipboard,
                                        onActivateEmergencyStop = viewModel::activateEmergencyStop,
                                        onResumeEmergencyStop = viewModel::resumeFromEmergencyStop,
                                        onRunDiagnostics = viewModel::runDiagnostics,
                                        onSelectTheme = viewModel::setTheme,
                                        onSetDiscoverable = viewModel::setDiscoverable,
                                        onSetWifiOnly = viewModel::setWifiOnlyTransfers,
                                        onSetClipboardHistory = viewModel::setClipboardHistoryEnabled,
                                        onSetAutoRedact = viewModel::setAutoRedactClipboard,
                                        onSetNotificationMirror = viewModel::setNotificationMirrorEnabled
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingScreen(
    state: ApexUiState,
    onComplete: () -> Unit
) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(20.dp)
                .testTag("onboarding_screen"),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Spacer(Modifier.height(12.dp))
                StatusPill("100% LOCAL LAN • ZERO CLOUD", ApexConnected)
                Text(
                    text = "Apex Connect",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Encrypted phone-to-PC integration with pinned ECDSA identity, deny-by-default capabilities, streaming SHA-256 file transfers, incremental folder sync, developer workspaces, and an instant Emergency Stop.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ApexSurfaceCard(accentGlow = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Fingerprint,
                            contentDescription = "Cryptographic identity",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Your Cryptographic Identity Is Ready", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(10.dp))
                    FingerprintCodeBox(
                        label = "Generated Local EC P-256 Fingerprint",
                        value = state.localDevice?.fingerprint ?: "Initializing Keystore identity…"
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "No cloud account, location permission, or notification access is required to pair your Windows PC.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Button(
                onClick = onComplete,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("onboarding_continue_button")
            ) {
                Text("Enter Apex Connect Dashboard")
            }
        }
    }
}
