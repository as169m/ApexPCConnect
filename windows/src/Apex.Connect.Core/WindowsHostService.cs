using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Apex.Connect.Protocol;

namespace Apex.Connect.Core;

public sealed class WindowsDeviceIdentity
{
    public string DeviceId { get; }
    public string DisplayName { get; }
    public ECDsa SigningKey { get; }
    public string PublicKeyBase64 { get; }
    public string Fingerprint { get; }

    public WindowsDeviceIdentity(string? displayName = null)
        : this($"windows-{Guid.NewGuid()}", string.IsNullOrWhiteSpace(displayName) ? Environment.MachineName : displayName, ECDsa.Create(ECCurve.NamedCurves.nistP256))
    {
    }

    public WindowsDeviceIdentity(string deviceId, string displayName, ECDsa signingKey)
    {
        DeviceId = deviceId;
        DisplayName = string.IsNullOrWhiteSpace(displayName) ? Environment.MachineName : displayName;
        SigningKey = signingKey;
        var spki = SigningKey.ExportSubjectPublicKeyInfo();
        PublicKeyBase64 = Convert.ToBase64String(spki);
        Fingerprint = string.Join(":", SHA256.HashData(spki).Select(b => b.ToString("X2")));
    }

    public (string Json, string Nonce, long ExpiresAtMs) CreatePairingInvitation(string lanIp, int port = ProtocolConstants.DefaultControlPort)
    {
        var nonce = Convert.ToBase64String(RandomNumberGenerator.GetBytes(16))
            .TrimEnd('=').Replace('+', '-').Replace('/', '_');
        var expiresAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + ProtocolConstants.PairingInvitationTtlMs;
        var payload = new Dictionary<string, object>
        {
            ["v"] = ProtocolConstants.ProtocolVersion,
            ["deviceId"] = DeviceId,
            ["displayName"] = DisplayName,
            ["platform"] = "WINDOWS",
            ["host"] = lanIp,
            ["port"] = port,
            ["fingerprint"] = Fingerprint,
            ["inviteNonce"] = nonce,
            ["expiresAt"] = expiresAt
        };
        return (JsonSerializer.Serialize(payload), nonce, expiresAt);
    }

    public string CreatePairingInvitationJson(string lanIp, int port = ProtocolConstants.DefaultControlPort)
        => CreatePairingInvitation(lanIp, port).Json;

    public string SignChallenge(string data)
    {
        var sig = SigningKey.SignData(
            Encoding.UTF8.GetBytes(data),
            HashAlgorithmName.SHA256,
            DSASignatureFormat.Rfc3279DerSequence);
        return Convert.ToBase64String(sig);
    }

    public static (bool Valid, string ComputedFingerprint) VerifyPeerSignedChallenge(
        string publicKeyBase64,
        string signatureBase64,
        string expectedSignedText)
    {
        try
        {
            var spki = Convert.FromBase64String(publicKeyBase64);
            var sig = Convert.FromBase64String(signatureBase64);
            using var peerKey = ECDsa.Create();
            peerKey.ImportSubjectPublicKeyInfo(spki, out _);
            var fp = string.Join(":", SHA256.HashData(spki).Select(b => b.ToString("X2")));
            var ok = peerKey.VerifyData(
                Encoding.UTF8.GetBytes(expectedSignedText),
                sig,
                HashAlgorithmName.SHA256,
                DSASignatureFormat.Rfc3279DerSequence);
            return (ok, fp);
        }
        catch
        {
            return (false, string.Empty);
        }
    }
}

public sealed record PendingIncomingPairing(
    string PeerDeviceId,
    string PeerDisplayName,
    string PeerPlatform,
    string PeerFingerprint,
    string InviteNonce,
    string SasCode,
    long ExpiresAtMs
);

public sealed record ActivePeerConnection(
    string DeviceId,
    string DisplayName,
    string RemoteIp,
    long ConnectedAtMs
);

public sealed record TransferActivityRecord(
    string TransferId,
    string Direction,
    string FileName,
    long BytesTransferred,
    long TotalBytes,
    string Status,
    string? SavedPath,
    long TimestampMs
);

public sealed record BuildLogRecord(
    string BuildId,
    string WorkspaceName,
    string TaskId,
    string Status,
    string SanitizedLog,
    long TimestampMs
);

/// <summary>
/// Complete local-first Windows Workstation Host for Apex Connect Protocol v1.
/// Handles live mutual SAS pairing, persistent DPAPI trust, file transfers, clipboard/links,
/// Win32 remote input/media/presentation, live telemetry, developer builds, and folder sync.
/// </summary>
public sealed class WindowsControlHost : IAsyncDisposable
{
    private readonly WindowsDeviceIdentity _identity;
    private readonly WindowsPersistenceStore _store;
    private readonly HashSet<string> _allowlistedCommands = new(StringComparer.Ordinal)
    {
        "pc.status", "pc.storage.summary", "pc.media.pause",
        "pc.presentation.next", "pc.presentation.previous", "pc.open.workspace", "pc.lock"
    };

