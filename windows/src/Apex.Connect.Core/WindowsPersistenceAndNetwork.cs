using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Apex.Connect.Protocol;

namespace Apex.Connect.Core;

public sealed record LanInterfaceInfo(
    string Name,
    string IpAddress,
    string BroadcastAddress,
    bool HasGateway
)
{
    public override string ToString() => $"{IpAddress} ({Name})";
}

/// <summary>
/// Selects real Wi-Fi / Ethernet LAN IPv4 interfaces on Windows and avoids virtual
/// Hyper-V, WSL, Docker, VirtualBox, or APIPA adapters that break phone-to-PC connectivity.
/// </summary>
public static class WindowsLanNetworkHelper
{
    private static readonly string[] VirtualKeywords =
    {
        "vethernet", "wsl", "hyper-v", "virtualbox", "vmware", "docker", "loopback", "pseudo", "bluetooth"
    };

    public static List<LanInterfaceInfo> GetActiveLanInterfaces()
    {
        var results = new List<LanInterfaceInfo>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

            var nameLower = $"{nic.Name} {nic.Description}".ToLowerInvariant();
            bool looksVirtual = VirtualKeywords.Any(k => nameLower.Contains(k));

            var props = nic.GetIPProperties();
            bool hasGateway = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.Any.Equals(g.Address));

            foreach (var uni in props.UnicastAddresses)
            {
                if (uni.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                if (IPAddress.IsLoopback(uni.Address)) continue;

                var bytes = uni.Address.GetAddressBytes();
                // Skip APIPA 169.254.x.x
                if (bytes[0] == 169 && bytes[1] == 254) continue;

                var maskBytes = uni.IPv4Mask?.GetAddressBytes();
                string broadcast = "255.255.255.255";
                if (maskBytes is { Length: 4 })
                {
                    var bcast = new byte[4];
                    for (int i = 0; i < 4; i++) bcast[i] = (byte)(bytes[i] | ~maskBytes[i]);
                    broadcast = new IPAddress(bcast).ToString();
                }

                // Only include virtual adapters as a last resort
                if (!looksVirtual || hasGateway)
                {
                    results.Add(new LanInterfaceInfo(nic.Name, uni.Address.ToString(), broadcast, hasGateway));
                }
            }
        }

        return results
            .OrderByDescending(i => i.HasGateway)
            .ThenByDescending(i => i.IpAddress.StartsWith("192.168.") || i.IpAddress.StartsWith("10."))
            .ToList();
    }

    public static string GetPreferredLanIp()
    {
        var interfaces = GetActiveLanInterfaces();
        return interfaces.FirstOrDefault()?.IpAddress ?? "127.0.0.1";
    }
}

