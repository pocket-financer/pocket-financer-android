package com.pocketfinancer.ui.smsprocessing

import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingOwner
import com.pocketfinancer.pipeline.AutomaticSmsProcessingStage
import com.pocketfinancer.setup.SetupActionableError
import com.pocketfinancer.setup.SetupImportState
import com.pocketfinancer.setup.SetupImportStatus
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.HomeUiState
import com.pocketfinancer.ui.home.SyncSmsItem
import com.pocketfinancer.ui.home.shouldShowBlockingSetupCard
import com.pocketfinancer.ui.navigation.Screen
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingActivity
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveEngineInspectorMappingTest {

    @Test
    fun bottomNavigation_standardizesOnThreeDirectionBTabs() {
        assertEquals(
            listOf(Screen.Home, Screen.Transactions, Screen.Settings),
            Screen.tabs
        )
        assertEquals(listOf("home", "transactions", "settings"), Screen.tabs.map { it.route })
        assertFalse(Screen.tabs.any { it.route.equals("insights", ignoreCase = true) })
    }

    @Test
    fun mapLiveEngineStages_mapsActiveManualStagesHonestly() {
        val prefilterStages = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.ManualRecent("run-1", "cand-1"),
                activeStageIndex = 0
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.LIVE,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT
            ),
            prefilterStages.map { it.status }
        )

        val decodeStages = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.ManualRecent("run-1", "cand-1"),
                activeStageIndex = 1
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.LIVE,
                LiveEngineStageStatus.WAIT
            ),
            decodeStages.map { it.status }
        )

        val persistStages = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.ManualRecent("run-1", "cand-1"),
                activeStageIndex = 3
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.LIVE
            ),
            persistStages.map { it.status }
        )
    }

    @Test
    fun mapLiveEngineStages_mapsAutomaticPromptPrepAndSettledStatuses() {
        val promptPrep = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.Automatic("claim-1", "cand-1"),
                activeStageIndex = 0,
                filterOutcome = SmsTelemetryFilterOutcome.PASSED
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.LIVE,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT
            ),
            promptPrep.map { it.status }
        )

        val automaticPersisting = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.Automatic("claim-1", "cand-1"),
                activeStageIndex = 2,
                phase = SmsPipelinePhase.FINISHING
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.LIVE
            ),
            automaticPersisting.map { it.status }
        )

        val settledSaved = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.ManualResult("cand-1"),
                phase = SmsPipelinePhase.COMPLETE,
                status = SmsTelemetryStatus.SAVED,
                activeStageIndex = 4
            )
        )
        assertEquals(
            List(4) { LiveEngineStageStatus.DONE },
            settledSaved.map { it.status }
        )

        val settledAlreadySaved = mapLiveEngineStages(
            telemetryModel(
                target = SmsProcessingTarget.ManualResult("cand-1"),
                phase = SmsPipelinePhase.COMPLETE,
                status = SmsTelemetryStatus.ALREADY_SAVED,
                activeStageIndex = 4
            )
        )
        assertEquals(
            listOf(
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.DONE
            ),
            settledAlreadySaved.map { it.status }
        )
    }

    @Test
    fun resolveActiveLiveEngineSummary_returnsNullWhenIdleAndResolvesActivePipelines() {
        assertNull(
            resolveActiveLiveEngineSummary(
                manualState = HomeSyncState(status = HomeSyncState.Status.IDLE),
                manualStartPending = false,
                historicalRunId = null,
                historicalActivity = null,
                historicalCancelling = false,
                historicalFinishing = false,
                historicalPreparingModel = false,
                automaticActivity = null
            )
        )

        val manualSummary = resolveActiveLiveEngineSummary(
            manualState = HomeSyncState(
                status = HomeSyncState.Status.SYNCING,
                activeRunId = "manual-run-1",
                queue = listOf(
                    SyncSmsItem("s1", "VM-HDFCBK", "Rs 500 debited", 1L, status = "synced"),
                    SyncSmsItem("s2", "AD-ICICIB", "Rs 1290 spent on Card XX9012", 2L, status = "syncing")
                ),
                currentIndex = 1,
                currentStageIndex = 1
            ),
            manualStartPending = false,
            historicalRunId = null,
            historicalActivity = null,
            historicalCancelling = false,
            historicalFinishing = false,
            historicalPreparingModel = false,
            automaticActivity = null
        )
        assertNotNull(manualSummary)
        assertEquals(SmsProcessingTarget.ManualRecent("manual-run-1", "s2"), manualSummary!!.target)
        assertEquals("AD-ICICIB", manualSummary.senderLabel)
        assertEquals("2/2 · Decoding", manualSummary.progressLabel)

        val historicalSummary = resolveActiveLiveEngineSummary(
            manualState = HomeSyncState(),
            manualStartPending = false,
            historicalRunId = "hist-1",
            historicalActivity = HistoricalSmsProcessingActivity(
                candidateKey = "hk-1",
                sender = "JD-SBIINB",
                body = "Debited Rs 899",
                date = 1L,
                position = 2,
                total = 5,
                stage = HistoricalSmsProcessingStage.PERSISTING
            ),
            historicalCancelling = false,
            historicalFinishing = false,
            historicalPreparingModel = false,
            automaticActivity = null
        )
        assertEquals(SmsProcessingTarget.Historical("hist-1", "hk-1"), historicalSummary?.target)
        assertEquals("2/5 · Persisting", historicalSummary?.progressLabel)

        val terminalAuto = AutomaticSmsProcessingActivity(
            owner = AutomaticSmsProcessingOwner("auto-1", "claim-1"),
            sender = "VM-HDFCBK",
            body = "Debited Rs 100",
            date = 1L,
            stage = AutomaticSmsProcessingStage.SAVED
        )
        assertNull(
            resolveActiveLiveEngineSummary(
                manualState = HomeSyncState(),
                manualStartPending = false,
                historicalRunId = null,
                historicalActivity = null,
                historicalCancelling = false,
                historicalFinishing = false,
                historicalPreparingModel = false,
                automaticActivity = terminalAuto
            )
        )
    }

    @Test
    fun shouldShowBlockingSetupCard_hidesHealthyIdleAndPreservesBlockingAttention() {
        val healthyIdle = HomeUiState(
            setupImportState = SetupImportState(
                status = SetupImportStatus.READY,
                modelPrepared = true,
                modelDownloadConfirmed = true
            )
        )
        assertFalse(shouldShowBlockingSetupCard(healthyIdle))

        val permissionBroken = healthyIdle.copy(
            setupImportState = healthyIdle.setupImportState.copy(
                status = SetupImportStatus.PERMISSION_NEEDED
            )
        )
        assertTrue(shouldShowBlockingSetupCard(permissionBroken))

        val modelUnprepared = healthyIdle.copy(
            setupImportState = healthyIdle.setupImportState.copy(modelPrepared = false)
        )
        assertTrue(shouldShowBlockingSetupCard(modelUnprepared))

        val recentError = healthyIdle.copy(
            setupImportState = healthyIdle.setupImportState.copy(
                actionableError = SetupActionableError("RECENT_FAILED", "Scan failed", "Retry")
            )
        )
        assertTrue(shouldShowBlockingSetupCard(recentError))
    }

    private fun telemetryModel(
        target: SmsProcessingTarget,
        phase: SmsPipelinePhase = SmsPipelinePhase.PROCESSING,
        status: SmsTelemetryStatus = SmsTelemetryStatus.ACTIVE,
        activeStageIndex: Int = 0,
        filterOutcome: SmsTelemetryFilterOutcome? = null
    ): SmsTelemetryUiModel = SmsTelemetryUiModel(
        target = target,
        content = SmsTelemetryContent.Candidate(
            candidateKey = target.candidateKey ?: "cand",
            source = SmsTelemetrySource.Available("VM-HDFCBK", "Rs 640 debited")
        ),
        phase = phase,
        status = status,
        activeStageIndex = activeStageIndex,
        jsonOutput = "",
        filterLogs = emptyList(),
        cacheLogs = emptyList(),
        slmPrompt = "",
        parsedOutput = "",
        performanceText = null,
        activeModelName = "Qwen3-0.6B-Q8_0.gguf",
        filterOutcome = filterOutcome,
        stopState = if (target is SmsProcessingTarget.Automatic) {
            SmsStopUiState.HIDDEN
        } else {
            SmsStopUiState.AVAILABLE
        }
    )
}