    private readonly ConcurrentDictionary<string, long> _activeInviteNonces = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, PendingIncomingPairing> _pendingPairings = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, (string TempPath, string FileName, long TotalBytes, string ExpectedSha)> _incomingTransfers = new(StringComparer.Ordinal);

    private TcpListener? _listener;
    private CancellationTokenSource? _cts;
    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private NetworkStream? _activePeerStream;
    private ActivePeerConnection? _activePeer;

    public bool EmergencyStopActive { get; private set; }
    public bool IsListening { get; private set; }
    public ActivePeerConnection? ActivePeer => _activePeer;

    public event Action<PendingIncomingPairing>? PairingRequested;
    public event Action<ActivePeerConnection?>? ActivePeerChanged;
    public event Action<string, string>? ClipboardReceived;
    public event Action<string, string>? LinkReceived;
    public event Action<TransferActivityRecord>? TransferUpdated;
    public event Action<BuildLogRecord>? BuildUpdated;
    public event Action? StateChanged;

    public WindowsControlHost(WindowsDeviceIdentity identity, WindowsPersistenceStore? store = null)
    {
        _identity = identity;
        _store = store ?? new WindowsPersistenceStore();
    }

    public WindowsPersistenceStore Store => _store;

    public string GenerateAndRegisterInvitation(string lanIp, int port = ProtocolConstants.DefaultControlPort)
    {
        var (json, nonce, expiresAt) = _identity.CreatePairingInvitation(lanIp, port);
        _activeInviteNonces[nonce] = expiresAt;
        PruneExpiredNonces();
        _store.AddAuditEvent("INFO", "INVITE_CREATED", $"Generated 180s pairing invitation for {lanIp}:{port}");
        StateChanged?.Invoke();
        return json;
    }

    public void ApprovePendingPairing(string peerDeviceId)
    {
        if (_pendingPairings.TryRemove(peerDeviceId, out var pending))
        {
            _store.UpsertTrustedPeer(pending.PeerDeviceId, pending.PeerDisplayName, pending.PeerFingerprint, pending.PeerPlatform);
            _store.AddAuditEvent("INFO", "PAIRING_APPROVED", $"Approved pairing with {pending.PeerDisplayName} (SAS {pending.SasCode})");
            StateChanged?.Invoke();
        }
    }

    public void RejectPendingPairing(string peerDeviceId)
    {
        if (_pendingPairings.TryRemove(peerDeviceId, out var pending))
        {
            _store.AddAuditEvent("WARN", "PAIRING_REJECTED", $"Rejected pairing request from {pending.PeerDisplayName}");
            StateChanged?.Invoke();
        }
    }

    public void TrustPeer(string peerDeviceId, string expectedFingerprint, string displayName = "Android Device")
    {
        _store.UpsertTrustedPeer(peerDeviceId, displayName, expectedFingerprint);
        StateChanged?.Invoke();
    }

    public void AuthorizeFolderRoot(string localDirectoryPath)
    {
        _store.AddAuthorizedFolder(localDirectoryPath);
        _store.AddAuditEvent("INFO", "FOLDER_AUTHORIZED", $"Authorized folder root: {localDirectoryPath}");
        StateChanged?.Invoke();
    }

    public void ActivateEmergencyStop()
    {
        EmergencyStopActive = true;
        _store.AddAuditEvent("CRITICAL", "EMERGENCY_STOP", "Emergency Stop activated — all sessions and remote input halted.");
        DisconnectActivePeer();
        StateChanged?.Invoke();
    }

    public void ResumeOperations()
    {
        EmergencyStopActive = false;
        _store.AddAuditEvent("INFO", "OPERATIONS_RESUMED", "User resumed Apex Connect operations.");
        StateChanged?.Invoke();
    }

    public void DisconnectActivePeer()
    {
        try { _activePeerStream?.Close(); } catch { }
        _activePeerStream = null;
        _activePeer = null;
        ActivePeerChanged?.Invoke(null);
    }

