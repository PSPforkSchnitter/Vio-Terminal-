package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.core.datastore.ThemeMode

data class VioExtendedColors(
    val isDark: Boolean,
    val glassSurface: Color,
    val glassBorder: Color,
    val codeBackground: Color,
    val emerald: Color,
    val amber: Color,
    val rose: Color,
    val cyan: Color
)

val LocalVioColors = staticCompositionLocalOf {
    VioExtendedColors(
        isDark = true,
        glassSurface = ObsidianSurface.copy(alpha = 0.78f),
        glassBorder = ObsidianBorder,
        codeBackground = Color(0xFF0D0F17),
        emerald = VioEmerald,
        amber = VioAmber,
        rose = VioRose,
        cyan = VioCyan
    )
}

private val VioDarkScheme = darkColorScheme(
    primary = VioletPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF281E4D),
    onPrimaryContainer = VioletSoft,
    secondary = VioletBright,
    onSecondary = Color(0xFF140D29),
    secondaryContainer = Color(0xFF1E2235),
    onSecondaryContainer = DarkTextPrimary,
    tertiary = VioCyan,
    background = ObsidianBg,
    onBackground = DarkTextPrimary,
    surface = ObsidianSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    outline = ObsidianBorder,
    error = VioRose
)

private val VioLightScheme = lightColorScheme(
    primary = VioletLightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF3B0764),
    secondary = VioletLightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7E9F5),
    onSecondaryContainer = LightTextPrimary,
    tertiary = Color(0xFF0891B2),
    background = MilkyBg,
    onBackground = LightTextPrimary,
    surface = MilkySurface,
    onSurface = LightTextPrimary,
    surfaceVariant = MilkySurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = MilkyBorder,
    error = Color(0xFFE11D48)
)

private val VioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VioTerminalTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    hasCustomBackground: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (isDark) VioDarkScheme else VioLightScheme
    val extended = if (isDark) {
        VioExtendedColors(
            isDark = true,
            glassSurface = ObsidianSurface.copy(alpha = if (hasCustomBackground) 0.76f else 0.88f),
            glassBorder = ObsidianBorder.copy(alpha = 0.85f),
            codeBackground = Color(0xFF0C0E16).copy(alpha = if (hasCustomBackground) 0.88f else 0.96f),
            emerald = VioEmerald,
            amber = VioAmber,
            rose = VioRose,
            cyan = VioCyan
        )
    } else {
        VioExtendedColors(
            isDark = false,
            glassSurface = MilkySurface.copy(alpha = if (hasCustomBackground) 0.82f else 0.94f),
            glassBorder = MilkyBorder,
            codeBackground = Color(0xFFF1F3FA).copy(alpha = if (hasCustomBackground) 0.88f else 0.98f),
            emerald = Color(0xFF059669),
            amber = Color(0xFFD97706),
            rose = Color(0xFFE11D48),
            cyan = Color(0xFF0891B2)
        )
    }

    CompositionLocalProvider(LocalVioColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VioTypography,
            shapes = VioShapes,
            content = content
        )
    }
}
