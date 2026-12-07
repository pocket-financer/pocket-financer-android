package com.pocketfinancer.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.hardware.SlmTier
import com.pocketfinancer.inference.SlmRuntimePhase
import com.pocketfinancer.pipeline.SmsProcessingMode
import com.pocketfinancer.ui.onboarding.CalmIntroduction
import com.pocketfinancer.ui.onboarding.PrimaryCurrencyStep
import com.pocketfinancer.ui.onboarding.SmsPermissionStep
import com.pocketfinancer.ui.theme.AppearanceMode
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun settingsSixGroups_liveAppearance_currencyConfirm_permissions_eraseBoundary_and_diagnosticsWork() {
        var appearance by mutableStateOf(AppearanceMode.AUTO)
        var smsMode by mutableStateOf(SmsProcessingMode.MANUAL)
        var selectedCurrency by mutableStateOf("USD")
        var confirmedCurrency by mutableStateOf("INR")
        var advancedExpanded by mutableStateOf(false)
        var flowBusy by mutableStateOf(true)
        var confirmClicked = false

        val device = DeviceCapabilities.DeviceInfo(
            ramGb = 8.0f,
            ramTier = DeviceCapabilities.RamTier.OK,
            gpu = null,
            cpu = DeviceCapabilities.CpuInfo(
                cores = 8,
                features = setOf("i8mm", "fp16"),
                hasI8mm = true,
                hasDotProd = true,
                hasFp16 = true,
                socModel = "Tensor"
            ),
            storage = DeviceCapabilities.StorageInfo(
                totalBytes = 128_000_000_000L,
                availableBytes = 42_100_000_000L,
                usedBytes = 85_900_000_000L
            ),
            isHighPerformanceDevice = true
        )

        composeRule.setContent {
            val uiState = SettingsUiState(
                deviceInfo = device,
                selectedSlm = SlmTier.DEFAULT_ONBOARDING_SLM,
                modelLoaded = true,
                runtimePhase = SlmRuntimePhase.READY,
                primaryCurrency = selectedCurrency,
                confirmedPrimaryCurrency = confirmedCurrency,
                appearanceMode = appearance,
                smsProcessingMode = smsMode,
                readSmsPermissionGranted = true,
                receiveSmsPermissionGranted = true,
                notificationPermissionRequired = true,
                notificationRuntimePermissionGranted = false,
                notificationPermissionGranted = false,
                initialSetupModelPrepared = true,
                flowBusy = flowBusy
            )
            PocketFinancerTheme(appearanceMode = appearance) {
                SettingsScreenContent(
                    state = uiState,
                    versionName = "0.1.0",
                    advancedExpanded = advancedExpanded,
                    onAdvancedExpandedChange = { advancedExpanded = it },
                    onPrimaryCurrencySelected = { selectedCurrency = it },
                    onConfirmPrimaryCurrency = {
                        confirmClicked = true
                        confirmedCurrency = selectedCurrency
                    },
                    onAppearanceModeSelected = { appearance = it },
                    onSmsProcessingModeSelected = { smsMode = it }
                )
            }
        }

        // Plain Settings title + all 6 group headers
        composeRule.onNodeWithTag("settings-title").assertTextContains("Settings")
        composeRule.onNodeWithText("CURRENCY & APPEARANCE").assertIsDisplayed()

        // Two-step currency confirm button enabled when changed -> Confirmed after tap
        composeRule.onNodeWithTag("settings-confirm-currency-button")
            .assertIsEnabled()
            .performClick()
        assertTrue(confirmClicked)
        composeRule.onNodeWithText("Confirmed USD").assertIsDisplayed()

        // Live Auto / Light / Dark switcher
        composeRule.onNodeWithTag("settings-appearance-dark").performClick()
        assertEquals(AppearanceMode.DARK, appearance)
        composeRule.onNodeWithTag("settings-appearance-light").performClick()
        assertEquals(AppearanceMode.LIGHT, appearance)

        // SMS & Permissions group shows 3-mode control, daily time chip on Daily, and permission rows
        composeRule.onNodeWithText("SMS & PERMISSIONS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-sms-mode-control").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-daily-time-chip").assertDoesNotExist()
        composeRule.onNodeWithTag("settings-sms-mode-daily_prompt").performScrollTo().performClick()
        assertEquals(SmsProcessingMode.DAILY_PROMPT, smsMode)
        composeRule.onNodeWithTag("settings-daily-time-chip").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-sms-mode-manual").performScrollTo().performClick()
        assertEquals(SmsProcessingMode.MANUAL, smsMode)
        composeRule.onNodeWithText("Read messages").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Receive new alerts").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Background progress notifications").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-allow-notifications-button").performScrollTo().assertIsDisplayed()

        // On-Device AI group
        composeRule.onNodeWithText("ON-DEVICE AI").performScrollTo().assertIsDisplayed()

        // Data & Privacy erase button disabled while active work runs, then enabled when idle
        composeRule.onNodeWithText("DATA & PRIVACY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-erase-button").performScrollTo().assertIsNotEnabled()
        composeRule.runOnUiThread { flowBusy = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings-erase-button").performScrollTo().assertIsEnabled()

        // Advanced Diagnostics collapsed by default, expands to SLM + Hardware + Llama
        composeRule.onNodeWithText("ADVANCED DIAGNOSTICS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-slm-processing").assertDoesNotExist()
        composeRule.onNodeWithTag("settings-diagnostics-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings-slm-processing").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-hardware-diagnostics").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings-llama-engine").performScrollTo().assertIsDisplayed()

        // About group
        composeRule.onNodeWithText("ABOUT").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v0.1.0").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onboardingDirectionBStepsRenderInLightAndDark() {
        var step by mutableStateOf(0)
        var appearance by mutableStateOf(AppearanceMode.LIGHT)

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = appearance) {
                when (step) {
                    0 -> CalmIntroduction(onContinue = { step = 1 })
                    1 -> PrimaryCurrencyStep(
                        selectedCurrency = "INR",
                        onCurrencySelected = {},
                        onConfirm = { step = 2 }
                    )
                    else -> SmsPermissionStep(
                        deniedCount = 0,
                        permanentlyDenied = false,
                        onRequestPermission = {},
                        onOpenSettings = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("onboarding-welcome").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding-continue-button").performClick()

        composeRule.onNodeWithTag("onboarding-currency-step").assertIsDisplayed()
        composeRule.onNodeWithText("Confirm INR").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding-confirm-currency-button").performClick()

        composeRule.runOnUiThread { appearance = AppearanceMode.DARK }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("onboarding-permissions-step").assertIsDisplayed()
        composeRule.onNodeWithText("Allow SMS access").assertIsDisplayed()
    }
}
