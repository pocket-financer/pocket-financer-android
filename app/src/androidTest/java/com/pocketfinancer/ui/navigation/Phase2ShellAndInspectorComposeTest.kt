package com.pocketfinancer.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pocketfinancer.ui.smsprocessing.HomeLiveEngineStrip
import com.pocketfinancer.ui.smsprocessing.LiveEngineActiveSummary
import com.pocketfinancer.ui.smsprocessing.LiveEngineInspectorContent
import com.pocketfinancer.ui.smsprocessing.SmsPipelinePhase
import com.pocketfinancer.ui.smsprocessing.SmsProcessingTarget
import com.pocketfinancer.ui.smsprocessing.SmsStopUiState
import com.pocketfinancer.ui.smsprocessing.SmsTelemetryContent
import com.pocketfinancer.ui.smsprocessing.SmsTelemetrySource
import com.pocketfinancer.ui.smsprocessing.SmsTelemetryStatus
import com.pocketfinancer.ui.smsprocessing.SmsTelemetryUiModel
import com.pocketfinancer.ui.smsprocessing.TransactionsLiveEngineRow
import com.pocketfinancer.ui.theme.AppearanceMode
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase2ShellAndInspectorComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun directionBBottomBar_rendersThreeTabsVermilionBadgeAndSelection() {
        val selectedRoute = mutableStateOf(Screen.Home.route)
        val reviewCount = mutableIntStateOf(3)

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                DirectionBBottomBar(
                    currentRoute = selectedRoute.value,
                    reviewCount = reviewCount.intValue,
                    onSelectTab = { selectedRoute.value = it.route }
                )
            }
        }

        composeRule.onNodeWithTag("tab-home").assertIsDisplayed()
        composeRule.onNodeWithTag("tab-transactions").assertIsDisplayed()
        composeRule.onNodeWithTag("tab-settings").assertIsDisplayed()
        composeRule.onNodeWithText("Insights").assertDoesNotExist()
        composeRule.onNodeWithTag("tab-indicator-home", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transactions-review-badge", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("tab-transactions").performClick()
        composeRule.onNodeWithTag("tab-indicator-transactions", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("tab-indicator-home", useUnmergedTree = true)
            .assertDoesNotExist()

        composeRule.runOnUiThread { reviewCount.intValue = 0 }
        composeRule.onNodeWithTag("transactions-review-badge", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun homeStripAndTransactionsRow_openSingleRootLiveEngineInspectorAndStop() {
        val target = SmsProcessingTarget.ManualRecent("run-phase2", "cand-42")
        val summary = LiveEngineActiveSummary(
            target = target,
            senderLabel = "VM-HDFCBK",
            bodySnippet = "Sent Rs.640.00 from HDFC Bank A/c *4821 to Blue Tokai Roasters",
            position = 2,
            total = 4,
            stageSummary = "Decoding",
            isActive = true
        )
        val stoppedTargets = mutableListOf<SmsProcessingTarget>()
        val telemetry = SmsTelemetryUiModel(
            target = target,
            content = SmsTelemetryContent.Candidate(
                candidateKey = "cand-42",
                source = SmsTelemetrySource.Available(
                    sender = "VM-HDFCBK",
                    body = "Sent Rs.640.00 from HDFC Bank A/c *4821 to Blue Tokai Roasters"
                )
            ),
            phase = SmsPipelinePhase.PROCESSING,
            status = SmsTelemetryStatus.ACTIVE,
            activeStageIndex = 1,
            jsonOutput = "{\"amount\":\"640.00\",\"merchant\":\"Blue Tokai\"}",
            filterLogs = emptyList(),
            cacheLogs = emptyList(),
            slmPrompt = "",
            parsedOutput = "",
            performanceText = "18 tokens · 22.50 tok/s",
            activeModelName = "Qwen3-0.6B-Q8_0.gguf",
            stopState = SmsStopUiState.AVAILABLE
        )

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.DARK) {
                var openTarget by remember { mutableStateOf<SmsProcessingTarget?>(null) }
                Column {
                    HomeLiveEngineStrip(
                        summary = summary,
                        onInspect = { openTarget = it }
                    )
                    TransactionsLiveEngineRow(
                        summary = summary,
                        onInspect = { openTarget = it }
                    )
                    if (openTarget != null) {
                        LiveEngineInspectorContent(
                            model = telemetry,
                            position = summary.position,
                            total = summary.total,
                            onStop = stoppedTargets::add,
                            onClose = { openTarget = null }
                        )
                    }
                }
            }
        }

        // Open from Home active strip
        composeRule.onNodeWithText("Local engine active").assertIsDisplayed()
        composeRule.onNodeWithTag("home-live-inspect-button").performClick()

        composeRule.onNodeWithText("Live Engine Inspector").assertIsDisplayed()
        composeRule.onNodeWithText("SINGLE CANONICAL SHEET · ANDROID").assertIsDisplayed()
        composeRule.onNodeWithText("1 · Deterministic Prefilter").assertIsDisplayed()
        composeRule.onNodeWithText("2 · Local Prompt & Context").assertIsDisplayed()
        composeRule.onNodeWithText("3 · Grounded Selection").assertIsDisplayed()
        composeRule.onNodeWithText("4 · Encrypted Persistence").assertIsDisplayed()
        composeRule.onNodeWithText("LIVE DECODED TOKENS").assertIsDisplayed()
        composeRule.onNodeWithText("{\"amount\":\"640.00\",\"merchant\":\"Blue Tokai\"}")
            .assertIsDisplayed()

        // Close and reopen from Transactions live row
        composeRule.onNodeWithTag("live-inspector-close").performClick()
        composeRule.onNodeWithText("Live Engine Inspector").assertDoesNotExist()

        composeRule.onNodeWithTag("transactions-live-tokens-button").performClick()
        composeRule.onNodeWithText("Live Engine Inspector").assertIsDisplayed()

        // Stop dispatches exact target
        composeRule.onNodeWithText("Stop Active Sync").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(target), stoppedTargets)
        }
    }

    @Test
    fun automaticInspector_hidesStopActiveSyncControl() {
        val autoTarget = SmsProcessingTarget.Automatic("claim-auto", "cand-auto")
        val telemetry = SmsTelemetryUiModel(
            target = autoTarget,
            content = SmsTelemetryContent.Candidate(
                candidateKey = "cand-auto",
                source = SmsTelemetrySource.Available(
                    sender = "AD-ICICIB",
                    body = "INR 1,290.00 spent on ICICI Bank Card XX9012"
                )
            ),
            phase = SmsPipelinePhase.PROCESSING,
            status = SmsTelemetryStatus.ACTIVE,
            activeStageIndex = 1,
            jsonOutput = "{\"decision\":\"extract\"}",
            filterLogs = emptyList(),
            cacheLogs = emptyList(),
            slmPrompt = "",
            parsedOutput = "",
            performanceText = null,
            activeModelName = "Qwen3-0.6B-Q8_0.gguf",
            stopState = SmsStopUiState.HIDDEN
        )

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                LiveEngineInspectorContent(
                    model = telemetry,
                    onStop = { error("Automatic target must never dispatch stop") },
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithText("Live Engine Inspector").assertIsDisplayed()
        composeRule.onNodeWithTag("live-inspector-stop").assertDoesNotExist()
        composeRule.onNodeWithText("Stop Active Sync").assertDoesNotExist()
    }
}
