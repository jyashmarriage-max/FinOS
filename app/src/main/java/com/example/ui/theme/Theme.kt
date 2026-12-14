package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

enum class FinOsThemeMode {
    AMOLED, DARK, LIGHT
}

private val AmoledColorScheme = darkColorScheme(
    primary = LuminousEmerald,
    onPrimary = ObsidianBlack,
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = ChampagneGold,
    onSecondary = ObsidianBlack,
    secondaryContainer = GoldContainerDark,
    onSecondaryContainer = Color(0xFFFDE68A),
    tertiary = ElectricCyan,
    onTertiary = ObsidianBlack,
    tertiaryContainer = CyanContainerDark,
    onTertiaryContainer = Color(0xFFBAE6FD),
    error = CoralCrimson,
    onError = Color.White,
    errorContainer = CrimsonContainerDark,
    onErrorContainer = Color(0xFFFECDD3),
    background = ObsidianBlack,
    onBackground = CrispIce,
    surface = CarbonGlass,
    onSurface = CrispIce,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = MutedSteel,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = Color(0xFF0A0D12),
    surfaceContainer = CarbonGlass,
    surfaceContainerHigh = ElevatedSlate,
    surfaceContainerHighest = ElevatedSlateHigh,
    outline = HairlineBorder,
    outlineVariant = Color(0xFF1A2230)
)

private val SlateDarkColorScheme = AmoledColorScheme.copy(
    background = DarkBackground,
    surface = DarkSurface,
    surfaceVariant = DarkSurfaceContainer,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceContainer
)

private val EditorialLightColorScheme = lightColorScheme(
    primary = EmeraldDeep,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = GoldMuted,
    onSecondary = Color.White,
    secondaryContainer = GoldContainerLight,
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = Color(0xFF0284C7),
    onTertiary = Color.White,
    tertiaryContainer = CyanContainerLight,
    onTertiaryContainer = Color(0xFF0C4A6E),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = CrimsonContainerLight,
    onErrorContainer = Color(0xFF881337),
    background = LightBackground,
    onBackground = SlateInk,
    surface = LightSurface,
    onSurface = SlateInk,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = SlateSecondary,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceContainer,
    outline = LightBorder,
    outlineVariant = Color(0xFFE2E8F0)
)

val FinOsShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FinOsTheme(
    themeMode: FinOsThemeMode = FinOsThemeMode.AMOLED,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        FinOsThemeMode.AMOLED -> AmoledColorScheme
        FinOsThemeMode.DARK -> SlateDarkColorScheme
        FinOsThemeMode.LIGHT -> EditorialLightColorScheme
    }
    val isLight = themeMode == FinOsThemeMode.LIGHT
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = isLight
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = isLight
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = FinOsShapes,
        content = content
    )
}
