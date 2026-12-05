package com.pocketfinancer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionBThemeTokensTest {

    @Test
    fun lightDirectionBColors_matchCanonicalSpec() {
        assertFalse(LightDirectionBColors.isDark)
        assertEquals(Color(0xFFF4F1EA), LightDirectionBColors.canvas)
        assertEquals(Color(0xFFFAF8F4), LightDirectionBColors.surface)
        assertEquals(Color(0xFFEAE5DA), LightDirectionBColors.surfaceRecessed)
        assertEquals(Color(0xFF121315), LightDirectionBColors.inkPrimary)
        assertEquals(Color(0xFF68635B), LightDirectionBColors.inkMuted)
        assertEquals(Color(0xFFDDD7CB), LightDirectionBColors.rule)
        assertEquals(Color(0xFFC5BEB0), LightDirectionBColors.ruleStrong)
        assertEquals(Color(0xFFDF4926), LightDirectionBColors.vermilion)
        assertEquals(Color(0xFFDF4926).copy(alpha = 0.12f), LightDirectionBColors.vermilionSoft)
        assertEquals(Color(0xFF1A7A4C), LightDirectionBColors.green)
        assertEquals(Color(0xFF1A7A4C).copy(alpha = 0.12f), LightDirectionBColors.greenSoft)
        assertEquals(Color(0xFFB4691E), LightDirectionBColors.amber)
        assertEquals(Color(0xFFB4691E).copy(alpha = 0.14f), LightDirectionBColors.amberSoft)
    }

    @Test
    fun darkDirectionBColors_matchCanonicalSpec() {
        assertTrue(DarkDirectionBColors.isDark)
        assertEquals(Color(0xFF121315), DarkDirectionBColors.canvas)
        assertEquals(Color(0xFF1B1C1F), DarkDirectionBColors.surface)
        assertEquals(Color(0xFF24262B), DarkDirectionBColors.surfaceRecessed)
        assertEquals(Color(0xFFF4F1EA), DarkDirectionBColors.inkPrimary)
        assertEquals(Color(0xFF9A958B), DarkDirectionBColors.inkMuted)
        assertEquals(Color(0xFF2B2D32), DarkDirectionBColors.rule)
        assertEquals(Color(0xFF3E4148), DarkDirectionBColors.ruleStrong)
        assertEquals(Color(0xFFE85B3A), DarkDirectionBColors.vermilion)
        assertEquals(Color(0xFFE85B3A).copy(alpha = 0.18f), DarkDirectionBColors.vermilionSoft)
        assertEquals(Color(0xFF2CA56A), DarkDirectionBColors.green)
        assertEquals(Color(0xFF2CA56A).copy(alpha = 0.18f), DarkDirectionBColors.greenSoft)
        assertEquals(Color(0xFFE09B4B), DarkDirectionBColors.amber)
        assertEquals(Color(0xFFE09B4B).copy(alpha = 0.20f), DarkDirectionBColors.amberSoft)
    }

    @Test
    fun heatmapScales_matchCanonicalSpecAndClampOutOfRangeLevels() {
        // Paper Light Outflow 0..4
        assertEquals(Color(0xFFEAE5DA), LightDirectionBColors.outflowHeatmapColor(-1))
        assertEquals(Color(0xFFEAE5DA), LightDirectionBColors.outflowHeatmapColor(0))
        assertEquals(Color(0xFFF2D2C7), LightDirectionBColors.outflowHeatmapColor(1))
        assertEquals(Color(0xFFEBAA95), LightDirectionBColors.outflowHeatmapColor(2))
        assertEquals(Color(0xFFE47A5A), LightDirectionBColors.outflowHeatmapColor(3))
        assertEquals(Color(0xFFDF4926), LightDirectionBColors.outflowHeatmapColor(4))
        assertEquals(Color(0xFFDF4926), LightDirectionBColors.outflowHeatmapColor(9))

        // Paper Light Inflow 0..4
        assertEquals(Color(0xFFEAE5DA), LightDirectionBColors.inflowHeatmapColor(0))
        assertEquals(Color(0xFFCFE4D7), LightDirectionBColors.inflowHeatmapColor(1))
        assertEquals(Color(0xFF9AC8AD), LightDirectionBColors.inflowHeatmapColor(2))
        assertEquals(Color(0xFF57A37B), LightDirectionBColors.inflowHeatmapColor(3))
        assertEquals(Color(0xFF1A7A4C), LightDirectionBColors.inflowHeatmapColor(4))
        assertEquals(Color(0xFF1A7A4C), LightDirectionBColors.inflowHeatmapColor(7))

        // Carbon Dark Outflow 0..4
        assertEquals(Color(0xFF24262B), DarkDirectionBColors.outflowHeatmapColor(-2))
        assertEquals(Color(0xFF24262B), DarkDirectionBColors.outflowHeatmapColor(0))
        assertEquals(Color(0xFF3E241E), DarkDirectionBColors.outflowHeatmapColor(1))
        assertEquals(Color(0xFF6B3224), DarkDirectionBColors.outflowHeatmapColor(2))
        assertEquals(Color(0xFFA8442C), DarkDirectionBColors.outflowHeatmapColor(3))
        assertEquals(Color(0xFFE85B3A), DarkDirectionBColors.outflowHeatmapColor(4))
        assertEquals(Color(0xFFE85B3A), DarkDirectionBColors.outflowHeatmapColor(6))

        // Carbon Dark Inflow 0..4
        assertEquals(Color(0xFF24262B), DarkDirectionBColors.inflowHeatmapColor(0))
        assertEquals(Color(0xFF1B3327), DarkDirectionBColors.inflowHeatmapColor(1))
        assertEquals(Color(0xFF205239), DarkDirectionBColors.inflowHeatmapColor(2))
        assertEquals(Color(0xFF257A50), DarkDirectionBColors.inflowHeatmapColor(3))
        assertEquals(Color(0xFF2CA56A), DarkDirectionBColors.inflowHeatmapColor(4))
        assertEquals(Color(0xFF2CA56A), DarkDirectionBColors.inflowHeatmapColor(99))
    }

    @Test
    fun directionBRadii_matchCanonicalSpec() {
        assertEquals(16.dp, DirectionBRadii.card)
        assertEquals(12.dp, DirectionBRadii.row)
        assertEquals(8.dp, DirectionBRadii.chip)
        assertEquals(3.dp, DirectionBRadii.heatmapCell)
        assertEquals(1.dp, DirectionBRadii.hairline)
    }

    @Test
    fun materialColorSchemes_mapFromDirectionBTokens() {
        assertEquals(LightDirectionBColors.canvas, DirectionBLightColorScheme.background)
        assertEquals(LightDirectionBColors.surface, DirectionBLightColorScheme.surface)
        assertEquals(LightDirectionBColors.inkPrimary, DirectionBLightColorScheme.onBackground)
        assertEquals(LightDirectionBColors.inkMuted, DirectionBLightColorScheme.onSurfaceVariant)
        assertEquals(LightDirectionBColors.vermilion, DirectionBLightColorScheme.error)
        assertEquals(LightDirectionBColors.green, DirectionBLightColorScheme.secondary)
        assertEquals(LightDirectionBColors.amber, DirectionBLightColorScheme.tertiary)

        assertEquals(DarkDirectionBColors.canvas, DirectionBDarkColorScheme.background)
        assertEquals(DarkDirectionBColors.surface, DirectionBDarkColorScheme.surface)
        assertEquals(DarkDirectionBColors.inkPrimary, DirectionBDarkColorScheme.onBackground)
        assertEquals(DarkDirectionBColors.inkMuted, DirectionBDarkColorScheme.onSurfaceVariant)
        assertEquals(DarkDirectionBColors.vermilion, DirectionBDarkColorScheme.error)
        assertEquals(DarkDirectionBColors.green, DirectionBDarkColorScheme.secondary)
        assertEquals(DarkDirectionBColors.amber, DirectionBDarkColorScheme.tertiary)
    }

    @Test
    fun appearanceMode_resolveDarkTheme_handlesAllCombinations() {
        assertFalse(AppearanceMode.AUTO.resolveDarkTheme(systemInDarkTheme = false))
        assertTrue(AppearanceMode.AUTO.resolveDarkTheme(systemInDarkTheme = true))
        assertFalse(AppearanceMode.LIGHT.resolveDarkTheme(systemInDarkTheme = false))
        assertFalse(AppearanceMode.LIGHT.resolveDarkTheme(systemInDarkTheme = true))
        assertTrue(AppearanceMode.DARK.resolveDarkTheme(systemInDarkTheme = false))
        assertTrue(AppearanceMode.DARK.resolveDarkTheme(systemInDarkTheme = true))
    }

    @Test
    fun ramsCounterbalanceGeometry_parsesValidSvgNodes() {
        val upperNodes = PathParser()
            .parsePathString(RamsCounterbalanceGeometry.UPPER_ARM_PATH_DATA)
            .toNodes()
        val lowerNodes = PathParser()
            .parsePathString(RamsCounterbalanceGeometry.LOWER_ARM_PATH_DATA)
            .toNodes()

        assertTrue(upperNodes.isNotEmpty())
        assertTrue(lowerNodes.isNotEmpty())
        assertEquals(512f, RamsCounterbalanceGeometry.VIEWBOX_SIZE, 0f)
        assertEquals(256f, RamsCounterbalanceGeometry.CENTER_DOT_X, 0f)
        assertEquals(256f, RamsCounterbalanceGeometry.CENTER_DOT_Y, 0f)
        assertEquals(39f, RamsCounterbalanceGeometry.CENTER_DOT_RADIUS, 0f)
    }
}
