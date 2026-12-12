using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;

namespace Apex.Connect.Core;

public sealed record WindowsTelemetrySnapshot(
    float? CpuPercent,
    int CpuCoreCount,
    string ProcessorName,
    float? MemoryUsedGb,
    float? MemoryTotalGb,
    float? DiskFreeGb,
    float? DiskTotalGb,
    float UptimeHours,
    string OsVersion,
    int? LaptopBatteryPercent
);

/// <summary>
/// Captures real Windows hardware telemetry via Win32 kernel32 P/Invoke and .NET DriveInfo.
/// Never fabricates metrics; returns null for unavailable sensors (e.g., battery on desktop PCs).
/// </summary>
public static class WindowsTelemetryService
{
    private static ulong _lastIdle;
    private static ulong _lastKernel;
    private static ulong _lastUser;

    [StructLayout(LayoutKind.Sequential)]
    private struct MEMORYSTATUSEX
    {
        public uint dwLength;
        public uint dwMemoryLoad;
        public ulong ullTotalPhys;
        public ulong ullAvailPhys;
        public ulong ullTotalPageFile;
        public ulong ullAvailPageFile;
        public ulong ullTotalVirtual;
        public ulong ullAvailVirtual;
        public ulong ullAvailExtendedVirtual;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SYSTEM_POWER_STATUS
    {
        public byte ACLineStatus;
        public byte BatteryFlag;
        public byte BatteryLifePercent;
        public byte SystemStatusFlag;
        public int BatteryLifeTime;
        public int BatteryFullLifeTime;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX lpBuffer);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetSystemPowerStatus(out SYSTEM_POWER_STATUS lpSystemPowerStatus);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetSystemTimes(out ulong idleTime, out ulong kernelTime, out ulong userTime);

    public static WindowsTelemetrySnapshot CaptureSnapshot()
    {
        float? memUsedGb = null;
        float? memTotalGb = null;
        int? batteryPct = null;
        float? cpuPct = null;

        if (OperatingSystem.IsWindows())
        {
            var mem = new MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf<MEMORYSTATUSEX>() };
            if (GlobalMemoryStatusEx(ref mem) && mem.ullTotalPhys > 0)
            {
                memTotalGb = MathF.Round(mem.ullTotalPhys / (1024f * 1024f * 1024f), 2);
                memUsedGb = MathF.Round((mem.ullTotalPhys - mem.ullAvailPhys) / (1024f * 1024f * 1024f), 2);
            }

            if (GetSystemPowerStatus(out var pwr) && pwr.BatteryFlag != 128 && pwr.BatteryLifePercent <= 100)
            {
                batteryPct = pwr.BatteryLifePercent;
            }

            if (GetSystemTimes(out var idle, out var kernel, out var user))
            {
                if (_lastKernel != 0)
                {
                    var dIdle = idle - _lastIdle;
                    var dTotal = (kernel - _lastKernel) + (user - _lastUser);
                    if (dTotal > 0)
                        cpuPct = MathF.Round(Math.Clamp((float)(dTotal - dIdle) * 100f / dTotal, 0f, 100f), 1);
                }
                _lastIdle = idle;
                _lastKernel = kernel;
                _lastUser = user;
            }
        }

        float? diskFreeGb = null;
        float? diskTotalGb = null;
        try
        {
            var root = Path.GetPathRoot(Environment.SystemDirectory) ?? "C:\\";
            var drive = new DriveInfo(root);
            if (drive.IsReady)
            {
                diskFreeGb = MathF.Round(drive.AvailableFreeSpace / (1024f * 1024f * 1024f), 1);
                diskTotalGb = MathF.Round(drive.TotalSize / (1024f * 1024f * 1024f), 1);
            }
        }
        catch { /* Ignore unavailable drive info */ }

        return new WindowsTelemetrySnapshot(
            CpuPercent: cpuPct,
            CpuCoreCount: Environment.ProcessorCount,
            ProcessorName: Environment.GetEnvironmentVariable("PROCESSOR_IDENTIFIER") ?? "Windows Workstation",
            MemoryUsedGb: memUsedGb,
            MemoryTotalGb: memTotalGb,
            DiskFreeGb: diskFreeGb,
            DiskTotalGb: diskTotalGb,
            UptimeHours: MathF.Round(Environment.TickCount64 / 3_600_000f, 1),
            OsVersion: Environment.OSVersion.VersionString,
            LaptopBatteryPercent: batteryPct
        );
    }
}

