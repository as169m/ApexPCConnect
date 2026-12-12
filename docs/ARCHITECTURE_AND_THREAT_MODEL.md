# Apex Connect – Architecture, Security Threat Model & Implementation Checklist

## 1. System Architecture Overview

Apex Connect is a local-first, peer-to-peer phone-and-PC integration platform consisting of three cleanly separated components conforming to **Apex Connect Protocol v1**:

1. **Apex Connect Android (`app/`):** Native Kotlin + Jetpack Compose + Material 3 app using Clean Architecture / MVVM, Room SQLite, DataStore Preferences, Android Keystore (`EC` P-256), Network Service Discovery (`_apexconnect._tcp`), and TLS 1.3 socket transport.
2. **Apex Connect Desktop (`windows/`):** C# .NET 8 WPF companion application (`Apex.Connect.Protocol`, `Apex.Connect.Core`, `Apex.Connect.Desktop`) with Windows CNG identity protection, DPAPI credential storage, mDNS/UDP discovery, TLS listener, and system tray integration.
3. **Apex Connect Protocol (`protocol/`):** Language-agnostic JSON schemas, capability registry, wire framing specification, and cross-platform test vectors shared by Kotlin and C#.

### Apex Core SDK Assessment
- No pre-existing Apex Core SDK modules exist in this workspace.
- Equivalent local foundation interfaces (`ApexIdentityProvider`, `ApexCapabilityAuthorizer`, `ApexSecureTransport`, `ApexPathValidator`, `ApexClipboardGuard`, `ApexEventBus`) are implemented cleanly inside `com.example.core.*` (Android) and `Apex.Connect.Core` (Windows) so future Apex Core SDK modules can plug in seamlessly.

---

## 2. Transport, Identity, Pairing & Trust

- **Transport:** Length-prefixed JSON envelopes over TLS 1.3 (fallback TLS 1.2) TCP sockets (`51420` control, `51421` bulk transfer). Zero plaintext command fallback; zero trust-all certificate managers.
- **Identity:** Persistent UUIDv4 + ECDSA P-256 keypair generated on first launch; private keys never leave Android Keystore / Windows CNG. Public identity SHA-256 fingerprint is the sole device trust anchor (never IP/MAC/hostname).
- **Pairing:** Short-lived (180s) QR/manual invitation + mutual 6-digit SAS code derived from SHA-256 of lexicographically sorted peer IDs, fingerprints, and invitation nonce. Attempt throttling (5 failures / 5 min) + replay protection (sliding nonce window + ±5 min timestamp check).
- **Capability Model:** Deny-by-default. Every paired device has independent capability flags persisted in Room / SQLite. Revoking trust immediately closes active sessions and invalidates capabilities.

---

## 3. Connection State Machine

```
Undiscovered -> Discovered -> PairingRequired -> Pairing -> Trusted
  -> Connecting -> Authenticating -> Connected -> Reconnecting | Disconnected | Revoked
```

- Devices are NEVER reported as `Connected` unless an authenticated transport session is active.
- Heartbeats every 15s; exponential backoff reconnection (1s -> 2s -> 4s -> 8s -> 16s cap 30s).

---

## 4. Database ER Architecture

