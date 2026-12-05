package com.example.justfan.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
fun JustFanTheme(
    themeVariant: String = "cyan",
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val targetPrimary = AVAILABLE_THEMES.find { it.id.equals(themeVariant, ignoreCase = true) }?.color ?: ThemeCyan

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = targetPrimary,
            onPrimary = Color.Black,
            primaryContainer = targetPrimary.copy(alpha = 0.2f),
            onPrimaryContainer = targetPrimary,
            secondary = GoldAccent,
            onSecondary = Color.Black,
            tertiary = Color(0xFF20D9D2),
            onTertiary = Color.Black,
            background = Color(0xFF0A0B10),
            onBackground = Color(0xFFF5F5F7),
            surface = Color(0xFF111217),
            onSurface = Color(0xFFF5F5F7),
            surfaceVariant = Color(0xFF1B1E28),
            onSurfaceVariant = Color(0xFFA8ACBB),
            outline = Color(0xFF3A3E4B),
            outlineVariant = Color(0xFF292C37)
        )
    } else {
        lightColorScheme(
            primary = targetPrimary,
            onPrimary = Color.White,
            primaryContainer = targetPrimary.copy(alpha = 0.15f),
            onPrimaryContainer = Color(0xFF00363D),
            secondary = GoldAccent,
            onSecondary = Color.Black,
            background = Color(0xFFF7F8FA),
            onBackground = Color(0xFF191C20),
            surface = Color.White,
            onSurface = Color(0xFF191C20),
            surfaceVariant = Color(0xFFE8EAF0),
            onSurfaceVariant = Color(0xFF434752)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