/// <summary>
/// Real Win32 SendInput & LockWorkStation dispatcher for authorized remote input, media, and presentation controls.
/// Never invokes shell commands; strictly gated by WindowsControlHost capability checks & Emergency Stop.
/// </summary>
public static class WindowsRemoteControlService
{
    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;
    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion U;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool LockWorkStation();

    public static void MoveMouseRelative(int dx, int dy)
    {
        if (!OperatingSystem.IsWindows()) return;
        var inputs = new[]
        {
            new INPUT { type = INPUT_MOUSE, U = new InputUnion { mi = new MOUSEINPUT { dx = dx, dy = dy, dwFlags = MOUSEEVENTF_MOVE } } }
        };
        SendInput(1, inputs, Marshal.SizeOf<INPUT>());
    }

    public static void ClickMouse(string button)
    {
        if (!OperatingSystem.IsWindows()) return;
        bool right = string.Equals(button, "right", StringComparison.OrdinalIgnoreCase);
        uint down = right ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_LEFTDOWN;
        uint up = right ? MOUSEEVENTF_RIGHTUP : MOUSEEVENTF_LEFTUP;
        var inputs = new[]
        {
            new INPUT { type = INPUT_MOUSE, U = new InputUnion { mi = new MOUSEINPUT { dwFlags = down } } },
            new INPUT { type = INPUT_MOUSE, U = new InputUnion { mi = new MOUSEINPUT { dwFlags = up } } }
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }

    public static void ScrollWheel(int delta)
    {
        if (!OperatingSystem.IsWindows()) return;
        var inputs = new[]
        {
            new INPUT { type = INPUT_MOUSE, U = new InputUnion { mi = new MOUSEINPUT { mouseData = unchecked((uint)(delta * 120)), dwFlags = MOUSEEVENTF_WHEEL } } }
        };
        SendInput(1, inputs, Marshal.SizeOf<INPUT>());
    }

    public static void PressVirtualKey(ushort vk)
    {
        if (!OperatingSystem.IsWindows()) return;
        var inputs = new[]
        {
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = vk } } },
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = vk, dwFlags = KEYEVENTF_KEYUP } } }
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }

    public static void TypeUnicodeText(string text)
    {
        if (!OperatingSystem.IsWindows() || string.IsNullOrEmpty(text)) return;
        var safe = text.Length > 256 ? text[..256] : text;
        foreach (char c in safe)
        {
            var inputs = new[]
            {
                new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wScan = c, dwFlags = KEYEVENTF_UNICODE } } },
                new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wScan = c, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP } } }
            };
            SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
        }
    }

    public static void HandleMediaOrPresentationAction(string action)
    {
        switch (action)
        {
            case "media.play_pause":
            case "pc.media.pause":
                PressVirtualKey(0xB3); // VK_MEDIA_PLAY_PAUSE
                break;
            case "media.next":
                PressVirtualKey(0xB0); // VK_MEDIA_NEXT_TRACK
                break;
            case "media.previous":
            case "media.prev":
                PressVirtualKey(0xB1); // VK_MEDIA_PREV_TRACK
                break;
            case "media.volume_up":
            case "media.vol_up":
            case "volume.up":
                PressVirtualKey(0xAF); // VK_VOLUME_UP
                break;
            case "media.volume_down":
            case "media.vol_down":
            case "volume.down":
                PressVirtualKey(0xAE); // VK_VOLUME_DOWN
                break;
            case "media.mute":
            case "volume.mute":
                PressVirtualKey(0xAD); // VK_VOLUME_MUTE
                break;
            case "presentation.next":
            case "pc.presentation.next":
                PressVirtualKey(0x27); // VK_RIGHT
                break;
            case "presentation.previous":
            case "pc.presentation.previous":
                PressVirtualKey(0x25); // VK_LEFT
                break;
            case "presentation.start":
                PressVirtualKey(0x74); // VK_F5
                break;
            case "presentation.end":
                PressVirtualKey(0x1B); // VK_ESCAPE
                break;
            case "presentation.blank":
            case "presentation.blank_black":
                PressVirtualKey(0x42); // 'B'
                break;
            case "pc.lock":
                if (OperatingSystem.IsWindows()) LockWorkStation();
                break;
        }
    }

    private static void PressCombo(ushort modifierVk, ushort keyVk)
    {
        if (!OperatingSystem.IsWindows()) return;
        var inputs = new[]
        {
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = modifierVk } } },
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = keyVk } } },
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = keyVk, dwFlags = KEYEVENTF_KEYUP } } },
            new INPUT { type = INPUT_KEYBOARD, U = new InputUnion { ki = new KEYBDINPUT { wVk = modifierVk, dwFlags = KEYEVENTF_KEYUP } } }
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }

    public static void HandleNamedKey(string keyName)
    {
        switch (keyName.ToUpperInvariant())
        {
            case "ENTER": PressVirtualKey(0x0D); break;
            case "TAB": PressVirtualKey(0x09); break;
            case "ESC": case "ESCAPE": PressVirtualKey(0x1B); break;
            case "BACKSPACE": PressVirtualKey(0x08); break;
            case "SPACE": PressVirtualKey(0x20); break;
            case "UP": PressVirtualKey(0x26); break;
            case "DOWN": PressVirtualKey(0x28); break;
            case "LEFT": PressVirtualKey(0x25); break;
            case "RIGHT": PressVirtualKey(0x27); break;
            case "F5": PressVirtualKey(0x74); break;
            case "F11": PressVirtualKey(0x7A); break;
            case "WIN": PressVirtualKey(0x5B); break; // VK_LWIN
            case "CTRL+C": PressCombo(0x11, 0x43); break;
            case "CTRL+V": PressCombo(0x11, 0x56); break;
            case "CTRL+Z": PressCombo(0x11, 0x5A); break;
            case "ALT+TAB": PressCombo(0x12, 0x09); break;
        }
    }
}

