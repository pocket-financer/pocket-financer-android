package com.pocketfinancer.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenComposeUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun advancedDiagnostics_showTechnicalDetails_expandsAndTogglesStrictSpanCoordinates() {
        val strictChanges = mutableListOf<Boolean>()
        composeRule.setContent {
            PocketFinancerTheme {
                var expanded by remember { mutableStateOf(false) }
                var strictChecked by remember { mutableStateOf(false) }
                AdvancedDiagnostics(
                    expanded = expanded,
                    onExpandedChange = { expanded = it }
                ) {
                    SlmProcessingCard(
                        gbnfGrammarEnabled = false,
                        gbnfGrammarError = null,
                        onGbnfGrammarChange = {},
                        strictSpanCoordinates = strictChecked,
                        strictSpanCoordinatesError = null,
                        onStrictSpanCoordinatesChange = { next ->
                            strictChanges.add(next)
                            strictChecked = next
                        }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Strict span coordinate check").assertDoesNotExist()
        composeRule.onNodeWithText("Show technical details").performClick()

        composeRule.onNodeWithText("Hide technical details").assertIsDisplayed()
        composeRule.onNodeWithText("Strict span coordinate check")
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()

        composeRule.onNodeWithText("Strict span coordinate check")
            .assertIsOn()
            .performClick()

        composeRule.onNodeWithText("Strict span coordinate check").assertIsOff()
        composeRule.runOnIdle {
            assertEquals(listOf(true, false), strictChanges)
        }
    }

    @Test
    fun slmProcessingCard_displaysStrictSpanCoordinatesErrorWhenPresent() {
        val errorMessage =
            "Strict span coordinate preference could not be saved; setting was not changed."
        composeRule.setContent {
            PocketFinancerTheme {
                SlmProcessingCard(
                    gbnfGrammarEnabled = true,
                    gbnfGrammarError = null,
                    onGbnfGrammarChange = {},
                    strictSpanCoordinates = true,
                    strictSpanCoordinatesError = errorMessage,
                    onStrictSpanCoordinatesChange = {}
                )
            }
        }

        composeRule.onNodeWithText("Strict span coordinate check")
            .assertIsDisplayed()
            .assertIsOn()
        composeRule.onNodeWithText(errorMessage).assertIsDisplayed()
    }
}
