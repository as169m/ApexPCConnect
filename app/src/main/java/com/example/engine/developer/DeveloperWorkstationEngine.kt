package com.example.engine.developer

import java.net.URI

enum class DevProjectType(val label: String, val defaultIde: String, val defaultPort: Int) {
    ANDROID_STUDIO("Android Studio", "Android Studio", 8080),
    REACT_NATIVE("React Native / Expo", "VS Code", 8081),
    REACT_WEB("React / Vite Web", "VS Code", 5173),
    NODE_JS("Node.js API", "VS Code", 3000),
    PHP_API("PHP / MySQL API", "VS Code", 8000),
    PYTHON("Python / Flask", "VS Code", 5000);

    companion object {
        fun fromString(raw: String): DevProjectType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ANDROID_STUDIO
    }
}

data class ApprovedBuildTask(
    val id: String,
    val displayName: String,
    val description: String,
    val applicableTypes: Set<DevProjectType>,
    val producesApk: Boolean = false,
    val requiresExtraConfirmation: Boolean = false
) {
    companion object {
        val catalog: List<ApprovedBuildTask> = listOf(
            ApprovedBuildTask(
                id = "gradle.assembleDebug",
                displayName = "Gradle Debug APK",
                description = "Builds debug APK and prepares SHA-256 verified transfer",
                applicableTypes = setOf(DevProjectType.ANDROID_STUDIO, DevProjectType.REACT_NATIVE),
                producesApk = true
            ),
            ApprovedBuildTask(
                id = "gradle.testDebugUnitTest",
                displayName = "Gradle Unit Tests",
                description = "Runs JVM & Robolectric unit tests on workstation",
                applicableTypes = setOf(DevProjectType.ANDROID_STUDIO)
            ),
            ApprovedBuildTask(
                id = "npm.build",
                displayName = "React / Node Build",
                description = "Runs approved package.json build script",
                applicableTypes = setOf(DevProjectType.REACT_WEB, DevProjectType.REACT_NATIVE, DevProjectType.NODE_JS)
            ),
            ApprovedBuildTask(
                id = "npm.lint",
                displayName = "JS / TypeScript Lint",
                description = "Validates syntax and TypeScript types",
                applicableTypes = setOf(DevProjectType.REACT_WEB, DevProjectType.REACT_NATIVE, DevProjectType.NODE_JS)
            ),
            ApprovedBuildTask(
                id = "php.lint",
                displayName = "PHP Syntax Validation",
                description = "Runs non-executing syntax check across project PHP files",
                applicableTypes = setOf(DevProjectType.PHP_API)
            ),
            ApprovedBuildTask(
                id = "pytest.unit",
                displayName = "Python Unit Tests",
                description = "Executes pytest suite in workspace virtual environment",
                applicableTypes = setOf(DevProjectType.PYTHON)
            ),
            ApprovedBuildTask(
                id = "project.backup",
                displayName = "Approved Workspace Backup",
                description = "Creates clean archive excluding node_modules, build/, and secrets",
                applicableTypes = DevProjectType.entries.toSet(),
                requiresExtraConfirmation = true
            )
        )

        fun isApprovedTask(taskId: String): Boolean = catalog.any { it.id == taskId }

        fun tasksFor(projectType: DevProjectType): List<ApprovedBuildTask> =
            catalog.filter { projectType in it.applicableTypes }
    }
}

/**
 * Redacts credentials, tokens, private keys, and sensitive environment variables
 * from development build logs before storing or displaying them.
 */
object BuildLogRedactor {
    const val MAX_LOG_CHARS = 65_536

    private val redactionRules: List<Pair<Regex, String>> = listOf(
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----") to "[REDACTED_PRIVATE_KEY]",
        Regex("(?i)(Authorization\\s*:\\s*Bearer\\s+)[A-Za-z0-9._~+/=-]+") to "$1[REDACTED_TOKEN]",
        Regex("(?i)\\b([A-Z0-9_]*(?:API_KEY|SECRET|PASSWORD|PASSWD|TOKEN|PRIVATE_KEY)[A-Z0-9_]*)\\s*([:=])\\s*([^\\s\"']+|\"[^\"]*\"|'[^']*')") to "$1$2[REDACTED]",
        Regex("\\bgh[pousr]_[A-Za-z0-9_]{20,}\\b") to "[REDACTED_GITHUB_TOKEN]",
        Regex("\\bsk-(?:live|test|proj)?-?[A-Za-z0-9_-]{20,}\\b") to "[REDACTED_API_KEY]",
        Regex("\\bAKIA[0-9A-Z]{16}\\b") to "[REDACTED_AWS_KEY]",
        Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b") to "[REDACTED_JWT]"
    )

    fun sanitize(rawLog: String): String {
        var sanitized = rawLog
        for ((pattern, replacement) in redactionRules) {
            sanitized = pattern.replace(sanitized, replacement)
        }
        return if (sanitized.length > MAX_LOG_CHARS) {
            "…[truncated older output]\n" + sanitized.takeLast(MAX_LOG_CHARS)
        } else {
            sanitized
        }
    }
}

data class DevUrlRewriteResult(
    val originalUrl: String,
    val lanUrl: String,
    val targetHost: String,
    val targetPort: Int,
    val wasRewritten: Boolean
)

/**
 * Rewrites user-selected localhost dev URLs (e.g. http://localhost:3000) to the
 * Windows workstation's LAN IPv4 address while validating URI schemes strictly.
 * Does NOT alter server binding or Windows Firewall rules automatically.
 */
object DevUrlLanHelper {
    private val ipv4Regex = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")

    fun rewriteLocalhostToLan(rawUrl: String, pcLanIp: String): Result<DevUrlRewriteResult> {
        val trimmedUrl = rawUrl.trim()
        val trimmedIp = pcLanIp.trim()
        if (!ipv4Regex.matches(trimmedIp)) {
            return Result.failure(IllegalArgumentException("Enter a valid Windows PC LAN IPv4 address (e.g. 192.168.1.42)"))
        }

        val uri = runCatching { URI(trimmedUrl) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Malformed URL syntax"))
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(SecurityException("Only http:// and https:// development URLs are permitted"))
        }

        val host = uri.host?.lowercase()
            ?: return Result.failure(IllegalArgumentException("URL must include a hostname"))
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80

        val isLoopbackHost = host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0"
        val effectiveHost = if (isLoopbackHost) trimmedIp else host
        val rebuilt = URI(
            scheme,
            null,
            effectiveHost,
            if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) -1 else port,
            uri.rawPath?.ifEmpty { null },
            uri.rawQuery,
            uri.rawFragment
        ).toString()

        return Result.success(
            DevUrlRewriteResult(
                originalUrl = trimmedUrl,
                lanUrl = rebuilt,
                targetHost = effectiveHost,
                targetPort = port,
                wasRewritten = isLoopbackHost
            )
        )
    }
}
