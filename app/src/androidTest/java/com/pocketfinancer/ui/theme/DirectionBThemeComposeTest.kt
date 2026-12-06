package com.pocketfinancer.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DirectionBThemeComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lightTheme_providesPaperLightColorsAndRendersExactBrandMarkGeometry() {
        var resolvedColors: DirectionBColors? = null
        var resolvedBackground = Color.Unspecified

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                resolvedColors = PocketFinancerTheme.colors
                resolvedBackground = MaterialTheme.colorScheme.background
                Column(modifier = Modifier.background(PocketFinancerTheme.colors.canvas)) {
                    RamsCounterbalanceMark(
                        size = 128.dp,
                        cornerRadius = 0.dp,
                        contentDescription = "Rams Light Mark"
                    )
                    Text("₹1,45,000", style = AppTypography.amountHero)
                }
            }
        }

        val markNode = composeRule.onNodeWithContentDescription("Rams Light Mark")
        markNode.assertIsDisplayed()
        composeRule.onNodeWithText("₹1,45,000").assertIsDisplayed()

        val bitmap = markNode.captureToImage().asAndroidBitmap()
        assertRamsMarkPixels(bitmap = bitmap, colors = LightDirectionBColors)

        composeRule.runOnIdle {
            assertEquals(LightDirectionBColors, resolvedColors)
            assertFalse(resolvedColors!!.isDark)
            assertEquals(LightDirectionBColors.canvas, resolvedBackground)
        }
    }

    @Test
    fun darkTheme_providesCarbonDarkColorsAndRendersExactBrandMarkGeometry() {
        var resolvedColors: DirectionBColors? = null
        var resolvedBackground = Color.Unspecified

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.DARK) {
                resolvedColors = PocketFinancerTheme.colors
                resolvedBackground = MaterialTheme.colorScheme.background
                Column(modifier = Modifier.background(PocketFinancerTheme.colors.canvas)) {
                    RamsCounterbalanceMark(
                        size = 128.dp,
                        cornerRadius = 0.dp,
                        contentDescription = "Rams Dark Mark"
                    )
                    Text("−₹2,420", style = AppTypography.amountCompact)
                }
            }
        }

        val markNode = composeRule.onNodeWithContentDescription("Rams Dark Mark")
        markNode.assertIsDisplayed()
        composeRule.onNodeWithText("−₹2,420").assertIsDisplayed()

        val bitmap = markNode.captureToImage().asAndroidBitmap()
        assertRamsMarkPixels(bitmap = bitmap, colors = DarkDirectionBColors)

        composeRule.runOnIdle {
            assertEquals(DarkDirectionBColors, resolvedColors)
            assertTrue(resolvedColors!!.isDark)
            assertEquals(DarkDirectionBColors.canvas, resolvedBackground)
        }
    }

    @Test
    fun appTypographyNumericAliases_enforceMonospaceTabularDigits() {
        val capturedStyles = mutableListOf<TextStyle>()

        composeRule.setContent {
            PocketFinancerTheme {
                capturedStyles.clear()
                capturedStyles.addAll(
                    listOf(
                        AppTypography.amountHero,
                        AppTypography.amountMedium,
                        AppTypography.amountSmall,
                        AppTypography.amountCompact,
                        AppTypography.accountCode,
                        AppTypography.timestamp,
                        AppTypography.monoBody,
                        AppTypography.monoBodyBold,
                        AppTypography.eyebrow,
                        AppTypography.eyebrowBold
                    )
                )
            }
        }

        composeRule.runOnIdle {
            assertEquals(10, capturedStyles.size)
            capturedStyles.forEach { style ->
                assertEquals(FontFamily.Monospace, style.fontFamily)
                assertEquals("tnum", style.fontFeatureSettings)
            }
        }
    }

    private fun assertRamsMarkPixels(
        bitmap: android.graphics.Bitmap,
        colors: DirectionBColors
    ) {
        fun sample(svgX: Float, svgY: Float): Int {
            val px = ((svgX / 512f) * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
            val py = ((svgY / 512f) * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
            return bitmap.getPixel(px, py)
        }

        val canvasArgb = colors.canvas.toArgb()
        val inkArgb = colors.inkPrimary.toArgb()
        val accentArgb = colors.vermilion.toArgb()

        // Center vermilion fulcrum dot (cx=256, cy=256, r=39)
        assertEquals("Center fulcrum dot", accentArgb, sample(256f, 256f))
        // Upper & lower r=66 inner arc cutouts (distance 52 from center, between r=39 and r=66)
        assertEquals("Upper inner arc cutout", canvasArgb, sample(256f, 204f))
        assertEquals("Lower inner arc cutout", canvasArgb, sample(256f, 308f))
        // Upper & lower counterbalance solid blocks
        assertEquals("Upper arm body", inkArgb, sample(340f, 160f))
        assertEquals("Lower arm body", inkArgb, sample(172f, 352f))
        // Square corners vs r=132 outer rounded corners
        assertEquals("Top-right square corner", inkArgb, sample(390f, 120f))
        assertEquals("Bottom-left square corner", inkArgb, sample(122f, 392f))
        assertEquals("Top-left rounded outer corner", canvasArgb, sample(115f, 115f))
        assertEquals("Bottom-right rounded outer corner", canvasArgb, sample(397f, 397f))
    }
}
