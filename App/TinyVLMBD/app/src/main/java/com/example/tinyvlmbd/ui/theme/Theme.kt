package com.example.tinyvlmbd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Brand palette taken from the launcher icon: document blue + lens amber.
private val Light = lightColorScheme(
    primary = Color(0xFF1A5FB4), onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E3FF), onPrimaryContainer = Color(0xFF001B3F),
    secondary = Color(0xFF7A5900), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDF9E), onSecondaryContainer = Color(0xFF261A00),
    tertiary = Color(0xFF006B5E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFF9DF2E1), onTertiaryContainer = Color(0xFF00201B),
    background = Color(0xFFF8F9FF), onBackground = Color(0xFF191C20),
    surface = Color(0xFFF8F9FF), onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC), onSurfaceVariant = Color(0xFF44474F),
    outline = Color(0xFF74777F), outlineVariant = Color(0xFFC4C6D0),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFABC7FF), onPrimary = Color(0xFF002F65),
    primaryContainer = Color(0xFF00458E), onPrimaryContainer = Color(0xFFD7E3FF),
    secondary = Color(0xFFF2BF48), onSecondary = Color(0xFF402D00),
    secondaryContainer = Color(0xFF5C4300), onSecondaryContainer = Color(0xFFFFDF9E),
    tertiary = Color(0xFF81D5C5), onTertiary = Color(0xFF003730),
    tertiaryContainer = Color(0xFF005046), onTertiaryContainer = Color(0xFF9DF2E1),
    background = Color(0xFF111318), onBackground = Color(0xFFE1E2E9),
    surface = Color(0xFF111318), onSurface = Color(0xFFE1E2E9),
    surfaceVariant = Color(0xFF44474F), onSurfaceVariant = Color(0xFFC4C6D0),
    outline = Color(0xFF8E9099), outlineVariant = Color(0xFF44474F),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** Badge colours that stay readable in light and dark mode. */
@Immutable
data class BadgeColors(val okBg: Color, val okFg: Color, val warnBg: Color, val warnFg: Color, val highlight: Color)

val LocalBadgeColors = staticCompositionLocalOf {
    BadgeColors(Color(0xFFDFF3E4), Color(0xFF1B5E20), Color(0xFFFFF1CC), Color(0xFF7A4F00), Color(0x66FFD54F))
}

@Composable
fun TinyVlmTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val badges = if (dark) {
        BadgeColors(Color(0xFF1E3B26), Color(0xFFA5D6A7), Color(0xFF3D2F0A), Color(0xFFFFD580), Color(0x66FFB300))
    } else {
        BadgeColors(Color(0xFFDFF3E4), Color(0xFF1B5E20), Color(0xFFFFF1CC), Color(0xFF7A4F00), Color(0x66FFD54F))
    }
    CompositionLocalProvider(LocalBadgeColors provides badges) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
    }
}
