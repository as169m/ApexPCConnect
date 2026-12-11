using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Apex.Connect.Protocol;

public static class ProtocolConstants
{
    public const int ProtocolVersion = 1;
    public const string ServiceType = "_apexconnect._tcp";
    public const int DefaultControlPort = 51420;
    public const int DefaultTransferPort = 51421;
    public const int DefaultDiscoveryUdpPort = 51422;
    public const int MaxControlFrameBytes = 1_048_576;
    public const long PairingInvitationTtlMs = 180_000;
}

public sealed class ProtocolEnvelope
{
    [JsonPropertyName("protocolVersion")] public int ProtocolVersion { get; set; } = ProtocolConstants.ProtocolVersion;
    [JsonPropertyName("messageId")] public string MessageId { get; set; } = Guid.NewGuid().ToString();
    [JsonPropertyName("correlationId")] public string? CorrelationId { get; set; }
    [JsonPropertyName("messageType")] public string MessageType { get; set; } = "request";
    [JsonPropertyName("sourceDeviceId")] public string SourceDeviceId { get; set; } = string.Empty;
    [JsonPropertyName("targetDeviceId")] public string? TargetDeviceId { get; set; }
    [JsonPropertyName("capability")] public string? Capability { get; set; }
    [JsonPropertyName("timestamp")] public long Timestamp { get; set; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    [JsonPropertyName("nonce")] public string? Nonce { get; set; } = Convert.ToBase64String(RandomNumberGenerator.GetBytes(16)).TrimEnd('=').Replace('+', '-').Replace('/', '_');
    [JsonPropertyName("status")] public string? Status { get; set; }
    [JsonPropertyName("errorCode")] public string? ErrorCode { get; set; }
    [JsonPropertyName("errorMessage")] public string? ErrorMessage { get; set; }
    [JsonPropertyName("payload")] public Dictionary<string, object?> Payload { get; set; } = new();
}

/// <summary>
/// Cross-platform deterministic Short Authentication String (SAS) verifier.
/// Matches Android Kotlin com.example.core.protocol.SasVerifier bit-for-bit.
/// </summary>
public static class SasVerifier
{
    public static string BuildCanonicalTranscript(
        string initiatorDeviceId,
        string responderDeviceId,
        string initiatorFingerprint,
        string responderFingerprint,
        string inviteNonce)
    {
        var ids = new[] { initiatorDeviceId.Trim(), responderDeviceId.Trim() };
        Array.Sort(ids, StringComparer.Ordinal);
        var fps = new[] { initiatorFingerprint.Trim().ToUpperInvariant(), responderFingerprint.Trim().ToUpperInvariant() };
        Array.Sort(fps, StringComparer.Ordinal);
        return $"APEX-CONNECT-PAIR-V1|{ids[0]}|{ids[1]}|{fps[0]}|{fps[1]}|{inviteNonce.Trim()}";
    }

    public static string DeriveVerificationCode(
        string initiatorDeviceId,
        string responderDeviceId,
        string initiatorFingerprint,
        string responderFingerprint,
        string inviteNonce)
    {
        var transcript = BuildCanonicalTranscript(
            initiatorDeviceId, responderDeviceId, initiatorFingerprint, responderFingerprint, inviteNonce);
        var digest = SHA256.HashData(Encoding.UTF8.GetBytes(transcript));
        int value = (((digest[0] & 0x7F) << 24) | (digest[1] << 16) | (digest[2] << 8) | digest[3]) % 1_000_000;
        var padded = value.ToString("D6");
        return $"{padded[..3]}-{padded[3..6]}";
    }
}

public static class ControlFrameCodec
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull
    };

    public static async Task WriteEnvelopeAsync(Stream stream, ProtocolEnvelope envelope, CancellationToken ct = default)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(envelope, JsonOptions);
        if (bytes.Length > ProtocolConstants.MaxControlFrameBytes)
            throw new InvalidOperationException("Frame exceeds 1 MiB protocol limit.");

        var header = new byte[4];
        BinaryPrimitives.WriteInt32BigEndian(header, bytes.Length);
        await stream.WriteAsync(header, ct);
        await stream.WriteAsync(bytes, ct);
        await stream.FlushAsync(ct);
    }

    public static async Task<ProtocolEnvelope?> ReadEnvelopeAsync(Stream stream, CancellationToken ct = default)
    {
        var header = new byte[4];
        if (!await ReadExactAsync(stream, header, ct)) return null;
        int length = BinaryPrimitives.ReadInt32BigEndian(header);
        if (length <= 0 || length > ProtocolConstants.MaxControlFrameBytes)
            throw new InvalidDataException($"Invalid control frame length: {length}");

        var payload = new byte[length];
        if (!await ReadExactAsync(stream, payload, ct)) return null;
        return JsonSerializer.Deserialize<ProtocolEnvelope>(payload, JsonOptions);
    }

    private static async Task<bool> ReadExactAsync(Stream stream, byte[] buffer, CancellationToken ct)
    {
        int offset = 0;
        while (offset < buffer.Length)
        {
            int read = await stream.ReadAsync(buffer.AsMemory(offset, buffer.Length - offset), ct);
            if (read == 0) return false;
            offset += read;
        }
        return true;
    }
}

public static class PathSafetyValidator
{
    private static readonly HashSet<string> WindowsReserved = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON","PRN","AUX","NUL","COM1","COM2","COM3","COM4","COM5","COM6","COM7","COM8","COM9",
        "LPT1","LPT2","LPT3","LPT4","LPT5","LPT6","LPT7","LPT8","LPT9"
    };

    public static bool IsSafeRelativePath(string rawPath)
    {
        if (string.IsNullOrWhiteSpace(rawPath) || rawPath.Contains('\0')) return false;
        if (rawPath.StartsWith('/') || rawPath.StartsWith('\\')) return false;
        if (rawPath.Length >= 2 && char.IsLetter(rawPath[0]) && rawPath[1] == ':') return false;

        var segments = rawPath.Replace('\\', '/').Split('/');
        if (segments.Length > 16) return false;

        foreach (var seg in segments)
        {
            if (string.IsNullOrWhiteSpace(seg) || seg == "." || seg == "..") return false;
            var baseName = seg.Split('.')[0];
            if (WindowsReserved.Contains(baseName)) return false;
        }
        return true;
    }
}