### Android Room (`ApexConnectDatabase`)
- `local_device`: Singleton persistent local identity metadata (`deviceId`, `displayName`, `fingerprint`, `platform`, `protocolVersion`, `createdAt`).
- `paired_devices`: Trusted peers (`deviceId`, `displayName`, `platform`, `category`, `fingerprint`, `lastAddress`, `port`, `trustStatus`, `pairedAt`, `lastConnectedAt`, `protocolVersion`).
- `capability_permissions`: Composite PK `(deviceId, capabilityId)`, `granted`, `updatedAt`.
- `transfer_jobs`: `transferId`, `deviceId`, `direction`, `fileName`, `relativePath`, `totalBytes`, `transferredBytes`, `sha256`, `status`, `createdAt`, `updatedAt`.
- `clipboard_entries`: `id`, `sourceDeviceId`, `contentPreview`, `contentType`, `sensitiveBlocked`, `pinned`, `createdAt`.
- `shared_links`: `id`, `sourceDeviceId`, `url`, `title`, `schemeSafe`, `createdAt`.
- `security_events`: Immutable audit log (`id`, `severity`, `eventType`, `deviceId`, `summary`, `timestamp`).
- `developer_workspaces` *(v2 via `MIGRATION_1_2`)*: Registered workspaces (`workspaceId`, `name`, `projectType`, `windowsPath`, `androidUri`, `gitRemoteUrl`, `ideName`, `defaultDevPort`, `pairedDeviceId`, `createdAt`, `updatedAt`).
- `build_history` *(v2 via `MIGRATION_1_2`)*: Sanitized approved build runs (`buildId`, `workspaceId`, `workspaceName`, `taskId`, `taskName`, `status`, `exitCode`, `sanitizedLog`, `artifactName`, `artifactSha256`, `artifactSizeBytes`, `startedAt`, `finishedAt`).
- `sync_jobs` *(v2 via `MIGRATION_1_2`)*: Folder sync configurations (`jobId`, `name`, `deviceId`, `androidFolderUri`, `windowsFolderPath`, `direction`, `deletionPolicy`, `conflictStrategy`, `scheduleMode`, `excludeDevArtifacts`, `excludeSensitiveFiles`, `enabled`, `lastSyncAt`, `lastSyncSummary`).
- `sync_conflicts` *(v2 via `MIGRATION_1_2`)*: Open & resolved SHA-256 sync conflicts (`conflictId`, `jobId`, `relativePath`, `phoneSha256`, `pcSha256`, `resolved`, `resolutionAction`).
- `sync_history` *(v2 via `MIGRATION_1_2`)*: Incremental dry-run and execution audit records (`id`, `jobId`, `dryRun`, `uploadedCount`, `downloadedCount`, `skippedCount`, `conflictCount`, `protectedDeleteCount`, `status`, `summary`, `timestamp`).

### Windows SQLite (`ApexConnectStore`)
- Mirrors `paired_devices`, `capability_permissions`, `transfer_jobs`, `registered_commands`, `security_events` with DPAPI protection for sensitive settings.

---

## 5. Permission & Privilege Matrices

### Android Permissions (Least Privilege)
- Install-time only: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `VIBRATE`.
- Zero-permission alternatives: Storage Access Framework (`ActivityResultContracts.OpenDocument` / `OpenDocumentTree`) for file transfer — NO broad `READ_EXTERNAL_STORAGE` or `MANAGE_EXTERNAL_STORAGE`.
- No NotificationListener, Camera, or Location required simply to pair or connect.

### Windows Privileges
- Standard current-user execution (no UAC elevation required).
- Inbound Windows Firewall rule scoped strictly to **Private** network profile on port `51420-51421` (never disables firewall, never opens Public profile).
- Remote input (`SendInput`) explicitly disabled by default, requires visible active-session banner and instant Emergency Stop, and never injects into secure UAC/Winlogon desktops.

---

## 6. Formal Security Threat Model (Summary of 24 Threats)

| Threat | Asset | Mitigation | Verification |
| --- | --- | --- | --- |
| Malicious nearby device / Forged mDNS | Device trust | Discovery treated as untrusted hint; mTLS + pinned fingerprint required | `ProtocolSecurityTest` |
| Pairing impersonation / MITM | Session keys | Out-of-band 6-digit SAS over full sorted identity transcript + 180s expiry | `PairingEngineTest` |
| Stolen / changed peer certificate | Peer authenticity | Strict fingerprint pinning; reject silent key rotation with `ERR_IDENTITY_MISMATCH` | `TrustManagerTest` |
| Replay attack | Command integrity | Nonce cache + ±300s timestamp window validation | `ProtocolSecurityTest` |
| Unauthorized remote input / commands | PC control | Deny-by-default capabilities + allowlisted command registry + Emergency Stop | `CapabilityAuthorizerTest` |
| Clipboard secret leakage | OTPs / keys | Pattern-based sensitive-content detector blocks auto-sync for OTPs/API keys/SSH keys | `ClipboardGuardTest` |
| Path traversal / unsafe filename | Filesystem | Canonical path confinement + reserved-name & `..` rejection | `PathValidatorTest` |
| File tampering | File integrity | Full SHA-256 verification before atomic finalization | `FileTransferEngineTest` |
| Malicious APK / EXE | OS integrity | Never auto-install APKs or auto-execute received files | UI & engine enforcement |
| Emergency revocation | Live sessions | Emergency Stop halts all commands, remote input, and active transfers immediately | `EmergencyStopTest` |