    public Task StartAsync(int port = ProtocolConstants.DefaultControlPort)
    {
        _cts = new CancellationTokenSource();
        _listener = new TcpListener(IPAddress.Any, port);
        _listener.Start();
        IsListening = true;
        _ = AcceptLoopAsync(_cts.Token);
        return Task.CompletedTask;
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener != null)
        {
            try
            {
                var client = await _listener.AcceptTcpClientAsync(ct);
                client.NoDelay = true;
                _ = HandleClientAsync(client, ct);
            }
            catch (OperationCanceledException) { break; }
            catch { /* Ignore transient socket accept failures */ }
        }
        IsListening = false;
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        var remoteIp = (client.Client.RemoteEndPoint as IPEndPoint)?.Address.ToString() ?? "LAN";
        using (client)
        await using (var stream = client.GetStream())
        {
            ProtocolEnvelope? first;
            try
            {
                first = await ControlFrameCodec.ReadEnvelopeAsync(stream, ct);
            }
            catch
            {
                return;
            }
            if (first == null) return;

            if (EmergencyStopActive)
            {
                await WriteSafeAsync(stream, new ProtocolEnvelope
                {
                    MessageType = "response",
                    CorrelationId = first.MessageId,
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = first.SourceDeviceId,
                    Status = "denied",
                    ErrorCode = "ERR_EMERGENCY_STOP",
                    ErrorMessage = "Emergency Stop is active on Windows workstation."
                }, ct);
                return;
            }

            // 1. Live Pairing Request (returns signed ECDSA identity + triggers SAS approval card on Windows)
            if (first.MessageType == "pair_request")
            {
                await HandlePairRequestAsync(stream, first, ct);
                return;
            }

            // 2. Live Pairing Confirmation (Android confirms SAS code match)
            if (first.MessageType == "pair_confirm")
            {
                await HandlePairConfirmAsync(stream, first, ct);
                return;
            }

            // 3. Authenticated Control Session (HELLO)
            if (first.MessageType != "hello") return;

            var challengeNonce = first.Nonce ?? string.Empty;
            var peerPubB64 = GetString(first.Payload, "publicKey");
            var peerSigB64 = GetString(first.Payload, "signature");
            var peerName = GetString(first.Payload, "displayName");
            if (string.IsNullOrWhiteSpace(peerName)) peerName = "Android Device";

            var (sigValid, peerFp) = WindowsDeviceIdentity.VerifyPeerSignedChallenge(
                peerPubB64, peerSigB64, $"{first.SourceDeviceId}|{challengeNonce}");

            if (!sigValid || !_store.IsTrusted(first.SourceDeviceId, peerFp))
            {
                _store.AddAuditEvent("WARN", "UNTRUSTED_CONNECT_DENIED", $"Denied untrusted connection from {peerName} ({remoteIp})");
                StateChanged?.Invoke();
                await WriteSafeAsync(stream, new ProtocolEnvelope
                {
                    MessageType = "hello",
                    CorrelationId = first.MessageId,
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = first.SourceDeviceId,
                    Status = "denied",
                    ErrorCode = sigValid ? "ERR_UNTRUSTED_PEER" : "ERR_IDENTITY_MISMATCH",
                    ErrorMessage = sigValid
                        ? "Approve pairing in Apex Connect Desktop first, then connect."
                        : "Invalid client ECDSA signature."
                }, ct);
                return;
            }

            var helloReply = new ProtocolEnvelope
            {
                MessageType = "hello",
                CorrelationId = first.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = first.SourceDeviceId,
                Status = "success",
                Payload = new Dictionary<string, object?>
                {
                    ["displayName"] = _identity.DisplayName,
                    ["platform"] = "WINDOWS",
                    ["publicKey"] = _identity.PublicKeyBase64,
                    ["fingerprint"] = _identity.Fingerprint,
                    ["signature"] = _identity.SignChallenge($"{_identity.DeviceId}|{challengeNonce}")
                }
            };
            await WriteSafeAsync(stream, helloReply, ct);

            _activePeerStream = stream;
            _activePeer = new ActivePeerConnection(first.SourceDeviceId, peerName, remoteIp, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            _store.AddAuditEvent("INFO", "SESSION_CONNECTED", $"Authenticated session active with {peerName} ({remoteIp})");
            ActivePeerChanged?.Invoke(_activePeer);
            StateChanged?.Invoke();

            try
            {
                while (!ct.IsCancellationRequested && !EmergencyStopActive)
                {
                    var msg = await ControlFrameCodec.ReadEnvelopeAsync(stream, ct);
                    if (msg == null) break;
                    await ProcessAuthenticatedMessageAsync(stream, first.SourceDeviceId, peerName, msg, ct);
                }
            }
            catch
            {
                // Client disconnected or network interrupted
            }
            finally
            {
                if (_activePeerStream == stream)
                {
                    _activePeerStream = null;
                    _activePeer = null;
                    ActivePeerChanged?.Invoke(null);
                    _store.AddAuditEvent("INFO", "SESSION_CLOSED", $"Disconnected session with {peerName}");
                    StateChanged?.Invoke();
                }
            }
        }
    }

