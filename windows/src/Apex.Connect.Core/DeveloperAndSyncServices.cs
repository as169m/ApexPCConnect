using System.Security.Cryptography;
using System.Text.RegularExpressions;
using Apex.Connect.Protocol;

namespace Apex.Connect.Core;

/// <summary>
/// Redacts private keys, bearer tokens, API keys, passwords, and JWTs from build logs
/// before persisting or transmitting them back to Android.
/// Mirrors Android Kotlin com.example.engine.developer.BuildLogRedactor.
/// </summary>
public static class BuildLogRedactor
{
    public const int MaxLogChars = 65_536;

    private static readonly (Regex Pattern, string Replacement)[] RedactionRules =
    {
        (new Regex(@"-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----", RegexOptions.Compiled), "[REDACTED_PRIVATE_KEY]"),
        (new Regex(@"(?i)(Authorization\s*:\s*Bearer\s+)[A-Za-z0-9._~+/=-]+", RegexOptions.Compiled), "$1[REDACTED_TOKEN]"),
        (new Regex(@"(?i)\b([A-Z0-9_]*(?:API_KEY|SECRET|PASSWORD|PASSWD|TOKEN|PRIVATE_KEY)[A-Z0-9_]*)\s*([:=])\s*([^\s""']+|""[^""]*""|'[^']*')", RegexOptions.Compiled), "$1$2[REDACTED]"),
        (new Regex(@"\bgh[pousr]_[A-Za-z0-9_]{20,}\b", RegexOptions.Compiled), "[REDACTED_GITHUB_TOKEN]"),
        (new Regex(@"\bsk-(?:live|test|proj)?-?[A-Za-z0-9_-]{20,}\b", RegexOptions.Compiled), "[REDACTED_API_KEY]"),
        (new Regex(@"\bAKIA[0-9A-Z]{16}\b", RegexOptions.Compiled), "[REDACTED_AWS_KEY]"),
        (new Regex(@"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b", RegexOptions.Compiled), "[REDACTED_JWT]")
    };

    public static string Sanitize(string rawLog)
    {
        if (string.IsNullOrEmpty(rawLog)) return string.Empty;
        var sanitized = rawLog;
        foreach (var (pattern, replacement) in RedactionRules)
        {
            sanitized = pattern.Replace(sanitized, replacement);
        }
        return sanitized.Length > MaxLogChars
            ? "…[truncated older output]\n" + sanitized[^MaxLogChars..]
            : sanitized;
    }
}

public sealed record ApprovedBuildTaskSpec(
    string TaskId,
    string DisplayName,
    string Executable,
    string[] Arguments,
    bool ProducesApk = false,
    bool RequiresExtraConfirmation = false
);

/// <summary>
/// Strict allowlisted non-shell build task registry.
/// Never invokes cmd.exe, powershell.exe, or arbitrary user-supplied shell commands.
/// </summary>
public static class ApprovedBuildTaskRegistry
{
    private static readonly Dictionary<string, ApprovedBuildTaskSpec> Tasks = new(StringComparer.Ordinal)
    {
        ["gradle.assembleDebug"] = new("gradle.assembleDebug", "Gradle Debug APK", "gradlew.bat", new[] { "assembleDebug" }, ProducesApk: true),
        ["gradle.testDebugUnitTest"] = new("gradle.testDebugUnitTest", "Gradle Unit Tests", "gradlew.bat", new[] { "testDebugUnitTest" }),
        ["npm.build"] = new("npm.build", "React / Node Build", "npm.cmd", new[] { "run", "build" }),
        ["npm.lint"] = new("npm.lint", "JS / TypeScript Lint", "npm.cmd", new[] { "run", "lint" }),
        ["php.lint"] = new("php.lint", "PHP Syntax Validation", "php.exe", new[] { "-l" }),
        ["pytest.unit"] = new("pytest.unit", "Python Unit Tests", "pytest.exe", new[] { "-q" }),
        ["project.backup"] = new("project.backup", "Approved Workspace Backup", "internal.backup", Array.Empty<string>(), RequiresExtraConfirmation: true)
    };

    public static bool TryGetApprovedTask(string taskId, out ApprovedBuildTaskSpec? spec)
        => Tasks.TryGetValue(taskId, out spec);

    public static bool IsApprovedTask(string taskId) => Tasks.ContainsKey(taskId);
}

public enum SyncDirection
{
    PhoneToPc,
    PcToPhone,
    Bidirectional,
    BackupOnly
}

public enum DeletionPolicy
{
    NeverPropagate,
    AskBeforeDelete,
    MoveToRecovery,
    ApprovedMirror
}

public sealed record FileInventoryItem(
    string RelativePath,
    long SizeBytes,
    long ModifiedAtMs,
    string Sha256
);