public sealed record BuildExecutionResult(
    int ExitCode,
    string Status,
    string SanitizedLog,
    string? ArtifactName,
    string? ArtifactSha256,
    long? ArtifactSizeBytes
);

/// <summary>
/// Executes strictly allowlisted non-shell developer build tasks inside explicitly authorized folders.
/// </summary>
public static class WindowsBuildExecutor
{
    public static async Task<BuildExecutionResult> RunApprovedTaskAsync(
        ApprovedBuildTaskSpec spec,
        string workingDirectory,
        CancellationToken ct)
    {
        if (!Directory.Exists(workingDirectory))
        {
            return new BuildExecutionResult(-1, "FAILED", $"Authorized directory does not exist: {workingDirectory}", null, null, null);
        }

        if (spec.Executable == "internal.backup")
        {
            var items = FolderSyncPlanner.ScanAuthorizedFolder(workingDirectory, maxFiles: 500);
            var summary = BuildLogRedactor.Sanitize($"Verified {items.Count} clean workspace files (excluded node_modules, build/, and secrets).");
            return new BuildExecutionResult(0, "SUCCEEDED", summary, null, null, null);
        }

        var exePath = spec.Executable == "gradlew.bat"
            ? Path.Combine(workingDirectory, "gradlew.bat")
            : spec.Executable;

        var psi = new ProcessStartInfo
        {
            FileName = exePath,
            WorkingDirectory = workingDirectory,
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        foreach (var arg in spec.Arguments) psi.ArgumentList.Add(arg);

        var output = new StringBuilder();
        try
        {
            using var proc = Process.Start(psi);
            if (proc == null)
                return new BuildExecutionResult(-1, "FAILED", $"Failed to start {spec.Executable}", null, null, null);

            var stdoutTask = proc.StandardOutput.ReadToEndAsync(ct);
            var stderrTask = proc.StandardError.ReadToEndAsync(ct);
            await proc.WaitForExitAsync(ct);

            output.AppendLine(await stdoutTask);
            var err = await stderrTask;
            if (!string.IsNullOrWhiteSpace(err)) output.AppendLine(err);

            string? artifactName = null;
            string? artifactSha = null;
            long? artifactSize = null;
            if (proc.ExitCode == 0 && spec.ProducesApk)
            {
                var apk = Path.Combine(workingDirectory, "app", "build", "outputs", "apk", "debug", "app-debug.apk");
                if (File.Exists(apk))
                {
                    artifactName = Path.GetFileName(apk);
                    artifactSize = new FileInfo(apk).Length;
                    using var fs = File.OpenRead(apk);
                    artifactSha = Convert.ToHexString(SHA256.HashData(fs)).ToLowerInvariant();
                }
            }

            return new BuildExecutionResult(
                ExitCode: proc.ExitCode,
                Status: proc.ExitCode == 0 ? "SUCCEEDED" : "FAILED",
                SanitizedLog: BuildLogRedactor.Sanitize(output.ToString()),
                ArtifactName: artifactName,
                ArtifactSha256: artifactSha,
                ArtifactSizeBytes: artifactSize
            );
        }
        catch (Exception ex)
        {
            return new BuildExecutionResult(-1, "FAILED", BuildLogRedactor.Sanitize($"Task error: {ex.Message}"), null, null, null);
        }
    }
}
