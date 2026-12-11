package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Apex Connect Design System Tokens
val ApexBg = Color(0xFF080C14)
val ApexSurface = Color(0xFF0F172A)
val ApexElevated = Color(0xFF111827)
val ApexSecondarySurface = Color(0xFF1E293B)
val ApexCyan = Color(0xFF00D9FF)
val ApexViolet = Color(0xFF7C3AED)
val ApexConnected = Color(0xFF22C55E)
val ApexWarning = Color(0xFFF59E0B)
val ApexDisconnected = Color(0xFFEF4444)
val ApexTextPrimary = Color(0xFFF8FAFC)
val ApexTextSecondary = Color(0xFF94A3B8)
val ApexBorder = Color(0xFF243244)

// Theme Presets
enum class ApexThemePreset(
    val id: String,
    val displayName: String,
    val description: String,
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val outline: Color
) {
    CYBER_BLUE(
        id = "cyber_blue",
        displayName = "Apex Cyber Blue",
        description = "Signature deep navy with electric cyan & violet accents",
        isDark = true,
        background = ApexBg,
        surface = ApexSurface,
        surfaceVariant = ApexSecondarySurface,
        primary = ApexCyan,
        secondary = ApexViolet,
        onBackground = ApexTextPrimary,
        onSurfaceVariant = ApexTextSecondary,
        outline = ApexBorder
    ),
    MIDNIGHT_AMOLED(
        id = "midnight_amoled",
        displayName = "Midnight AMOLED",
        description = "True black OLED canvas for maximum contrast",
        isDark = true,
        background = Color(0xFF000000),
        surface = Color(0xFF0A0F1A),
        surfaceVariant = Color(0xFF141C2B),
        primary = Color(0xFF00D9FF),
        secondary = Color(0xFF8B5CF6),
        onBackground = Color(0xFFF8FAFC),
        onSurfaceVariant = Color(0xFF94A3B8),
        outline = Color(0xFF1E293B)
    ),
    MATRIX_GREEN(
        id = "matrix_green",
        displayName = "Matrix Green",
        description = "Terminal emerald glow on obsidian slate",
        isDark = true,
        background = Color(0xFF040B07),
        surface = Color(0xFF0A1610),
        surfaceVariant = Color(0xFF12261C),
        primary = Color(0xFF22C55E),
        secondary = Color(0xFF10B981),
        onBackground = Color(0xFFECFDF5),
        onSurfaceVariant = Color(0xFF86EFAC),
        outline = Color(0xFF1B3A2A)
    ),
    VSCODE_DARK(
        id = "vscode_dark",
        displayName = "VS Code Dark",
        description = "Developer IDE dark palette with crisp blue highlights",
        isDark = true,
        background = Color(0xFF1E1E1E),
        surface = Color(0xFF252526),
        surfaceVariant = Color(0xFF2D2D30),
        primary = Color(0xFF3794FF),
        secondary = Color(0xFFC586C0),
        onBackground = Color(0xFFD4D4D4),
        onSurfaceVariant = Color(0xFF9CDCFE),
        outline = Color(0xFF3E3E42)
    ),
    DRACULA(
        id = "dracula",
        displayName = "Dracula",
        description = "Rich indigo canvas with violet and pink highlights",
        isDark = true,
        background = Color(0xFF282A36),
        surface = Color(0xFF303341),
        surfaceVariant = Color(0xFF44475A),
        primary = Color(0xFF8BE9FD),
        secondary = Color(0xFFBD93F9),
        onBackground = Color(0xFFF8F8F2),
        onSurfaceVariant = Color(0xFFBDC2D6),
        outline = Color(0xFF565A70)
    ),
    NORD(
        id = "nord",
        displayName = "Nord",
        description = "Arctic frost blues on cool polar night",
        isDark = true,
        background = Color(0xFF2E3440),
        surface = Color(0xFF3B4252),
        surfaceVariant = Color(0xFF434C5E),
        primary = Color(0xFF88C0D0),
        secondary = Color(0xFF81A1C1),
        onBackground = Color(0xFFECEFF4),
        onSurfaceVariant = Color(0xFFD8DEE9),
        outline = Color(0xFF4C566A)
    ),
    TOKYO_NIGHT(
        id = "tokyo_night",
        displayName = "Tokyo Night",
        description = "Neon skyline blues and twilight purples",
        isDark = true,
        background = Color(0xFF1A1B26),
        surface = Color(0xFF24283B),
        surfaceVariant = Color(0xFF2F354D),
        primary = Color(0xFF7AA2F7),
        secondary = Color(0xFFBB9AF7),
        onBackground = Color(0xFFC0CAF5),
        onSurfaceVariant = Color(0xFF9AA5CE),
        outline = Color(0xFF414868)
    ),
    MINIMAL_WHITE(
        id = "minimal_white",
        displayName = "Minimal White",
        description = "Clean daylight workspace with high-contrast slate",
        isDark = false,
        background = Color(0xFFF8FAFC),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFE2E8F0),
        primary = Color(0xFF0284C7),
        secondary = Color(0xFF6D28D9),
        onBackground = Color(0xFF0F172A),
        onSurfaceVariant = Color(0xFF475569),
        outline = Color(0xFFCBD5E1)
    );

    companion object {
        fun fromId(id: String?): ApexThemePreset =
            entries.firstOrNull { it.id == id } ?: CYBER_BLUE
    }
}
