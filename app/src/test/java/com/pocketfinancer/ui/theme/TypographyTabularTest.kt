package com.pocketfinancer.ui.theme

import androidx.compose.ui.text.font.FontFamily
import org.junit.Assert.assertEquals
import org.junit.Test

class TypographyTabularTest {

    @Test
    fun monospaceLabelTokens_enforceTabularNumerals() {
        assertEquals(FontFamily.Monospace, PocketFinancerTypography.labelMedium.fontFamily)
        assertEquals("tnum", PocketFinancerTypography.labelMedium.fontFeatureSettings)

        assertEquals(FontFamily.Monospace, PocketFinancerTypography.labelSmall.fontFamily)
        assertEquals("tnum", PocketFinancerTypography.labelSmall.fontFeatureSettings)
    }

    @Test
    fun uiTextTokens_useCleanSansSerif() {
        val sansTokens = listOf(
            PocketFinancerTypography.displayLarge,
            PocketFinancerTypography.displayMedium,
            PocketFinancerTypography.displaySmall,
            PocketFinancerTypography.headlineLarge,
            PocketFinancerTypography.headlineMedium,
            PocketFinancerTypography.headlineSmall,
            PocketFinancerTypography.titleLarge,
            PocketFinancerTypography.titleMedium,
            PocketFinancerTypography.titleSmall,
            PocketFinancerTypography.bodyLarge,
            PocketFinancerTypography.bodyMedium,
            PocketFinancerTypography.bodySmall,
            PocketFinancerTypography.labelLarge
        )

        sansTokens.forEach { style ->
            assertEquals(FontFamily.SansSerif, style.fontFamily)
        }
    }
}