/// <summary>
/// Zero-dependency Windows DPAPI CurrentUser protector using crypt32.dll on Windows.
/// </summary>
internal static class WindowsDpapiProtector
{
    [StructLayout(LayoutKind.Sequential)]
    private struct DATA_BLOB
    {
        public int cbData;
        public IntPtr pbData;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptProtectData(
        ref DATA_BLOB pDataIn,
        string? szDataDescr,
        IntPtr pOptionalEntropy,
        IntPtr pvReserved,
        IntPtr pPromptStruct,
        int dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptUnprotectData(
        ref DATA_BLOB pDataIn,
        IntPtr ppszDataDescr,
        IntPtr pOptionalEntropy,
        IntPtr pvReserved,
        IntPtr pPromptStruct,
        int dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr LocalFree(IntPtr hMem);

    public static byte[] Protect(byte[] plain)
    {
        if (!OperatingSystem.IsWindows()) return plain;
        var inBlob = new DATA_BLOB { cbData = plain.Length, pbData = Marshal.AllocHGlobal(plain.Length) };
        try
        {
            Marshal.Copy(plain, 0, inBlob.pbData, plain.Length);
            if (!CryptProtectData(ref inBlob, "ApexConnectIdentity", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, out var outBlob))
                return plain;
            try
            {
                var result = new byte[outBlob.cbData];
                Marshal.Copy(outBlob.pbData, result, 0, outBlob.cbData);
                return result;
            }
            finally
            {
                LocalFree(outBlob.pbData);
            }
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
        }
    }

    public static byte[] Unprotect(byte[] cipher)
    {
        if (!OperatingSystem.IsWindows()) return cipher;
        var inBlob = new DATA_BLOB { cbData = cipher.Length, pbData = Marshal.AllocHGlobal(cipher.Length) };
        try
        {
            Marshal.Copy(cipher, 0, inBlob.pbData, cipher.Length);
            if (!CryptUnprotectData(ref inBlob, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, out var outBlob))
                return cipher;
            try
            {
                var result = new byte[outBlob.cbData];
                Marshal.Copy(outBlob.pbData, result, 0, outBlob.cbData);
                return result;
            }
            finally
            {
                LocalFree(outBlob.pbData);
            }
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
        }
    }
}

public sealed class TrustedPeerRecord
{
    public string DeviceId { get; set; } = string.Empty;
    public string DisplayName { get; set; } = "Android Phone";
    public string Platform { get; set; } = "ANDROID";
    public string Fingerprint { get; set; } = string.Empty;
    public long PairedAtMs { get; set; }
    public bool Revoked { get; set; }
    public Dictionary<string, bool> Capabilities { get; set; } = DefaultCapabilities();

    public static Dictionary<string, bool> DefaultCapabilities() => new(StringComparer.Ordinal)
    {
        ["device.info.read"] = true,
        ["device.battery.read"] = true,
        ["system.metrics.read"] = true,
        ["file.send"] = true,
        ["file.receive"] = true,
        ["clipboard.read"] = true,
        ["clipboard.write"] = true,
        ["link.share"] = true,
        ["media.control"] = true,
        ["presentation.control"] = true,
        ["remote.input"] = false,
        ["system.command.invoke"] = false,
        ["developer.workspace.open"] = false,
        ["folder.sync"] = false,
        ["device.find"] = true
    };
}

public sealed class AuditLogRecord
{
    public long TimestampMs { get; set; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    public string Severity { get; set; } = "INFO";
    public string EventType { get; set; } = string.Empty;
    public string Summary { get; set; } = string.Empty;
}

public sealed class PersistedWindowsState
{
    public List<TrustedPeerRecord> TrustedPeers { get; set; } = new();
    public List<string> AuthorizedFolders { get; set; } = new();
    public List<AuditLogRecord> AuditEvents { get; set; } = new();
}

/// <summary>
/// Persists Windows ECDSA identity (DPAPI protected), trusted Android peers,
/// per-device capability toggles, authorized folder roots, and security audit logs.
/// </summary>
public sealed class WindowsPersistenceStore
{
    private readonly string _baseDir;
    private readonly string _identityPath;
    private readonly string _statePath;
    private readonly object _lock = new();
    private PersistedWindowsState _state;

    public string ReceiveDirectory { get; }

    public WindowsPersistenceStore(string? customBaseDir = null)
    {
        _baseDir = customBaseDir ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "ApexConnect");
        Directory.CreateDirectory(_baseDir);
        _identityPath = Path.Combine(_baseDir, "identity.json");
        _statePath = Path.Combine(_baseDir, "state.json");

        ReceiveDirectory = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
            "Downloads",
            "ApexConnect");
        Directory.CreateDirectory(ReceiveDirectory);

        _state = LoadState();
        if (!_state.AuthorizedFolders.Any(f => string.Equals(f, ReceiveDirectory, StringComparison.OrdinalIgnoreCase)))
        {
            _state.AuthorizedFolders.Add(ReceiveDirectory);
            SaveState();
        }
    }

    private sealed class StoredIdentityDto
    {
        public string DeviceId { get; set; } = string.Empty;
        public string DisplayName { get; set; } = string.Empty;
        public string ProtectedPrivateKeyBase64 { get; set; } = string.Empty;
    }

    public WindowsDeviceIdentity LoadOrCreateIdentity()
    {
        lock (_lock)
        {
            if (File.Exists(_identityPath))
            {
                try
                {
                    var dto = JsonSerializer.Deserialize<StoredIdentityDto>(File.ReadAllText(_identityPath));
                    if (dto != null && !string.IsNullOrWhiteSpace(dto.DeviceId) && !string.IsNullOrWhiteSpace(dto.ProtectedPrivateKeyBase64))
                    {
                        var pkcs8 = WindowsDpapiProtector.Unprotect(Convert.FromBase64String(dto.ProtectedPrivateKeyBase64));
                        var ecdsa = ECDsa.Create();
                        ecdsa.ImportPkcs8PrivateKey(pkcs8, out _);
                        return new WindowsDeviceIdentity(dto.DeviceId, dto.DisplayName, ecdsa);
                    }
                }
                catch
                {
                    // Fall through and regenerate if corrupted
                }
            }

            var created = new WindowsDeviceIdentity();
            var rawKey = created.SigningKey.ExportPkcs8PrivateKey();
            var protectedKey = WindowsDpapiProtector.Protect(rawKey);
            var saveDto = new StoredIdentityDto
            {
                DeviceId = created.DeviceId,
                DisplayName = created.DisplayName,
                ProtectedPrivateKeyBase64 = Convert.ToBase64String(protectedKey)
            };
            File.WriteAllText(_identityPath, JsonSerializer.Serialize(saveDto, new JsonSerializerOptions { WriteIndented = true }));
            return created;
        }
    }

    public List<TrustedPeerRecord> GetTrustedPeers()
    {
        lock (_lock) return _state.TrustedPeers.ToList();
    }

    public TrustedPeerRecord? GetPeer(string deviceId)
    {
        lock (_lock) return _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId);
    }

