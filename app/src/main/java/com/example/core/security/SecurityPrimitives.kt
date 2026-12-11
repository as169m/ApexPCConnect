package com.example.core.security

import java.io.File

enum class DevicePlatform(val label: String) {
    ANDROID("Android"),
    WINDOWS("Windows"),
    LINUX("Linux"),
    TABLET("Android Tablet"),
    UNKNOWN("Unknown");

    companion object {
        fun fromString(raw: String): DevicePlatform =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.label.equals(raw, ignoreCase = true) }
                ?: UNKNOWN
    }
}

enum class DeviceCategory(val label: String) {
    PERSONAL_PHONE("Personal Phone"),
    DEVELOPMENT_PC("Development PC"),
    LAPTOP("Laptop"),
    OFFICE_PC("Office Computer"),
    HOME_PC("Home Computer"),
    TABLET("Tablet"),
    TEST_DEVICE("Test Device");

    companion object {
        fun fromString(raw: String): DeviceCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEVELOPMENT_PC
    }
}

enum class ConnectionState(val label: String) {
    UNDISCOVERED("Undiscovered"),
    DISCOVERED("Discovered (Untrusted)"),
    PAIRING_REQUIRED("Pairing Required"),
    PAIRING("Verifying Identity"),
    TRUSTED("Trusted (Offline)"),
    CONNECTING("Connecting"),
    AUTHENTICATING("Authenticating TLS"),
    CONNECTED("Connected & Encrypted"),
    RECONNECTING("Reconnecting"),
    DISCONNECTED("Disconnected"),
    REVOKED("Trust Revoked")
}

enum class TrustStatus(val label: String) {
    TRUSTED("Trusted"),
    REVOKED("Revoked"),
    BLOCKED("Blocked")
}

enum class CapabilityRisk(val label: String) {
    LOW("Standard"),
    MEDIUM("Elevated"),
    HIGH("Sensitive"),
    CRITICAL("Critical Control")
}

