package com.pocketfinancer.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// ── Direction B ("Rams Counterbalance") Color Tokens ──
// Canonical source: docs/direction-b-ux-spec.md §2.1–2.2

@Immutable
data class DirectionBColors(
    val canvas: Color,
    val surface: Color,
    val surfaceRecessed: Color,
    val inkPrimary: Color,
    val inkMuted: Color,
    val rule: Color,
    val ruleStrong: Color,
    val vermilion: Color,
    val vermilionSoft: Color,
    val green: Color,
    val greenSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val heatmapEmpty: Color,
    val heatmapOut1: Color,
    val heatmapOut2: Color,
    val heatmapOut3: Color,
    val heatmapOut4: Color,
    val heatmapIn1: Color,
    val heatmapIn2: Color,
    val heatmapIn3: Color,
    val heatmapIn4: Color,
    val isDark: Boolean
) {
    fun outflowHeatmapColor(level: Int): Color = when (level.coerceIn(0, 4)) {
        0 -> heatmapEmpty
        1 -> heatmapOut1
        2 -> heatmapOut2
        3 -> heatmapOut3
        else -> heatmapOut4
    }

    fun inflowHeatmapColor(level: Int): Color = when (level.coerceIn(0, 4)) {
        0 -> heatmapEmpty
        1 -> heatmapIn1
        2 -> heatmapIn2
        3 -> heatmapIn3
        else -> heatmapIn4
    }
}

val LightDirectionBColors = DirectionBColors(
    canvas = Color(0xFFF4F1EA),
    surface = Color(0xFFFAF8F4),
    surfaceRecessed = Color(0xFFEAE5DA),
    inkPrimary = Color(0xFF121315),
    inkMuted = Color(0xFF68635B),
    rule = Color(0xFFDDD7CB),
    ruleStrong = Color(0xFFC5BEB0),
    vermilion = Color(0xFFDF4926),
    vermilionSoft = Color(0xFFDF4926).copy(alpha = 0.12f),
    green = Color(0xFF1A7A4C),
    greenSoft = Color(0xFF1A7A4C).copy(alpha = 0.12f),
    amber = Color(0xFFB4691E),
    amberSoft = Color(0xFFB4691E).copy(alpha = 0.14f),
    heatmapEmpty = Color(0xFFEAE5DA),
    heatmapOut1 = Color(0xFFF2D2C7),
    heatmapOut2 = Color(0xFFEBAA95),
    heatmapOut3 = Color(0xFFE47A5A),
    heatmapOut4 = Color(0xFFDF4926),
    heatmapIn1 = Color(0xFFCFE4D7),
    heatmapIn2 = Color(0xFF9AC8AD),
    heatmapIn3 = Color(0xFF57A37B),
    heatmapIn4 = Color(0xFF1A7A4C),
    isDark = false
)

val DarkDirectionBColors = DirectionBColors(
    canvas = Color(0xFF121315),
    surface = Color(0xFF1B1C1F),
    surfaceRecessed = Color(0xFF24262B),
    inkPrimary = Color(0xFFF4F1EA),
    inkMuted = Color(0xFF9A958B),
    rule = Color(0xFF2B2D32),
    ruleStrong = Color(0xFF3E4148),
    vermilion = Color(0xFFE85B3A),
    vermilionSoft = Color(0xFFE85B3A).copy(alpha = 0.18f),
    green = Color(0xFF2CA56A),
    greenSoft = Color(0xFF2CA56A).copy(alpha = 0.18f),
    amber = Color(0xFFE09B4B),
    amberSoft = Color(0xFFE09B4B).copy(alpha = 0.20f),
    heatmapEmpty = Color(0xFF24262B),
    heatmapOut1 = Color(0xFF3E241E),
    heatmapOut2 = Color(0xFF6B3224),
    heatmapOut3 = Color(0xFFA8442C),
    heatmapOut4 = Color(0xFFE85B3A),
    heatmapIn1 = Color(0xFF1B3327),
    heatmapIn2 = Color(0xFF205239),
    heatmapIn3 = Color(0xFF257A50),
    heatmapIn4 = Color(0xFF2CA56A),
    isDark = true
)

object DirectionBRadii {
    val card = 16.dp
    val row = 12.dp
    val chip = 8.dp
    val heatmapCell = 3.dp
    val hairline = 1.dp
}

// ── Legacy M3 Dark Theme Compatibility Bridge (Phases 1–4) ──
// Retained so unmigrated screens keep compiling and remain legible until
// Phases 2–5 migrate every screen to PocketFinancerTheme.colors / MaterialTheme.colorScheme.

val M3_Primary = Color(0xFFAEC6FF)
val M3_OnPrimary = Color(0xFF002E69)
val M3_PrimaryContainer = Color(0xFF19448F)
val M3_OnPrimaryContainer = Color(0xFFD8E2FF)

val M3_Secondary = Color(0xFFBEC6DC)
val M3_OnSecondary = Color(0xFF283141)
val M3_SecondaryContainer = Color(0xFF3E4759)
val M3_OnSecondaryContainer = Color(0xFFDAE2F9)

val M3_Tertiary = Color(0xFFDEBCDF)
val M3_OnTertiary = Color(0xFF402843)
val M3_TertiaryContainer = Color(0xFF583E5A)
val M3_OnTertiaryContainer = Color(0xFFFDD7FA)

val M3_Error = Color(0xFFFFB4AB)
val M3_OnError = Color(0xFF690005)
val M3_ErrorContainer = Color(0xFF93000A)
val M3_OnErrorContainer = Color(0xFFFFDAD6)

val M3_Background = Color(0xFF111318)
val M3_OnBackground = Color(0xFFE2E2E9)

val M3_Surface = Color(0xFF111318)
val M3_OnSurface = Color(0xFFE2E2E9)

val M3_SurfaceVariant = Color(0xFF44474E)
val M3_OnSurfaceVariant = Color(0xFFC4C6D0)

val M3_Outline = Color(0xFF8E9099)
val M3_OutlineVariant = Color(0xFF44474E)

val M3_SurfaceContainerLowest = Color(0xFF0C0E13)
val M3_SurfaceContainerLow = Color(0xFF1A1C20)
val M3_SurfaceContainer = Color(0xFF1E2024)
val M3_SurfaceContainerHigh = Color(0xFF282A2F)
val M3_SurfaceContainerHighest = Color(0xFF33353A)

val M3_Pos = Color(0xFF92D3A2)
val M3_PosContainer = Color(0xFF17532D)
val M3_OnPosContainer = Color(0xFFADF0BD)
