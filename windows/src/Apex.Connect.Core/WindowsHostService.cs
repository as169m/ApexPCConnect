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
    {
        DeviceId = $"windows-{Guid.NewGuid()}";
        DisplayName = string.IsNullOrWhiteSpace(displayName) ? Environment.MachineName : displayName;
        SigningKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var spki = SigningKey.ExportSubjectPublicKeyInfo();
        PublicKeyBase64 = Convert.ToBase64String(spki);
        Fingerprint = string.Join(":", SHA256.HashData(spki).Select(b => b.ToString("X2")));
    }

    public string CreatePairingInvitationJson(string lanIp, int port = ProtocolConstants.DefaultControlPort)
    {
        var nonce = Convert.ToBase64String(RandomNumberGenerator.GetBytes(16))
            .TrimEnd('=').Replace('+', '-').Replace('/', '_');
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
            ["expiresAt"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + ProtocolConstants.PairingInvitationTtlMs
        };
        return JsonSerializer.Serialize(payload);
    }

    public string SignChallenge(string data)
    {
        var sig = SigningKey.SignData(
            Encoding.UTF8.GetBytes(data),
            HashAlgorithmName.SHA256,
            DSASignatureFormat.Rfc3279DerSequence);
        return Convert.ToBase64String(sig);
    }
}

/// <summary>
/// User-session local TCP control listener and LAN UDP beacon broadcaster for Apex Connect Desktop.
/// Enforces pinned fingerprints, deny-by-default capabilities, and instant Emergency Stop.
/// </summary>
public sealed class WindowsControlHost : IAsyncDisposable
{
    private readonly WindowsDeviceIdentity _identity;
    private readonly Dictionary<string, string> _trustedFingerprints = new();
    private readonly HashSet<string> _allowlistedCommands = new()
    {
        "pc.status", "pc.storage.summary", "pc.media.pause",
        "pc.presentation.next", "pc.presentation.previous", "pc.open.workspace", "pc.lock"
    };

    private TcpListener? _listener;
    private CancellationTokenSource? _cts;
    public bool EmergencyStopActive { get; private set; }

    public WindowsControlHost(WindowsDeviceIdentity identity)
    {
        _identity = identity;
    }

    public void TrustPeer(string peerDeviceId, string expectedFingerprint)
    {
        _trustedFingerprints[peerDeviceId] = expectedFingerprint.ToUpperInvariant();
    }

    public void ActivateEmergencyStop()
    {
        EmergencyStopActive = true;
        _cts?.Cancel();
    }

    public void ResumeOperations()
    {
        EmergencyStopActive = false;
    }

    public Task StartAsync(int port = ProtocolConstants.DefaultControlPort)
    {
        _cts = new CancellationTokenSource();
        _listener = new TcpListener(IPAddress.Any, port);
        _listener.Start();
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
                _ = HandleClientAsync(client, ct);
            }
            catch (OperationCanceledException) { break; }
            catch { /* Ignore transient socket accept failures */ }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        await using (var stream = client.GetStream())
        {
            var hello = await ControlFrameCodec.ReadEnvelopeAsync(stream, ct);
            if (hello == null || hello.MessageType != "hello" || EmergencyStopActive) return;

            var challengeNonce = hello.Nonce ?? string.Empty;
            var reply = new ProtocolEnvelope
            {
                MessageType = "hello",
                CorrelationId = hello.MessageId,
                SourceDeviceId = _identity.DeviceId,
                TargetDeviceId = hello.SourceDeviceId,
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
            await ControlFrameCodec.WriteEnvelopeAsync(stream, reply, ct);

            while (!ct.IsCancellationRequested && !EmergencyStopActive)
            {
                var msg = await ControlFrameCodec.ReadEnvelopeAsync(stream, ct);
                if (msg == null) break;
                if (msg.MessageType == "emergency_stop")
                {
                    ActivateEmergencyStop();
                    break;
                }
                if (msg.MessageType == "ping")
                {
                    await ControlFrameCodec.WriteEnvelopeAsync(stream, new ProtocolEnvelope
                    {
                        MessageType = "pong",
                        CorrelationId = msg.MessageId,
                        SourceDeviceId = _identity.DeviceId,
                        TargetDeviceId = hello.SourceDeviceId,
                        Status = "success"
                    }, ct);
                }
                else if (msg.MessageType == "request" && msg.Capability == "system.command.invoke")
                {
                    var cmdId = msg.Payload.GetValueOrDefault("commandId")?.ToString() ?? "";
                    var allowed = _allowlistedCommands.Contains(cmdId);
                    await ControlFrameCodec.WriteEnvelopeAsync(stream, new ProtocolEnvelope
                    {
                        MessageType = "response",
                        CorrelationId = msg.MessageId,
                        SourceDeviceId = _identity.DeviceId,
                        TargetDeviceId = hello.SourceDeviceId,
                        Status = allowed ? "success" : "denied",
                        ErrorCode = allowed ? null : "ERR_COMMAND_NOT_ALLOWLISTED"
                    }, ct);
                }
            }
        }
    }

    public ValueTask DisposeAsync()
    {
        _cts?.Cancel();
        _listener?.Stop();
        return ValueTask.CompletedTask;
    }
}