---

## 7. Persistent Implementation Checklist

- [x] **Phase 0 – Architecture & Protocol:** Protocol v1 spec, JSON schema, capability registry, test vectors, threat model, Room & SQLite schemas.
- [x] **Phase 1 – Core Connectivity:** Android Keystore EC P-256 identity, NSD + UDP LAN discovery, manual IP & QR/SAS mutual pairing, pinned TLS/TCP control transport, Room persistence, paired device & capability management, Emergency Stop, Security Audit & Network Diagnostics, Windows C# protocol & desktop companion.
- [x] **Phase 2 – File Transfer (Core Engine & UI):** Streaming chunked file transfer engine with SHA-256 verification, path-traversal guard, conflict policies, SAF document picker, Android Share Target, transfer queue & history.
- [x] **Phase 3 – Cross-Device Communication:** Shared clipboard with sensitive-secret detector (OTP/SSH/API key redaction), loop prevention, clipboard history, link sharing inbox with URI scheme validation.
- [x] **Phase 4 – Remote Controls:** Remote touchpad gesture canvas, remote keyboard with developer keys, media controls, presentation remote with timer & vibration alerts, Find Device, Emergency Stop.
- [x] **Phase 5 – System Monitoring & Diagnostics:** Real local Android battery/storage/network telemetry + Windows PC metrics receiver with clear unavailable-vs-zero distinction, live charts, network diagnostics.
- [x] **Phase 6 – Developer Workstation:** Registered workspaces (`Android Studio`, `React Native`, `React/Vite`, `Node.js`, `PHP`, `Python`), fixed allowlisted non-shell build tasks (`gradle.assembleDebug`, `gradle.testDebugUnitTest`, `npm.build`, `npm.lint`, `php.lint`, `pytest.unit`, `project.backup`), secret-redacted build logs (`BuildLogRedactor`), APK SHA-256 display (never auto-installs), and localhost-to-LAN Dev URL rewriter with live TCP reachability probe (`DevUrlLanHelper`), plus Windows C# registry & redactor parity.
- [x] **Phase 7 – Folder Synchronization:** Real Android SAF `OpenDocumentTree` folder selection, deterministic SHA-256 + baseline incremental dry-run planner (`FolderSyncEngine` + C# `FolderSyncPlanner`), safe default `NEVER_PROPAGATE` deletion policy (plus `ASK_BEFORE_DELETE`, `MOVE_TO_RECOVERY`, `APPROVED_MIRROR`), non-destructive conflict queue & resolver, default dev/credential exclusions, and Room v2 (`MIGRATION_1_2`) persistence.
- [x] **Phase 8 – System Integrations:** Native Android Home Screen Widget (`ApexConnectWidgetProvider`), Android Quick Settings Tile (`ApexQuickConnectTileService`), Share Target deep-link routing, and live bidirectional file/clipboard/link/telemetry sync.
- [x] **Phase 9–11 – Complete Windows Companion & Connection Hardening:** Full multi-screen Windows WPF Workstation Console (`MainWindow`), DPAPI persistent ECDSA identity & trust store (`WindowsPersistenceStore`), LAN UDP port 51422 discovery broadcaster/responder (`WindowsLanDiscoveryService`), real Win32 hardware telemetry & `SendInput` remote control, live mutual SAS TCP pairing handshake (`pair_request` / `pair_challenge` / `pair_confirm`), 15s keepalive heartbeat, one-click Windows build/publish/Private-Firewall scripts, and end-to-end setup guide.