enum class ApexCapability(
    val id: String,
    val displayName: String,
    val category: String,
    val description: String,
    val defaultGrantedOnPair: Boolean,
    val risk: CapabilityRisk
) {
    DEVICE_INFO_READ(
        "device.info.read",
        "Device Information",
        "Core",
        "Read device name, platform, and protocol version",
        true,
        CapabilityRisk.LOW
    ),
    DEVICE_BATTERY_READ(
        "device.battery.read",
        "Battery & Health",
        "Core",
        "Share battery level, charging state, and storage summary",
        true,
        CapabilityRisk.LOW
    ),
    DEVICE_FIND(
        "device.find",
        "Find Device Alert",
        "Core",
        "Trigger audible ring, vibration, or alert notification",
        false,
        CapabilityRisk.LOW
    ),
    FILE_SEND(
        "file.send",
        "Send Files",
        "Transfers",
        "Send single files, batches, or folders to paired PC",
        false,
        CapabilityRisk.MEDIUM
    ),
    FILE_RECEIVE(
        "file.receive",
        "Receive Files",
        "Transfers",
        "Receive integrity-verified files into user-approved folder",
        false,
        CapabilityRisk.MEDIUM
    ),
    FOLDER_SYNC(
        "folder.sync",
        "Folder Synchronization",
        "Transfers",
        "Synchronize approved folders with safe deletion policies",
        false,
        CapabilityRisk.HIGH
    ),
    CLIPBOARD_READ(
        "clipboard.read",
        "Read Clipboard",
        "Communication",
        "Receive clipboard text or links from paired device",
        false,
        CapabilityRisk.HIGH
    ),
    CLIPBOARD_WRITE(
        "clipboard.write",
        "Send Clipboard",
        "Communication",
        "Push explicit clipboard items with secret redaction",
        false,
        CapabilityRisk.MEDIUM
    ),
    NOTIFICATION_MIRROR(
        "notification.mirror",
        "Notification Mirroring",
        "Communication",
        "Mirror allowlisted notifications (excludes OTPs & banking)",
        false,
        CapabilityRisk.HIGH
    ),
    NOTIFICATION_DISMISS(
        "notification.dismiss",
        "Dismiss Notifications",
        "Communication",
        "Dismiss mirrored notifications remotely",
        false,
        CapabilityRisk.MEDIUM
    ),
    MEDIA_CONTROL(
        "media.control",
        "Remote Media Control",
        "Remote",
        "Play, pause, skip tracks, and adjust volume on PC",
        false,
        CapabilityRisk.LOW
    ),
    REMOTE_INPUT(
        "remote.input",
        "Remote Mouse & Keyboard",
        "Remote",
        "Explicitly authorized pointer and keyboard input session",
        false,
        CapabilityRisk.CRITICAL
    ),
    PRESENTATION_CONTROL(
        "presentation.control",
        "Presentation Controller",
        "Remote",
        "Control slide decks, blank screen, and presenter timer",
        false,
        CapabilityRisk.MEDIUM
    ),
    SYSTEM_METRICS_READ(
        "system.metrics.read",
        "PC System Metrics",
        "Monitoring",
        "Read live CPU, RAM, disk, and network metrics from Windows",
        false,
        CapabilityRisk.LOW
    ),
    SYSTEM_PROCESSES_READ(
        "system.processes.read",
        "Process Monitor (Read-Only)",
        "Monitoring",
        "Inspect running processes and dev services without termination",
        false,
        CapabilityRisk.MEDIUM
    ),
    SYSTEM_COMMAND_INVOKE(
        "system.command.invoke",
        "Allowlisted Commands",
        "Developer",
        "Run pre-registered PC commands (never arbitrary shell)",
        false,
        CapabilityRisk.CRITICAL
    ),
    SCREENSHOT_REQUEST(
        "screenshot.request",
        "Approved Screenshots",
        "Remote",
        "Receive user-confirmed screenshots from Windows",
        false,
        CapabilityRisk.HIGH
    ),
    DEVELOPER_WORKSPACE_OPEN(
        "developer.workspace.open",
        "Developer Workspace & Builds",
        "Developer",
        "Open registered project workspaces and inspect build logs",
        false,
        CapabilityRisk.HIGH
    ),
    BACKUP_TRANSFER(
        "backup.transfer",
        "Encrypted Backup Transfer",
        "Transfers",
        "Transfer encrypted portable configuration backups",
        false,
        CapabilityRisk.HIGH
    );

    companion object {
        fun fromId(id: String): ApexCapability? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Prevents path traversal, absolute path injection, NUL bytes, Windows reserved names,
 * and excessive nesting when receiving untrusted file manifests.
 */
object PathSafetyValidator {
    private const val MAX_NESTING_DEPTH = 16
    private val windowsReservedNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )
    private val drivePrefixRegex = Regex("^[a-zA-Z]:.*")

    fun isSafeRelativePath(rawPath: String): Boolean {
        if (rawPath.isBlank()) return false
        if (rawPath.contains('\u0000')) return false
        if (rawPath.startsWith("/") || rawPath.startsWith("\\")) return false
        if (drivePrefixRegex.matches(rawPath)) return false

        val normalized = rawPath.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.size > MAX_NESTING_DEPTH) return false

        for (segment in segments) {
            if (segment.isBlank() || segment == "." || segment == "..") return false
            if (segment.endsWith(".") || segment.endsWith(" ")) return false
            val baseName = segment.substringBefore('.').uppercase()
            if (baseName in windowsReservedNames) return false
            if (segment.any { it in setOf('<', '>', ':', '"', '|', '?', '*') }) return false
        }
        return true
    }

    fun resolveConfinedFile(baseDirectory: File, untrustedRelativePath: String): File? {
        if (!isSafeRelativePath(untrustedRelativePath)) return null
        val canonicalBase = baseDirectory.canonicalFile
        val normalizedRel = untrustedRelativePath.replace('\\', '/')
        val candidate = File(canonicalBase, normalizedRel).canonicalFile
        val basePrefix = canonicalBase.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        return if (candidate.path.startsWith(basePrefix)) candidate else null
    }
}

data class ClipboardInspectionResult(
    val isSensitive: Boolean,
    val reason: String?,
    val contentType: String,
    val truncatedPreview: String
)

/**
 * Advisory sensitive-data detector to prevent OTPs, private keys, API tokens,
 * and passwords from auto-syncing or entering clipboard history.
 */
object ClipboardSecurityGuard {
    const val MAX_CLIPBOARD_BYTES = 65_536 // 64 KiB

    private val privateKeyRegex = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----")
    private val otpContextRegex = Regex("(?i)(otp|verification code|passcode|2fa|security code)[^0-9]{0,24}\\b\\d{4,8}\\b")
    private val pureOtpRegex = Regex("^\\s*\\d{6}\\s*$")
    private val tokenPatterns = listOf(
        Regex("gh[pousr]_[A-Za-z0-9_]{20,}") to "GitHub access token",
        Regex("sk-(live|test|proj)?-?[A-Za-z0-9_-]{20,}") to "API secret key",
        Regex("AKIA[0-9A-Z]{16}") to "Cloud access key ID",
        Regex("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}") to "JWT bearer token",
        Regex("(?i)(password|passwd|secret_key|api_key)\\s*[:=]\\s*\\S{4,}") to "Credential assignment"
    )
    private val urlRegex = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

