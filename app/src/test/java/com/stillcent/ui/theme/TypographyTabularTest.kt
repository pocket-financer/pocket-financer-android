package com.stillcent.ui.theme

import androidx.compose.ui.text.font.FontFamily
import org.junit.Assert.assertEquals
import org.junit.Test

class TypographyTabularTest {

    @Test
    fun monospaceLabelTokens_enforceTabularNumerals() {
        assertEquals(FontFamily.Monospace, StillCentTypography.labelMedium.fontFamily)
        assertEquals("tnum", StillCentTypography.labelMedium.fontFeatureSettings)

        assertEquals(FontFamily.Monospace, StillCentTypography.labelSmall.fontFamily)
        assertEquals("tnum", StillCentTypography.labelSmall.fontFeatureSettings)
    }

    @Test
    fun uiTextTokens_useCleanSansSerif() {
        val sansTokens = listOf(
            StillCentTypography.displayLarge,
            StillCentTypography.displayMedium,
            StillCentTypography.displaySmall,
            StillCentTypography.headlineLarge,
            StillCentTypography.headlineMedium,
            StillCentTypography.headlineSmall,
            StillCentTypography.titleLarge,
            StillCentTypography.titleMedium,
            StillCentTypography.titleSmall,
            StillCentTypography.bodyLarge,
            StillCentTypography.bodyMedium,
            StillCentTypography.bodySmall,
            StillCentTypography.labelLarge
        )

        sansTokens.forEach { style ->
            assertEquals(FontFamily.SansSerif, style.fontFamily)
        }
    }
}