    private async Task HandlePairRequestAsync(NetworkStream stream, ProtocolEnvelope req, CancellationToken ct)
    {
        var challengeNonce = req.Nonce ?? string.Empty;
        var peerPubB64 = GetString(req.Payload, "publicKey");
        var peerSigB64 = GetString(req.Payload, "signature");
        var peerName = GetString(req.Payload, "displayName");
        if (string.IsNullOrWhiteSpace(peerName)) peerName = "Android Device";
        var peerPlatform = GetString(req.Payload, "platform");
        if (string.IsNullOrWhiteSpace(peerPlatform)) peerPlatform = "ANDROID";
        var inviteNonce = GetString(req.Payload, "inviteNonce");
        if (string.IsNullOrWhiteSpace(inviteNonce)) inviteNonce = challengeNonce;

        var (sigValid, peerFp) = WindowsDeviceIdentity.VerifyPeerSignedChallenge(
            peerPubB64, peerSigB64, $"{req.SourceDeviceId}|{challengeNonce}");

        if (!sigValid)
        {
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pair_reject",
                CorrelationId = req.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = req.SourceDeviceId,
                Status = "denied",
                ErrorCode = "ERR_IDENTITY_MISMATCH",
                ErrorMessage = "Pairing signature verification failed."
            }, ct);
            return;
        }

        var sasCode = SasVerifier.DeriveVerificationCode(
            req.SourceDeviceId, _identity.DeviceId, peerFp, _identity.Fingerprint, inviteNonce);

        var pending = new PendingIncomingPairing(
            PeerDeviceId: req.SourceDeviceId,
            PeerDisplayName: peerName,
            PeerPlatform: peerPlatform,
            PeerFingerprint: peerFp,
            InviteNonce: inviteNonce,
            SasCode: sasCode,
            ExpiresAtMs: DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + ProtocolConstants.PairingInvitationTtlMs);

        _pendingPairings[req.SourceDeviceId] = pending;
        _store.AddAuditEvent("INFO", "PAIRING_REQUESTED", $"Incoming pairing from {peerName} • SAS {sasCode}");
        PairingRequested?.Invoke(pending);
        StateChanged?.Invoke();

        await WriteSafeAsync(stream, new ProtocolEnvelope
        {
            MessageType = "pair_challenge",
            CorrelationId = req.MessageId,
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = req.SourceDeviceId,
            Status = "success",
            Payload = new Dictionary<string, object?>
            {
                ["displayName"] = _identity.DisplayName,
                ["platform"] = "WINDOWS",
                ["publicKey"] = _identity.PublicKeyBase64,
                ["fingerprint"] = _identity.Fingerprint,
                ["inviteNonce"] = inviteNonce,
                ["sasCode"] = sasCode,
                ["signature"] = _identity.SignChallenge($"{_identity.DeviceId}|{challengeNonce}")
            }
        }, ct);
    }

    private async Task HandlePairConfirmAsync(NetworkStream stream, ProtocolEnvelope req, CancellationToken ct)
    {
        var peerPubB64 = GetString(req.Payload, "publicKey");
        var peerSigB64 = GetString(req.Payload, "signature");
        var peerName = GetString(req.Payload, "displayName");
        if (string.IsNullOrWhiteSpace(peerName)) peerName = "Android Device";
        var inviteNonce = GetString(req.Payload, "inviteNonce");
        var sasCode = GetString(req.Payload, "sasCode");

        var (sigValid, peerFp) = WindowsDeviceIdentity.VerifyPeerSignedChallenge(
            peerPubB64, peerSigB64, $"{req.SourceDeviceId}|{inviteNonce}|{sasCode}");

        if (!sigValid)
        {
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pair_reject",
                CorrelationId = req.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = req.SourceDeviceId,
                Status = "denied",
                ErrorCode = "ERR_IDENTITY_MISMATCH",
                ErrorMessage = "Invalid pairing confirmation signature."
            }, ct);
            return;
        }

        var expectedSas = SasVerifier.DeriveVerificationCode(
            req.SourceDeviceId, _identity.DeviceId, peerFp, _identity.Fingerprint, inviteNonce);
        if (!string.Equals(expectedSas, sasCode, StringComparison.Ordinal))
        {
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pair_reject",
                CorrelationId = req.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = req.SourceDeviceId,
                Status = "denied",
                ErrorCode = "ERR_IDENTITY_MISMATCH",
                ErrorMessage = "SAS verification code mismatch."
            }, ct);
            return;
        }

        // If the peer already proved physical access via our active 180s invitation nonce
        // or the Windows user already clicked Approve, complete trust immediately.
        PruneExpiredNonces();
        bool validFreshInvite = _activeInviteNonces.TryRemove(inviteNonce, out var exp) &&
                                exp >= DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        bool alreadyTrusted = _store.IsTrusted(req.SourceDeviceId, peerFp);

        if (validFreshInvite || alreadyTrusted)
        {
            _pendingPairings.TryRemove(req.SourceDeviceId, out _);
            _store.UpsertTrustedPeer(req.SourceDeviceId, peerName, peerFp);
            _store.AddAuditEvent("INFO", "PAIRING_COMPLETED", $"Paired {peerName} via verified invitation & SAS {sasCode}");
            StateChanged?.Invoke();

            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pair_confirm",
                CorrelationId = req.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = req.SourceDeviceId,
                Status = "success"
            }, ct);
        }
        else
        {
            // Keep pending until user clicks Approve on Windows Desktop screen
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pair_confirm",
                CorrelationId = req.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = req.SourceDeviceId,
                Status = "pending_approval"
            }, ct);
        }
    }

    private async Task ProcessAuthenticatedMessageAsync(
        NetworkStream stream,
        string peerDeviceId,
        string peerDisplayName,
        ProtocolEnvelope msg,
        CancellationToken ct)
    {
        if (msg.MessageType == "emergency_stop")
        {
            ActivateEmergencyStop();
            return;
        }
        if (msg.MessageType == "ping")
        {
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "pong",
                CorrelationId = msg.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = peerDeviceId,
                Status = "success"
            }, ct);
            return;
        }

        var cap = msg.Capability ?? string.Empty;
        if (string.IsNullOrEmpty(cap)) return;

        // Enforce per-device capability permission on Windows side
        if (!_store.IsCapabilityGranted(peerDeviceId, cap))
        {
            _store.AddAuditEvent("WARN", "CAPABILITY_DENIED", $"Blocked {cap} from {peerDisplayName} (disabled on PC)");
            StateChanged?.Invoke();
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "response",
                CorrelationId = msg.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = peerDeviceId,
                Capability = cap,
                Status = "denied",
                ErrorCode = "ERR_CAPABILITY_DENIED",
                ErrorMessage = $"Enable '{cap}' for {peerDisplayName} in Apex Connect Desktop."
            }, ct);
            return;
        }

        switch (cap)
        {
            case "system.metrics.read":
                await PushTelemetryToStreamAsync(stream, peerDeviceId, msg.MessageId, ct);
                break;

            case "clipboard.write":
            case "clipboard.read":
            {
                var content = GetString(msg.Payload, "content");
                if (!string.IsNullOrEmpty(content))
                {
                    ClipboardReceived?.Invoke(peerDisplayName, content);
                    _store.AddAuditEvent("INFO", "CLIPBOARD_RECEIVED", $"Received clipboard snippet ({content.Length} chars) from {peerDisplayName}");
                    StateChanged?.Invoke();
                }
                break;
            }

            case "link.share":
            {
                var url = GetString(msg.Payload, "url");
                if (Uri.TryCreate(url, UriKind.Absolute, out var uri) && (uri.Scheme == "http" || uri.Scheme == "https"))
                {
                    LinkReceived?.Invoke(peerDisplayName, url);
                    _store.AddAuditEvent("INFO", "LINK_RECEIVED", $"Received safe link from {peerDisplayName}: {url}");
                    StateChanged?.Invoke();
                }
                break;
            }

            case "file.send":
            case "file.receive":
                await HandleIncomingFileTransferAsync(peerDisplayName, msg.Payload);
                break;

            case "remote.input":
            {
                var action = GetString(msg.Payload, "action");
                if (action == "pointer.move")
                {
                    WindowsRemoteControlService.MoveMouseRelative(GetInt(msg.Payload, "dx"), GetInt(msg.Payload, "dy"));
                }
                else if (action is "pointer.click" or "mouse.click")
                {
                    WindowsRemoteControlService.ClickMouse(GetString(msg.Payload, "button"));
                }
                else if (action == "mouse.double_click")
                {
                    WindowsRemoteControlService.ClickMouse("left");
                    WindowsRemoteControlService.ClickMouse("left");
                }
                else if (action == "pointer.scroll")
                {
                    WindowsRemoteControlService.ScrollWheel(GetInt(msg.Payload, "delta", 1));
                }
                else if (action == "keyboard.text")
                {
                    WindowsRemoteControlService.TypeUnicodeText(GetString(msg.Payload, "text"));
                }
                else if (action == "keyboard.key")
                {
                    WindowsRemoteControlService.HandleNamedKey(GetString(msg.Payload, "key"));
                }
                break;
            }

            case "media.control":
            case "presentation.control":
            case "remote.media":
            case "remote.presentation":
                WindowsRemoteControlService.HandleMediaOrPresentationAction(GetString(msg.Payload, "action"));
                break;

            case "system.command.invoke":
            {
                var cmdId = GetString(msg.Payload, "commandId");
                var allowed = _allowlistedCommands.Contains(cmdId);
                if (allowed)
                {
                    WindowsRemoteControlService.HandleMediaOrPresentationAction(cmdId);
                    _store.AddAuditEvent("INFO", "COMMAND_EXECUTED", $"Executed allowlisted command '{cmdId}' from {peerDisplayName}");
                    StateChanged?.Invoke();
                }
                await WriteSafeAsync(stream, new ProtocolEnvelope
                {
                    MessageType = "response",
                    CorrelationId = msg.MessageId,
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = peerDeviceId,
                    Capability = cap,
                    Status = allowed ? "success" : "denied",
                    ErrorCode = allowed ? null : "ERR_COMMAND_NOT_ALLOWLISTED"
                }, ct);
                break;
            }

            case "developer.workspace.open":
                await HandleDeveloperWorkspaceRequestAsync(stream, peerDeviceId, msg, ct);
                break;

            case "folder.sync":
            {
                var folderPath = GetString(msg.Payload, "windowsFolderPath");
                var jobId = GetString(msg.Payload, "jobId");
                if (!_store.IsPathAuthorized(folderPath))
                {
                    await WriteSafeAsync(stream, new ProtocolEnvelope
                    {
                        MessageType = "response",
                        CorrelationId = msg.MessageId,
                        SourceDeviceId = _identity.DeviceId,
                        TargetDeviceId = peerDeviceId,
                        Capability = cap,
                        Status = "denied",
                        ErrorCode = "ERR_PATH_NOT_AUTHORIZED",
                        ErrorMessage = "Authorize this folder root in Apex Connect Desktop first."
                    }, ct);
                    return;
                }
                var items = FolderSyncPlanner.ScanAuthorizedFolder(folderPath);
                await WriteSafeAsync(stream, new ProtocolEnvelope
                {
                    MessageType = "response",
                    CorrelationId = msg.MessageId,
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = peerDeviceId,
                    Capability = cap,
                    Status = "success",
                    Payload = new Dictionary<string, object?> { ["jobId"] = jobId, ["fileCount"] = items.Count }
                }, ct);
                break;
            }

            case "device.find":
                Console.Beep(880, 350);
                _store.AddAuditEvent("INFO", "FIND_DEVICE", $"{peerDisplayName} triggered Find PC alert");
                StateChanged?.Invoke();
                break;
        }
    }

    private async Task HandleIncomingFileTransferAsync(string peerDisplayName, Dictionary<string, object?> payload)
    {
        var action = GetString(payload, "action");
        var transferId = GetString(payload, "transferId");
        if (string.IsNullOrEmpty(transferId)) return;

        if (action == "file.offer")
        {
            var fileName = GetString(payload, "fileName");
            if (!PathSafetyValidator.IsSafeRelativePath(fileName))
            {
                _store.AddAuditEvent("WARN", "UNSAFE_FILENAME_BLOCKED", $"Blocked unsafe transfer filename: {fileName}");
                StateChanged?.Invoke();
                return;
            }
            var totalBytes = GetLong(payload, "totalBytes");
            var sha = GetString(payload, "sha256");
            var tempPath = Path.Combine(_store.ReceiveDirectory, $".part_{transferId}");
            _incomingTransfers[transferId] = (tempPath, Path.GetFileName(fileName), totalBytes, sha);
            TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "RECEIVE", Path.GetFileName(fileName), 0, totalBytes, "TRANSFERRING", null, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        }
        else if (action == "file.chunk" && _incomingTransfers.TryGetValue(transferId, out var staging))
        {
            var b64 = GetString(payload, "dataBase64");
            if (!string.IsNullOrEmpty(b64))
            {
                var bytes = Convert.FromBase64String(b64);
                await using var fs = new FileStream(staging.TempPath, FileMode.Append, FileAccess.Write, FileShare.None);
                await fs.WriteAsync(bytes);
                TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "RECEIVE", staging.FileName, fs.Length, staging.TotalBytes, "TRANSFERRING", null, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
            }
        }
        else if (action == "file.complete" && _incomingTransfers.TryRemove(transferId, out var done))
        {
            if (!File.Exists(done.TempPath)) return;
            string actualSha;
            await using (var fs = File.OpenRead(done.TempPath))
            {
                actualSha = Convert.ToHexString(await SHA256.HashDataAsync(fs)).ToLowerInvariant();
            }

            if (!string.IsNullOrEmpty(done.ExpectedSha) && !string.Equals(actualSha, done.ExpectedSha, StringComparison.OrdinalIgnoreCase))
            {
                File.Delete(done.TempPath);
                _store.AddAuditEvent("CRITICAL", "TRANSFER_HASH_MISMATCH", $"Deleted corrupted transfer {done.FileName} from {peerDisplayName}");
                TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "RECEIVE", done.FileName, 0, done.TotalBytes, "FAILED", null, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
                StateChanged?.Invoke();
                return;
            }

            var finalPath = Path.Combine(_store.ReceiveDirectory, done.FileName);
            if (File.Exists(finalPath))
            {
                finalPath = Path.Combine(_store.ReceiveDirectory, $"{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}_{done.FileName}");
            }
            File.Move(done.TempPath, finalPath);
            var size = new FileInfo(finalPath).Length;
            _store.AddAuditEvent("INFO", "FILE_RECEIVED", $"Saved SHA-256 verified file '{Path.GetFileName(finalPath)}' from {peerDisplayName}");
            TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "RECEIVE", Path.GetFileName(finalPath), size, size, "COMPLETED", finalPath, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
            StateChanged?.Invoke();
        }
    }

    private async Task HandleDeveloperWorkspaceRequestAsync(NetworkStream stream, string peerDeviceId, ProtocolEnvelope msg, CancellationToken ct)
    {
        var action = GetString(msg.Payload, "action");
        var windowsPath = GetString(msg.Payload, "windowsPath");
        if (!_store.IsPathAuthorized(windowsPath))
        {
            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "response",
                CorrelationId = msg.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = peerDeviceId,
                Capability = msg.Capability,
                Status = "denied",
                ErrorCode = "ERR_PATH_NOT_AUTHORIZED",
                ErrorMessage = "Authorize this workspace folder in Apex Connect Desktop first."
            }, ct);
            return;
        }

        if (action == "build.start")
        {
            var taskId = GetString(msg.Payload, "taskId");
            var buildId = GetString(msg.Payload, "buildId");
            if (string.IsNullOrEmpty(buildId)) buildId = Guid.NewGuid().ToString();
            var workspaceId = GetString(msg.Payload, "workspaceId");
            var workspaceName = GetString(msg.Payload, "workspaceName");

            if (!ApprovedBuildTaskRegistry.TryGetApprovedTask(taskId, out var spec) || spec == null)
            {
                await WriteSafeAsync(stream, new ProtocolEnvelope
                {
                    MessageType = "response",
                    CorrelationId = msg.MessageId,
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = peerDeviceId,
                    Capability = msg.Capability,
                    Status = "denied",
                    ErrorCode = "ERR_TASK_NOT_APPROVED",
                    ErrorMessage = $"Task '{taskId}' is not in the approved non-shell registry."
                }, ct);
                return;
            }

            var startedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            var result = await WindowsBuildExecutor.RunApprovedTaskAsync(spec, windowsPath, ct);
            BuildUpdated?.Invoke(new BuildLogRecord(buildId, workspaceName, taskId, result.Status, result.SanitizedLog, startedAt));
            _store.AddAuditEvent("INFO", "BUILD_FINISHED", $"Task {taskId} on {workspaceName}: {result.Status} (exit {result.ExitCode})");
            StateChanged?.Invoke();

            await WriteSafeAsync(stream, new ProtocolEnvelope
            {
                MessageType = "response",
                CorrelationId = msg.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = peerDeviceId,
                Capability = msg.Capability,
                Status = "success",
                Payload = new Dictionary<string, object?>
                {
                    ["buildId"] = buildId,
                    ["workspaceId"] = workspaceId,
                    ["workspaceName"] = workspaceName,
                    ["taskId"] = spec.TaskId,
                    ["taskName"] = spec.DisplayName,
                    ["status"] = result.Status,
                    ["exitCode"] = result.ExitCode,
                    ["logOutput"] = result.SanitizedLog,
                    ["artifactName"] = result.ArtifactName,
                    ["artifactSha256"] = result.ArtifactSha256,
                    ["artifactSizeBytes"] = result.ArtifactSizeBytes,
                    ["startedAt"] = startedAt,
                    ["finishedAt"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                }
            }, ct);
        }
    }

    // --- Outbound Push Helpers from Windows Desktop to Active Connected Phone ---

    public async Task<bool> PushTelemetryToActivePeerAsync()
    {
        if (_activePeerStream == null || _activePeer == null || EmergencyStopActive) return false;
        await PushTelemetryToStreamAsync(_activePeerStream, _activePeer.DeviceId, null, CancellationToken.None);
        return true;
    }

    private async Task PushTelemetryToStreamAsync(NetworkStream stream, string peerDeviceId, string? correlationId, CancellationToken ct)
    {
        var snap = WindowsTelemetryService.CaptureSnapshot();
        await WriteSafeAsync(stream, new ProtocolEnvelope
        {
            MessageType = correlationId == null ? "event" : "response",
            CorrelationId = correlationId,
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = peerDeviceId,
            Capability = "system.metrics.read",
            Status = "success",
            Payload = new Dictionary<string, object?>
            {
                ["cpuPercent"] = snap.CpuPercent,
                ["cpuCoreCount"] = snap.CpuCoreCount,
                ["processorName"] = snap.ProcessorName,
                ["memoryUsedGb"] = snap.MemoryUsedGb,
                ["memoryTotalGb"] = snap.MemoryTotalGb,
                ["diskFreeGb"] = snap.DiskFreeGb,
                ["diskTotalGb"] = snap.DiskTotalGb,
                ["uptimeHours"] = snap.UptimeHours,
                ["osVersion"] = snap.OsVersion,
                ["laptopBatteryPercent"] = snap.LaptopBatteryPercent
            }
        }, ct);
    }

    public async Task<bool> SendClipboardToActivePeerAsync(string text)
    {
        if (_activePeerStream == null || _activePeer == null || EmergencyStopActive || string.IsNullOrWhiteSpace(text)) return false;
        await WriteSafeAsync(_activePeerStream, new ProtocolEnvelope
        {
            MessageType = "event",
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = _activePeer.DeviceId,
            Capability = "clipboard.write",
            Payload = new Dictionary<string, object?> { ["content"] = text.Trim() }
        }, CancellationToken.None);
        return true;
    }

    public async Task<bool> SendLinkToActivePeerAsync(string url)
    {
        if (_activePeerStream == null || _activePeer == null || EmergencyStopActive) return false;
        if (!Uri.TryCreate(url.Trim(), UriKind.Absolute, out var uri) || (uri.Scheme != "http" && uri.Scheme != "https")) return false;
        await WriteSafeAsync(_activePeerStream, new ProtocolEnvelope
        {
            MessageType = "event",
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = _activePeer.DeviceId,
            Capability = "link.share",
            Payload = new Dictionary<string, object?> { ["url"] = uri.ToString(), ["title"] = uri.Host }
        }, CancellationToken.None);
        return true;
    }

    public async Task<bool> SendFileToActivePeerAsync(string localFilePath)
    {
        if (_activePeerStream == null || _activePeer == null || EmergencyStopActive || !File.Exists(localFilePath)) return false;
        var info = new FileInfo(localFilePath);
        var transferId = Guid.NewGuid().ToString();
        string sha;
        await using (var hashStream = File.OpenRead(localFilePath))
            sha = Convert.ToHexString(await SHA256.HashDataAsync(hashStream)).ToLowerInvariant();

        await WriteSafeAsync(_activePeerStream, new ProtocolEnvelope
        {
            MessageType = "event",
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = _activePeer.DeviceId,
            Capability = "file.send",
            Payload = new Dictionary<string, object?>
            {
                ["action"] = "file.offer",
                ["transferId"] = transferId,
                ["fileName"] = info.Name,
                ["totalBytes"] = info.Length,
                ["sha256"] = sha
            }
        }, CancellationToken.None);

        var buffer = new byte[65_536];
        long sent = 0;
        int chunkIdx = 0;
        await using (var fs = File.OpenRead(localFilePath))
        {
            int read;
            while ((read = await fs.ReadAsync(buffer)) > 0)
            {
                var slice = read == buffer.Length ? buffer : buffer[..read];
                await WriteSafeAsync(_activePeerStream, new ProtocolEnvelope
                {
                    MessageType = "event",
                    SourceDeviceId = _identity.DeviceId,
                    TargetDeviceId = _activePeer.DeviceId,
                    Capability = "file.send",
                    Payload = new Dictionary<string, object?>
                    {
                        ["action"] = "file.chunk",
                        ["transferId"] = transferId,
                        ["chunkIndex"] = chunkIdx++,
                        ["dataBase64"] = Convert.ToBase64String(slice)
                    }
                }, CancellationToken.None);
                sent += read;
                TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "SEND", info.Name, sent, info.Length, "TRANSFERRING", localFilePath, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
            }
        }

        await WriteSafeAsync(_activePeerStream, new ProtocolEnvelope
        {
            MessageType = "event",
            SourceDeviceId = _identity.DeviceId,
            TargetDeviceId = _activePeer.DeviceId,
            Capability = "file.send",
            Payload = new Dictionary<string, object?>
            {
                ["action"] = "file.complete",
                ["transferId"] = transferId,
                ["sha256"] = sha,
                ["totalBytes"] = sent
            }
        }, CancellationToken.None);

        TransferUpdated?.Invoke(new TransferActivityRecord(transferId, "SEND", info.Name, sent, info.Length, "COMPLETED", localFilePath, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        return true;
    }

    private async Task WriteSafeAsync(NetworkStream stream, ProtocolEnvelope envelope, CancellationToken ct)
    {
        await _writeLock.WaitAsync(ct);
        try
        {
            await ControlFrameCodec.WriteEnvelopeAsync(stream, envelope, ct);
        }
        finally
        {
            _writeLock.Release();
        }
    }

    private void PruneExpiredNonces()
    {
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        foreach (var kv in _activeInviteNonces)
        {
            if (kv.Value < now) _activeInviteNonces.TryRemove(kv.Key, out _);
        }
    }

    private static string GetString(Dictionary<string, object?> map, string key)
    {
        if (!map.TryGetValue(key, out var val) || val == null) return string.Empty;
        if (val is JsonElement je) return je.ValueKind == JsonValueKind.String ? je.GetString() ?? "" : je.ToString();
        return val.ToString() ?? string.Empty;
    }

    private static int GetInt(Dictionary<string, object?> map, string key, int fallback = 0)
    {
        if (!map.TryGetValue(key, out var val) || val == null) return fallback;
        if (val is JsonElement je && je.TryGetInt32(out var n)) return n;
        return int.TryParse(val.ToString(), out var parsed) ? parsed : fallback;
    }

    private static long GetLong(Dictionary<string, object?> map, string key, long fallback = 0L)
    {
        if (!map.TryGetValue(key, out var val) || val == null) return fallback;
        if (val is JsonElement je && je.TryGetInt64(out var n)) return n;
        return long.TryParse(val.ToString(), out var parsed) ? parsed : fallback;
    }

    public ValueTask DisposeAsync()
    {
        DisconnectActivePeer();
        _cts?.Cancel();
        _listener?.Stop();
        return ValueTask.CompletedTask;
    }
}