    fun inspect(content: String): ClipboardInspectionResult {
        val trimmed = content.trim()
        val contentType = when {
            urlRegex.matches(trimmed) -> "URL"
            trimmed.startsWith("{") && trimmed.endsWith("}") -> "JSON"
            trimmed.startsWith("SELECT ", ignoreCase = true) ||
                trimmed.startsWith("INSERT ", ignoreCase = true) -> "SQL"
            trimmed.contains("fun ") || trimmed.contains("class ") || trimmed.contains("const ") -> "Code"
            else -> "Text"
        }

        if (privateKeyRegex.containsMatchIn(content)) {
            return ClipboardInspectionResult(true, "Private cryptographic key detected", contentType, "[Redacted Private Key]")
        }
        if (otpContextRegex.containsMatchIn(content) || pureOtpRegex.matches(content)) {
            return ClipboardInspectionResult(true, "One-time verification code (OTP) detected", contentType, "[Redacted OTP]")
        }
        for ((regex, label) in tokenPatterns) {
            if (regex.containsMatchIn(content)) {
                return ClipboardInspectionResult(true, "$label detected", contentType, "[Redacted Secret]")
            }
        }
        val preview = if (trimmed.length > 140) trimmed.take(140) + "…" else trimmed
        return ClipboardInspectionResult(false, null, contentType, preview)
    }

    fun isSafeHttpUri(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase()
        return (lower.startsWith("https://") || lower.startsWith("http://")) &&
            !lower.contains("\n") && !lower.contains("\r")
    }
}

object DeveloperExclusionFilter {
    val defaultIgnoredDirs = setOf(
        "node_modules", ".gradle", "build", "dist", ".expo", ".venv", "venv", "__pycache__", ".cache", ".git"
    )
    val sensitiveCredentialNames = setOf(
        ".env", "credentials.json", "service-account.json", "local.properties"
    )
    val sensitiveExtensions = setOf("pem", "key", "jks", "keystore", "p12", "pfx")

    fun isSensitiveFile(fileName: String): Boolean {
        val lower = fileName.lowercase()
        if (lower in sensitiveCredentialNames || lower.startsWith(".env.")) return true
        val ext = lower.substringAfterLast('.', "")
        return ext in sensitiveExtensions
    }

    fun shouldExcludeByDefault(relativePath: String): Boolean {
        val parts = relativePath.replace('\\', '/').split('/')
        if (parts.any { it in defaultIgnoredDirs }) return true
        val fileName = parts.lastOrNull() ?: return false
        return isSensitiveFile(fileName)
    }
}

data class AllowlistedCommand(
    val id: String,
    val displayName: String,
    val description: String,
    val requiredCapability: ApexCapability,
    val requiresConfirmation: Boolean,
    val sideEffectClass: String
) {
    companion object {
        val registry: List<AllowlistedCommand> = listOf(
            AllowlistedCommand("pc.status", "PC System Status", "Fetch CPU, memory, disk, and uptime summary", ApexCapability.SYSTEM_METRICS_READ, false, "Read-Only"),
            AllowlistedCommand("pc.storage.summary", "Storage Summary", "Inspect authorized drives and free space warnings", ApexCapability.SYSTEM_METRICS_READ, false, "Read-Only"),
            AllowlistedCommand("pc.media.pause", "Pause Media", "Pause active Windows media transport session", ApexCapability.MEDIA_CONTROL, false, "Media"),
            AllowlistedCommand("pc.presentation.next", "Next Slide", "Advance active presentation slide", ApexCapability.PRESENTATION_CONTROL, false, "Presentation"),
            AllowlistedCommand("pc.presentation.previous", "Previous Slide", "Return to previous presentation slide", ApexCapability.PRESENTATION_CONTROL, false, "Presentation"),
            AllowlistedCommand("pc.open.workspace", "Open Dev Workspace", "Open registered project directory in approved IDE", ApexCapability.DEVELOPER_WORKSPACE_OPEN, true, "Workspace"),
            AllowlistedCommand("pc.lock", "Lock Workstation", "Lock Windows desktop session immediately", ApexCapability.SYSTEM_COMMAND_INVOKE, true, "Session Security")
        )

        fun isAllowlisted(commandId: String): Boolean = registry.any { it.id == commandId }
    }
}
