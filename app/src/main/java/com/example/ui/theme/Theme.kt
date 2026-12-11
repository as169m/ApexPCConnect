package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val ApexShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ApexConnectTheme(
    preset: ApexThemePreset = ApexThemePreset.CYBER_BLUE,
    content: @Composable () -> Unit
) {
    val colorScheme = if (preset.isDark) {
        darkColorScheme(
            primary = preset.primary,
            onPrimary = Color(0xFF04101A),
            primaryContainer = preset.primary.copy(alpha = 0.16f),
            onPrimaryContainer = preset.primary,
            secondary = preset.secondary,
            onSecondary = Color(0xFFF8FAFC),
            secondaryContainer = preset.secondary.copy(alpha = 0.18f),
            onSecondaryContainer = Color(0xFFE9D5FF),
            tertiary = ApexConnected,
            onTertiary = Color(0xFF052E16),
            background = preset.background,
            onBackground = preset.onBackground,
            surface = preset.surface,
            onSurface = preset.onBackground,
            surfaceVariant = preset.surfaceVariant,
            onSurfaceVariant = preset.onSurfaceVariant,
            surfaceContainerLowest = preset.background,
            surfaceContainerLow = preset.surface,
            surfaceContainer = preset.surface,
            surfaceContainerHigh = preset.surfaceVariant,
            surfaceContainerHighest = preset.surfaceVariant,
            outline = preset.outline,
            outlineVariant = preset.outline.copy(alpha = 0.6f),
            error = ApexDisconnected,
            onError = Color(0xFFFFFFFF),
            errorContainer = ApexDisconnected.copy(alpha = 0.16f),
            onErrorContainer = Color(0xFFFCA5A5)
        )
    } else {
        lightColorScheme(
            primary = preset.primary,
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = preset.primary.copy(alpha = 0.12f),
            onPrimaryContainer = preset.primary,
            secondary = preset.secondary,
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = preset.secondary.copy(alpha = 0.12f),
            onSecondaryContainer = preset.secondary,
            tertiary = Color(0xFF15803D),
            onTertiary = Color(0xFFFFFFFF),
            background = preset.background,
            onBackground = preset.onBackground,
            surface = preset.surface,
            onSurface = preset.onBackground,
            surfaceVariant = preset.surfaceVariant,
            onSurfaceVariant = preset.onSurfaceVariant,
            outline = preset.outline,
            outlineVariant = preset.outline.copy(alpha = 0.6f),
            error = Color(0xFFDC2626),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFEE2E2),
            onErrorContainer = Color(0xFF991B1B)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ApexTypography,
        shapes = ApexShapes,
        content = content
    )
}
