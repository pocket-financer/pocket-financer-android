package com.pocketfinancer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

internal val DirectionBLightColorScheme: ColorScheme = lightColorScheme(
    primary = LightDirectionBColors.inkPrimary,
    onPrimary = LightDirectionBColors.canvas,
    primaryContainer = LightDirectionBColors.surfaceRecessed,
    onPrimaryContainer = LightDirectionBColors.inkPrimary,
    secondary = LightDirectionBColors.green,
    onSecondary = LightDirectionBColors.canvas,
    secondaryContainer = LightDirectionBColors.greenSoft,
    onSecondaryContainer = LightDirectionBColors.green,
    tertiary = LightDirectionBColors.amber,
    onTertiary = LightDirectionBColors.canvas,
    tertiaryContainer = LightDirectionBColors.amberSoft,
    onTertiaryContainer = LightDirectionBColors.amber,
    error = LightDirectionBColors.vermilion,
    onError = LightDirectionBColors.canvas,
    errorContainer = LightDirectionBColors.vermilionSoft,
    onErrorContainer = LightDirectionBColors.vermilion,
    background = LightDirectionBColors.canvas,
    onBackground = LightDirectionBColors.inkPrimary,
    surface = LightDirectionBColors.surface,
    onSurface = LightDirectionBColors.inkPrimary,
    surfaceVariant = LightDirectionBColors.surfaceRecessed,
    onSurfaceVariant = LightDirectionBColors.inkMuted,
    outline = LightDirectionBColors.ruleStrong,
    outlineVariant = LightDirectionBColors.rule,
    surfaceContainerLowest = LightDirectionBColors.canvas,
    surfaceContainerLow = LightDirectionBColors.surface,
    surfaceContainer = LightDirectionBColors.surface,
    surfaceContainerHigh = LightDirectionBColors.surfaceRecessed,
    surfaceContainerHighest = LightDirectionBColors.surfaceRecessed
)

internal val DirectionBDarkColorScheme: ColorScheme = darkColorScheme(
    primary = DarkDirectionBColors.inkPrimary,
    onPrimary = DarkDirectionBColors.canvas,
    primaryContainer = DarkDirectionBColors.surfaceRecessed,
    onPrimaryContainer = DarkDirectionBColors.inkPrimary,
    secondary = DarkDirectionBColors.green,
    onSecondary = DarkDirectionBColors.canvas,
    secondaryContainer = DarkDirectionBColors.greenSoft,
    onSecondaryContainer = DarkDirectionBColors.green,
    tertiary = DarkDirectionBColors.amber,
    onTertiary = DarkDirectionBColors.canvas,
    tertiaryContainer = DarkDirectionBColors.amberSoft,
    onTertiaryContainer = DarkDirectionBColors.amber,
    error = DarkDirectionBColors.vermilion,
    onError = DarkDirectionBColors.canvas,
    errorContainer = DarkDirectionBColors.vermilionSoft,
    onErrorContainer = DarkDirectionBColors.vermilion,
    background = DarkDirectionBColors.canvas,
    onBackground = DarkDirectionBColors.inkPrimary,
    surface = DarkDirectionBColors.surface,
    onSurface = DarkDirectionBColors.inkPrimary,
    surfaceVariant = DarkDirectionBColors.surfaceRecessed,
    onSurfaceVariant = DarkDirectionBColors.inkMuted,
    outline = DarkDirectionBColors.ruleStrong,
    outlineVariant = DarkDirectionBColors.rule,
    surfaceContainerLowest = DarkDirectionBColors.canvas,
    surfaceContainerLow = DarkDirectionBColors.surface,
    surfaceContainer = DarkDirectionBColors.surface,
    surfaceContainerHigh = DarkDirectionBColors.surfaceRecessed,
    surfaceContainerHighest = DarkDirectionBColors.surfaceRecessed
)

val LocalDirectionBColors = staticCompositionLocalOf { LightDirectionBColors }

object PocketFinancerTheme {
    val colors: DirectionBColors
        @Composable
        @ReadOnlyComposable
        get() = LocalDirectionBColors.current
}

@Composable
fun PocketFinancerTheme(
    appearanceMode: AppearanceMode = AppearanceMode.AUTO,
    darkTheme: Boolean = appearanceMode.resolveDarkTheme(isSystemInDarkTheme()),
    content: @Composable () -> Unit
) {
    val directionBColors = if (darkTheme) DarkDirectionBColors else LightDirectionBColors
    val colorScheme = if (darkTheme) DirectionBDarkColorScheme else DirectionBLightColorScheme

    CompositionLocalProvider(LocalDirectionBColors provides directionBColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PocketFinancerTypography,
            content = content
        )
    }
}
