# Apex Connect Protocol Specification (v1)

**Protocol Version:** `1`  
**Service Type (mDNS / DNS-SD):** `_apexconnect._tcp`  
**Default Control Port:** `51420` (TLS 1.3 / Mutual-Authenticated TCP Framing)  
**Default Transfer Port:** `51421` (Dedicated Stream Channel for Bulk File Transfer)  
**Discovery UDP Broadcast Fallback Port:** `51422` (Bounded LAN-only, untrusted hints only)

---

## 1. Design Principles

1. **Local-First & Zero Cloud:** All discovery, pairing, control, and file transfer traffic stays on the local network segment (Wi-Fi, Ethernet/Wi-Fi bridge, mobile hotspot, or user-configured VPN).
2. **Untrusted Network Assumption:** Network reachability or mDNS presence never implies trust. All application traffic requires an authenticated TLS session bound to pinned peer cryptographic identities.
3. **Transport-Derived Identity:** Identity fields inside JSON message envelopes (`sourceDeviceId`, `targetDeviceId`) are advisory metadata only; authorization ALWAYS uses the authenticated peer identity verified at the TLS / cryptographic handshake layer.
4. **Deny-by-Default Capabilities:** Successful pairing authenticates identity only and grants minimal baseline read capabilities (`device.info.read`). Sensitive capabilities (`remote.input`, `clipboard.*`, `notification.mirror`, `system.command.invoke`, `folder.sync`, `developer.workspace.open`) require explicit per-device approval.
5. **Control / Data Separation:** Bulk file transfer streams use dedicated connections and chunked streaming I/O so control messages (remote mouse, presentation slides, emergency stop) remain responsive.

---

## 2. Wire Framing (Control Channel)

Every protocol message sent over the TLS-encrypted TCP control stream uses length-prefixed UTF-8 JSON framing:

```
+-----------------------------------+-----------------------------------+
| 4-byte Big-Endian Unsigned Int    | UTF-8 JSON Envelope Payload       |
| (payloadLength, max 1,048,576 B)  | (exact byte count = payloadLength)|
+-----------------------------------+-----------------------------------+
```

- Maximum control message frame size: **1 MiB (1,048,576 bytes)**. Oversized frames are rejected immediately with `ERR_PAYLOAD_TOO_LARGE` and the connection is terminated if framing desynchronizes.
- Heartbeat interval: **15 seconds** (`ping` / `pong`). Idle/dead peer detection after **45 seconds** without valid frames.

---

## 3. Canonical Message Envelope

```json
{
  "protocolVersion": 1,
  "messageId": "9a1f2c34-5b6d-4e7f-8a9b-0c1d2e3f4a5b",
  "correlationId": null,
  "messageType": "request",
  "sourceDeviceId": "android-device-uuid",
  "targetDeviceId": "windows-device-uuid",
  "capability": "system.metrics.read",
  "timestamp": 1796985000000,
  "nonce": "base64url-16-bytes",
  "status": null,
  "errorCode": null,
  "errorMessage": null,
  "payload": {}
}
```

### Valid `messageType` Values
- `hello` — Protocol version negotiation & peer identity assertion
- `pair_request` — Initiates mutual cryptographic pairing
- `pair_challenge` — Transcript nonce exchange for SAS derivation
- `pair_confirm` — Explicit user confirmation of matching 6-digit SAS code
- `pair_reject` — Explicit rejection or expiration notice
- `request` — Capability-gated command or query
- `response` — Correlated reply (`correlationId` required, `status` in `success|error|denied`)
- `event` — One-way asynchronous notification (e.g., `device.battery.updated`, `clipboard.push`)
- `ping` / `pong` — Liveness & latency measurement
- `emergency_stop` — Immediate session/remote-input/transfer halt broadcast

### Replay Protection
- All `request` messages include `timestamp` (epoch ms) and unique `nonce`.
- Messages with clock skew exceeding ±300 seconds or duplicate `(peerId, nonce)` within the 10-minute sliding window are rejected with `ERR_REPLAY_DETECTED`.

---

## 4. Device Identity & Pairing Cryptographic Protocol