public enum SyncActionKind
{
    Upload,
    Download,
    SkipIdentical,
    Conflict,
    DeleteProtected,
    MoveToRecovery,
    DeleteApprovedMirror,
    Excluded
}

public sealed record SyncPlanEntry(
    SyncActionKind Kind,
    string RelativePath,
    string? Detail = null
);

public sealed record SyncDryRunPlan(
    IReadOnlyList<SyncPlanEntry> Actions,
    IReadOnlyList<string> RejectedUnsafePaths
);

/// <summary>
/// Cross-platform C# mirror of Android FolderSyncEngine.
/// Uses SHA-256 content hashes + baseline hashes and defaults to NeverPropagate for deletions.
/// </summary>
public static class FolderSyncPlanner
{
    private static readonly HashSet<string> DefaultIgnoredDirs = new(StringComparer.OrdinalIgnoreCase)
    {
        "node_modules", ".git", ".gradle", "build", "dist", "out",
        "__pycache__", ".venv", "venv", "vendor", ".idea", ".vscode", ".next", "target"
    };

    private static readonly string[] SensitiveSuffixes = { ".key", ".pem", ".p12", ".jks", ".keystore", ".pfx" };
    private static readonly HashSet<string> SensitiveNames = new(StringComparer.OrdinalIgnoreCase)
    {
        ".env", ".env.local", ".env.production", "local.properties", "secrets.json", "id_rsa", "id_ed25519"
    };

    public static SyncDryRunPlan ComputePlan(
        SyncDirection direction,
        DeletionPolicy deletionPolicy,
        IReadOnlyDictionary<string, FileInventoryItem> phoneInventory,
        IReadOnlyDictionary<string, FileInventoryItem> pcInventory,
        IReadOnlyDictionary<string, string>? lastBaselineHashes = null,
        bool excludeDevArtifacts = true,
        bool excludeSensitiveFiles = true)
    {
        var actions = new List<SyncPlanEntry>();
        var unsafePaths = new List<string>();
        var baseline = lastBaselineHashes ?? new Dictionary<string, string>();

        var allPaths = new SortedSet<string>(phoneInventory.Keys, StringComparer.Ordinal);
        foreach (var k in pcInventory.Keys) allPaths.Add(k);

        foreach (var rawPath in allPaths)
        {
            if (!PathSafetyValidator.IsSafeRelativePath(rawPath))
            {
                unsafePaths.Add(rawPath);
                continue;
            }

            var exclusion = CheckExclusion(rawPath, excludeDevArtifacts, excludeSensitiveFiles);
            if (exclusion != null)
            {
                actions.Add(new SyncPlanEntry(SyncActionKind.Excluded, rawPath, exclusion));
                continue;
            }

            phoneInventory.TryGetValue(rawPath, out var phoneItem);
            pcInventory.TryGetValue(rawPath, out var pcItem);
            baseline.TryGetValue(rawPath, out var baseHash);

            if (phoneItem != null && pcItem != null)
            {
                if (string.Equals(phoneItem.Sha256, pcItem.Sha256, StringComparison.OrdinalIgnoreCase))
                {
                    actions.Add(new SyncPlanEntry(SyncActionKind.SkipIdentical, rawPath));
                }
                else
                {
                    bool phoneChanged = baseHash == null || !string.Equals(phoneItem.Sha256, baseHash, StringComparison.OrdinalIgnoreCase);
                    bool pcChanged = baseHash == null || !string.Equals(pcItem.Sha256, baseHash, StringComparison.OrdinalIgnoreCase);

                    switch (direction)
                    {
                        case SyncDirection.PhoneToPc:
                        case SyncDirection.BackupOnly:
                            actions.Add(pcChanged && baseHash != null
                                ? new SyncPlanEntry(SyncActionKind.Conflict, rawPath, "PC copy diverged from last sync baseline")
                                : new SyncPlanEntry(SyncActionKind.Upload, rawPath));
                            break;
                        case SyncDirection.PcToPhone:
                            actions.Add(phoneChanged && baseHash != null
                                ? new SyncPlanEntry(SyncActionKind.Conflict, rawPath, "Phone copy diverged from last sync baseline")
                                : new SyncPlanEntry(SyncActionKind.Download, rawPath));
                            break;
                        case SyncDirection.Bidirectional:
                            if (phoneChanged && !pcChanged)
                                actions.Add(new SyncPlanEntry(SyncActionKind.Upload, rawPath));
                            else if (pcChanged && !phoneChanged)
                                actions.Add(new SyncPlanEntry(SyncActionKind.Download, rawPath));
                            else
                                actions.Add(new SyncPlanEntry(SyncActionKind.Conflict, rawPath, "Both Android and Windows copies differ (SHA-256 mismatch)"));
                            break;
                    }
                }
            }
            else if (phoneItem != null)
            {
                bool wasDeletedOnPc = baseHash != null && string.Equals(phoneItem.Sha256, baseHash, StringComparison.OrdinalIgnoreCase);
                if (wasDeletedOnPc && direction != SyncDirection.BackupOnly && direction != SyncDirection.PhoneToPc)
                    actions.Add(HandleDeletion(rawPath, "PHONE", deletionPolicy));
                else if (direction != SyncDirection.PcToPhone)
                    actions.Add(new SyncPlanEntry(SyncActionKind.Upload, rawPath));
                else
                    actions.Add(HandleDeletion(rawPath, "PHONE", deletionPolicy));
            }
            else if (pcItem != null)
            {
                bool wasDeletedOnPhone = baseHash != null && string.Equals(pcItem.Sha256, baseHash, StringComparison.OrdinalIgnoreCase);
                if (wasDeletedOnPhone && direction != SyncDirection.BackupOnly && direction != SyncDirection.PcToPhone)
                    actions.Add(HandleDeletion(rawPath, "PC", deletionPolicy));
                else if (direction == SyncDirection.PcToPhone || direction == SyncDirection.Bidirectional)
                    actions.Add(new SyncPlanEntry(SyncActionKind.Download, rawPath));
                else if (direction == SyncDirection.PhoneToPc)
                    actions.Add(HandleDeletion(rawPath, "PC", deletionPolicy));
                else
                    actions.Add(new SyncPlanEntry(SyncActionKind.SkipIdentical, rawPath));
            }
        }

        return new SyncDryRunPlan(actions, unsafePaths);
    }