    public bool IsTrusted(string deviceId, string presentedFingerprint)
    {
        lock (_lock)
        {
            var peer = _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId && !p.Revoked);
            return peer != null && string.Equals(peer.Fingerprint, presentedFingerprint, StringComparison.OrdinalIgnoreCase);
        }
    }

    public bool IsCapabilityGranted(string deviceId, string capabilityId)
    {
        lock (_lock)
        {
            var peer = _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId && !p.Revoked);
            if (peer == null) return false;
            return peer.Capabilities.TryGetValue(capabilityId, out var granted) && granted;
        }
    }

    public void UpsertTrustedPeer(string deviceId, string displayName, string fingerprint, string platform = "ANDROID")
    {
        lock (_lock)
        {
            var existing = _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId);
            if (existing != null)
            {
                existing.DisplayName = displayName;
                existing.Fingerprint = fingerprint.ToUpperInvariant();
                existing.Revoked = false;
            }
            else
            {
                _state.TrustedPeers.Add(new TrustedPeerRecord
                {
                    DeviceId = deviceId,
                    DisplayName = displayName,
                    Platform = platform,
                    Fingerprint = fingerprint.ToUpperInvariant(),
                    PairedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                });
            }
            SaveState();
        }
    }

    public void SetCapability(string deviceId, string capabilityId, bool granted)
    {
        lock (_lock)
        {
            var peer = _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId);
            if (peer != null)
            {
                peer.Capabilities[capabilityId] = granted;
                SaveState();
            }
        }
    }

    public void RevokePeer(string deviceId)
    {
        lock (_lock)
        {
            var peer = _state.TrustedPeers.FirstOrDefault(p => p.DeviceId == deviceId);
            if (peer != null)
            {
                peer.Revoked = true;
                foreach (var key in peer.Capabilities.Keys.ToList())
                    peer.Capabilities[key] = false;
                SaveState();
            }
        }
    }

    public void ForgetPeer(string deviceId)
    {
        lock (_lock)
        {
            _state.TrustedPeers.RemoveAll(p => p.DeviceId == deviceId);
            SaveState();
        }
    }

    public List<string> GetAuthorizedFolders()
    {
        lock (_lock) return _state.AuthorizedFolders.ToList();
    }

    public void AddAuthorizedFolder(string path)
    {
        if (string.IsNullOrWhiteSpace(path)) return;
        var canonical = Path.GetFullPath(path).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        lock (_lock)
        {
            if (!_state.AuthorizedFolders.Any(f => string.Equals(f, canonical, StringComparison.OrdinalIgnoreCase)))
            {
                _state.AuthorizedFolders.Add(canonical);
                SaveState();
            }
        }
    }

    public void RemoveAuthorizedFolder(string path)
    {
        lock (_lock)
        {
            _state.AuthorizedFolders.RemoveAll(f => string.Equals(f, path, StringComparison.OrdinalIgnoreCase));
            SaveState();
        }
    }

    public bool IsPathAuthorized(string requestedPath)
    {
        if (string.IsNullOrWhiteSpace(requestedPath)) return false;
        var canonical = Path.GetFullPath(requestedPath).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        lock (_lock)
        {
            return _state.AuthorizedFolders.Any(root =>
                string.Equals(canonical, root, StringComparison.OrdinalIgnoreCase) ||
                canonical.StartsWith(root + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase));
        }
    }

    public List<AuditLogRecord> GetAuditEvents()
    {
        lock (_lock) return _state.AuditEvents.OrderByDescending(e => e.TimestampMs).Take(120).ToList();
    }

    public void AddAuditEvent(string severity, string eventType, string summary)
    {
        lock (_lock)
        {
            _state.AuditEvents.Insert(0, new AuditLogRecord
            {
                TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                Severity = severity,
                EventType = eventType,
                Summary = summary
            });
            if (_state.AuditEvents.Count > 150)
                _state.AuditEvents.RemoveRange(150, _state.AuditEvents.Count - 150);
            SaveState();
        }
    }

    private PersistedWindowsState LoadState()
    {
        if (!File.Exists(_statePath)) return new PersistedWindowsState();
        try
        {
            return JsonSerializer.Deserialize<PersistedWindowsState>(File.ReadAllText(_statePath))
                   ?? new PersistedWindowsState();
        }
        catch
        {
            return new PersistedWindowsState();
        }
    }

    private void SaveState()
    {
        try
        {
            File.WriteAllText(_statePath, JsonSerializer.Serialize(_state, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch
        {
            // Ignore transient IO write errors
        }
    }
}

/// <summary>
/// LAN UDP discovery broadcaster & probe responder on port 51422.
/// Advertises Windows workstation presence to Android devices on the same subnet
/// and responds immediately to Android UDP probes.
/// </summary>
public sealed class WindowsLanDiscoveryService : IAsyncDisposable
{
    private readonly WindowsDeviceIdentity _identity;
    private readonly Func<string> _lanIpProvider;
    private readonly int _controlPort;
    private UdpClient? _udpListener;
    private CancellationTokenSource? _cts;

    public bool IsActive { get; private set; }

    public WindowsLanDiscoveryService(
        WindowsDeviceIdentity identity,
        Func<string> lanIpProvider,
        int controlPort = ProtocolConstants.DefaultControlPort)
    {
        _identity = identity;
        _lanIpProvider = lanIpProvider;
        _controlPort = controlPort;
    }

    public Task StartAsync()
    {
        _cts = new CancellationTokenSource();
        try
        {
            _udpListener = new UdpClient();
            _udpListener.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _udpListener.Client.Bind(new IPEndPoint(IPAddress.Any, ProtocolConstants.DefaultDiscoveryUdpPort));
            _udpListener.EnableBroadcast = true;
            IsActive = true;
            _ = ListenLoopAsync(_cts.Token);
            _ = BroadcastLoopAsync(_cts.Token);
        }
        catch
        {
            IsActive = false;
        }
        return Task.CompletedTask;
    }

    private byte[] BuildBeaconPayload()
    {
        var hostIp = _lanIpProvider();
        var payload = new Dictionary<string, object>
        {
            ["service"] = ProtocolConstants.ServiceType,
            ["v"] = ProtocolConstants.ProtocolVersion,
            ["id"] = _identity.DeviceId,
            ["name"] = _identity.DisplayName,
            ["platform"] = "WINDOWS",
            ["host"] = hostIp,
            ["port"] = _controlPort,
            ["fp"] = _identity.Fingerprint[..Math.Min(23, _identity.Fingerprint.Length)],
            ["fullFp"] = _identity.Fingerprint
        };
        return JsonSerializer.SerializeToUtf8Bytes(payload);
    }

    private async Task BroadcastLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                await SendBroadcastBeaconAsync(ct);
            }
            catch { /* Ignore transient network changes */ }
            try { await Task.Delay(3_000, ct); } catch (OperationCanceledException) { break; }
        }
    }

    public async Task SendBroadcastBeaconAsync(CancellationToken ct = default)
    {
        if (_udpListener == null) return;
        var data = BuildBeaconPayload();
        var targets = new HashSet<string>(StringComparer.Ordinal) { "255.255.255.255" };
        foreach (var nic in WindowsLanNetworkHelper.GetActiveLanInterfaces())
        {
            targets.Add(nic.BroadcastAddress);
        }
        foreach (var bcast in targets)
        {
            try
            {
                await _udpListener.SendAsync(data, new IPEndPoint(IPAddress.Parse(bcast), ProtocolConstants.DefaultDiscoveryUdpPort), ct);
            }
            catch { /* Some interfaces may reject global broadcast */ }
        }
    }

    private async Task ListenLoopAsync(CancellationToken ct)
    {
        if (_udpListener == null) return;
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var received = await _udpListener.ReceiveAsync(ct);
                var text = Encoding.UTF8.GetString(received.Buffer);
                if (text.Contains(ProtocolConstants.ServiceType, StringComparison.Ordinal) &&
                    !text.Contains(_identity.DeviceId, StringComparison.Ordinal))
                {
                    // Reply directly to the probing Android device so discovery happens instantly
                    var reply = BuildBeaconPayload();
                    await _udpListener.SendAsync(reply, new IPEndPoint(received.RemoteEndPoint.Address, ProtocolConstants.DefaultDiscoveryUdpPort), ct);
                }
            }
            catch (OperationCanceledException) { break; }
            catch { /* Ignore malformed UDP packets */ }
        }
    }

    public ValueTask DisposeAsync()
    {
        IsActive = false;
        _cts?.Cancel();
        _udpListener?.Dispose();
        return ValueTask.CompletedTask;
    }
}