### Device Identity
- Generated once on first launch:
  - `deviceId`: Random UUIDv4
  - `keyPair`: ECDSA P-256 (`secp256r1`) keypair stored in Android Keystore (Android) / Windows CNG (Windows)
  - `fingerprint`: Uppercase colon-separated SHA-256 of SubjectPublicKeyInfo DER bytes (first 16 bytes displayed in compact UI, full 32 bytes pinned in trust store)

### Pairing Invitation (QR / Short-Lived Token)
```json
{
  "v": 1,
  "deviceId": "windows-uuid",
  "displayName": "Workstation-Win11",
  "platform": "WINDOWS",
  "host": "192.168.1.42",
  "port": 51420,
  "fingerprint": "A1:B2:C3:...",
  "inviteNonce": "base64url-16-bytes",
  "expiresAt": 1796985300000
}
```
- Invitation TTL: **180 seconds (3 minutes)** maximum.
- Attempt throttling: Maximum **5 failed pairing attempts per peer per 5 minutes**.

### Short Authentication String (SAS) Derivation
Never use the displayed 6-digit code as an encryption key! It is strictly an out-of-band human verification digest computed identically on Kotlin and C#:

```
orderedIds = sortLexicographically([initiatorDeviceId, responderDeviceId])
orderedFps = sortLexicographically([initiatorFingerprint, responderFingerprint])
transcript = "APEX-CONNECT-PAIR-V1|" + orderedIds[0] + "|" + orderedIds[1] + "|" + orderedFps[0] + "|" + orderedFps[1] + "|" + inviteNonce
digest = SHA-256(UTF8(transcript))
codeInt = ((digest[0] & 0x7F) << 24 | (digest[1] & 0xFF) << 16 | (digest[2] & 0xFF) << 8 | (digest[3] & 0xFF)) % 1_000_000
sasCode = format("%06d", codeInt)   // displayed as "XXX-XXX"
```

Both Android and Windows independently compute `sasCode` and require explicit local user confirmation before persisting the pinned `fingerprint` into the local trust database.

---

## 5. Reliable File Transfer Protocol (Data Channel)

1. `file.transfer.offer` (control channel) containing `transferId`, file manifest (sanitized relative paths, exact byte sizes, SHA-256 checksums, chunk size default `262144` bytes).
2. Receiver validates every relative path:
   - Reject absolute paths, drive letters (`C:`), `..` segments, NUL bytes, Windows reserved names (`CON`, `PRN`, `AUX`, `NUL`, `COM1`..`LPT9`), nesting depth > 16.
   - Verify canonical resolved path starts strictly with `approvedBaseDir + File.separator`.
3. Receiver replies `file.transfer.accept` (with optional `resumeOffset` checkpoint) or `file.transfer.reject`.
4. Sender streams binary chunks over dedicated TLS transfer socket.
5. Receiver writes to `.apexpart` temp file, updates checkpoint in SQLite/Room, verifies full-file SHA-256 hash before atomic rename/finalization.
6. Never mark a transfer `Completed` prior to SHA-256 verification. Never auto-install APKs or auto-execute binaries.

---

## 6. Normalized Error Codes

| Code | Meaning |
| --- | --- |
| `ERR_UNSUPPORTED_VERSION` | Protocol version mismatch |
| `ERR_UNTRUSTED_PEER` | Peer fingerprint not in trust store or revoked |
| `ERR_IDENTITY_MISMATCH` | Presented peer certificate/key differs from pinned fingerprint |
| `ERR_CAPABILITY_DENIED` | Capability not explicitly approved for this peer |
| `ERR_REPLAY_DETECTED` | Duplicate nonce or timestamp outside tolerance window |
| `ERR_PAIRING_EXPIRED` | Pairing invitation expired |
| `ERR_RATE_LIMITED` | Too many pairing or auth attempts |
| `ERR_INVALID_PATH` | Path traversal or unsafe filename detected |
| `ERR_CHECKSUM_MISMATCH` | Transferred file SHA-256 failed verification |
| `ERR_EMERGENCY_STOP` | Emergency stop active; remote operations halted |
| `ERR_PAYLOAD_TOO_LARGE` | Frame exceeded 1 MiB limit |
| `ERR_COMMAND_NOT_ALLOWLISTED` | Command ID not in local allowlisted registry |