    /// <summary>
    /// Scans an explicitly authorized local Windows directory with bounded depth,
    /// path confinement, and streaming SHA-256 hashing.
    /// </summary>
    public static Dictionary<string, FileInventoryItem> ScanAuthorizedFolder(string rootDirectory, int maxFiles = 250)
    {
        var inventory = new Dictionary<string, FileInventoryItem>(StringComparer.Ordinal);
        if (string.IsNullOrWhiteSpace(rootDirectory) || !Directory.Exists(rootDirectory)) return inventory;

        var fullRoot = Path.GetFullPath(rootDirectory).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
        var confinedPrefix = fullRoot + Path.DirectorySeparatorChar;
        foreach (var filePath in Directory.EnumerateFiles(fullRoot, "*", SearchOption.AllDirectories))
        {
            if (inventory.Count >= maxFiles) break;
            var fullFile = Path.GetFullPath(filePath);
            if (!fullFile.StartsWith(confinedPrefix, StringComparison.OrdinalIgnoreCase)) continue;

            var rel = Path.GetRelativePath(fullRoot, fullFile).Replace('\\', '/');
            if (!PathSafetyValidator.IsSafeRelativePath(rel)) continue;
            if (CheckExclusion(rel, excludeDevArtifacts: true, excludeSensitiveFiles: true) != null) continue;

            var info = new FileInfo(fullFile);
            using var stream = File.OpenRead(fullFile);
            var hash = Convert.ToHexString(SHA256.HashData(stream)).ToLowerInvariant();
            inventory[rel] = new FileInventoryItem(
                rel,
                info.Length,
                new DateTimeOffset(info.LastWriteTimeUtc).ToUnixTimeMilliseconds(),
                hash);
        }
        return inventory;
    }

    private static SyncPlanEntry HandleDeletion(string path, string side, DeletionPolicy policy) => policy switch
    {
        DeletionPolicy.NeverPropagate or DeletionPolicy.AskBeforeDelete =>
            new SyncPlanEntry(SyncActionKind.DeleteProtected, path, $"{side}:{policy}"),
        DeletionPolicy.MoveToRecovery =>
            new SyncPlanEntry(SyncActionKind.MoveToRecovery, path, side),
        DeletionPolicy.ApprovedMirror =>
            new SyncPlanEntry(SyncActionKind.DeleteApprovedMirror, path, side),
        _ => new SyncPlanEntry(SyncActionKind.DeleteProtected, path, side)
    };

    private static string? CheckExclusion(string relativePath, bool excludeDevArtifacts, bool excludeSensitiveFiles)
    {
        var segments = relativePath.Replace('\\', '/').Split('/');
        var fileName = segments.LastOrDefault() ?? string.Empty;
        if (excludeSensitiveFiles &&
            (SensitiveNames.Contains(fileName) ||
             fileName.StartsWith(".env.", StringComparison.OrdinalIgnoreCase) ||
             SensitiveSuffixes.Any(s => fileName.EndsWith(s, StringComparison.OrdinalIgnoreCase))))
        {
            return $"Excluded sensitive credential file ({fileName})";
        }
        if (excludeDevArtifacts && segments.Any(DefaultIgnoredDirs.Contains))
        {
            return "Excluded generated dev directory";
        }
        return null;
    }
}
