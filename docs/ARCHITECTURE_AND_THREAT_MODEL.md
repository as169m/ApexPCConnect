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
- [ ] **Phase 6-11 – Extended Ecosystem & Release Hardening:** Full folder sync engine, Android Glance widgets, Quick Settings tiles, Windows MSIX/Inno installer signing, physical-device OnePlus Nord CE 2 benchmarks.
