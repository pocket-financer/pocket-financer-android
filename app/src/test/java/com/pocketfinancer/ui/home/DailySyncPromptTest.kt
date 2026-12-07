package com.pocketfinancer.ui.home

import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import com.pocketfinancer.pipeline.DailySyncSchedule
import com.pocketfinancer.pipeline.PipelineService
import com.pocketfinancer.pipeline.SmsProcessingMode
import com.pocketfinancer.setup.FakeSharedPreferences
import com.pocketfinancer.setup.SetupImportState
import com.pocketfinancer.setup.SetupImportStatus
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsReader
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.onboarding.OnboardingRunGenerationStore
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailySyncPromptTest {

    // ─── DailySyncPromptScheduler ───────────────────────────────────────────

    @Test
    fun `scheduler enqueues work with KEEP by default and REPLACE when forceReplace is true`() {
        val modeFlow = MutableStateFlow(SmsProcessingMode.DAILY_PROMPT)
        val scheduleFlow = MutableStateFlow(DailySyncSchedule(hour = 21, minute = 0))
        val prefs = mockk<AutomaticProcessingPreferences>()
        every { prefs.mode } returns modeFlow
        every { prefs.dailySchedule } returns scheduleFlow

        val setupStore = mockk<SetupImportStore>()
        every { setupStore.isLocalFinancialErasePending() } returns false

        val enqueued = mutableListOf<Pair<Long, ExistingWorkPolicy>>()
        var workCancelled = 0
        var notificationCancelled = 0
        val now = ZonedDateTime.of(2026, 6, 15, 19, 0, 0, 0, ZoneId.of("UTC"))

        val scheduler = DailySyncPromptScheduler(
            automaticProcessingPreferences = prefs,
            setupImportStore = setupStore,
            isOnboardingCompleted = { true },
            nowProvider = { now },
            enqueuePromptWork = { delay, policy -> enqueued += delay to policy },
            cancelPromptWork = { workCancelled += 1 },
            cancelPromptNotification = { notificationCancelled += 1 }
        )

        scheduler.reconcileSchedule()
        scheduler.reconcileSchedule(forceReplace = true)

        assertEquals(
            listOf(
                2 * 3_600_000L to ExistingWorkPolicy.KEEP,
                2 * 3_600_000L to ExistingWorkPolicy.REPLACE
            ),
            enqueued
        )
        assertEquals(0, workCancelled)
        assertEquals(0, notificationCancelled)
    }

    @Test
    fun `scheduler scheduleNextDay after midnight Doze deferral schedules today with REPLACE`() {
        val modeFlow = MutableStateFlow(SmsProcessingMode.DAILY_PROMPT)
        val scheduleFlow = MutableStateFlow(DailySyncSchedule(hour = 21, minute = 0))
        val prefs = mockk<AutomaticProcessingPreferences>()
        every { prefs.mode } returns modeFlow
        every { prefs.dailySchedule } returns scheduleFlow

        val setupStore = mockk<SetupImportStore>()
        every { setupStore.isLocalFinancialErasePending() } returns false

        val enqueued = mutableListOf<Pair<Long, ExistingWorkPolicy>>()
        val afterMidnight = ZonedDateTime.of(2026, 6, 16, 0, 5, 0, 0, ZoneId.of("UTC"))

        val scheduler = DailySyncPromptScheduler(
            automaticProcessingPreferences = prefs,
            setupImportStore = setupStore,
            isOnboardingCompleted = { true },
            nowProvider = { afterMidnight },
            enqueuePromptWork = { delay, policy -> enqueued += delay to policy },
            cancelPromptWork = {},
            cancelPromptNotification = {}
        )

        scheduler.scheduleNextDay()

        assertEquals(
            listOf((20 * 3_600_000L + 55 * 60_000L) to ExistingWorkPolicy.REPLACE),
            enqueued
        )
    }

    @Test
    fun `scheduler cancels work and notification when mode is not DAILY_PROMPT or erase pending`() {
        val modeFlow = MutableStateFlow(SmsProcessingMode.MANUAL)
        val scheduleFlow = MutableStateFlow(DailySyncSchedule(hour = 21, minute = 0))
        val prefs = mockk<AutomaticProcessingPreferences>()
        every { prefs.mode } returns modeFlow
        every { prefs.dailySchedule } returns scheduleFlow

        val setupStore = mockk<SetupImportStore>()
        every { setupStore.isLocalFinancialErasePending() } returns false

        val enqueued = mutableListOf<Pair<Long, ExistingWorkPolicy>>()
        var workCancelled = 0
        var notificationCancelled = 0
        val now = ZonedDateTime.of(2026, 6, 15, 19, 0, 0, 0, ZoneId.of("UTC"))

        val scheduler = DailySyncPromptScheduler(
            automaticProcessingPreferences = prefs,
            setupImportStore = setupStore,
            isOnboardingCompleted = { true },
            nowProvider = { now },
            enqueuePromptWork = { delay, policy -> enqueued += delay to policy },
            cancelPromptWork = { workCancelled += 1 },
            cancelPromptNotification = { notificationCancelled += 1 }
        )

        scheduler.reconcileSchedule()
        assertTrue(enqueued.isEmpty())
        assertEquals(1, workCancelled)
        assertEquals(1, notificationCancelled)

        modeFlow.value = SmsProcessingMode.INSTANT
        scheduler.reconcileSchedule()
        assertTrue(enqueued.isEmpty())
        assertEquals(2, workCancelled)

        modeFlow.value = SmsProcessingMode.DAILY_PROMPT
        every { setupStore.isLocalFinancialErasePending() } returns true
        scheduler.reconcileSchedule()
        assertTrue(enqueued.isEmpty())
        assertEquals(3, workCancelled)
    }

    // ─── DailySyncPromptWorker (executeDailySyncPromptCheck) ────────────────

    @Test
    fun `worker exits cleanly without fetching or rescheduling when mode is not DAILY_PROMPT`() =
        runTest {
            val env = WorkerEnv(mode = SmsProcessingMode.MANUAL)

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, env.promptCancelledCount)
            assertTrue(env.postedPrompts.isEmpty())
            verify(exactly = 0) { env.smsRepository.fetchHistory(any(), any(), any()) }
            verify(exactly = 0) { env.scheduler.scheduleNextDay() }
        }

    @Test
    fun `worker exits cleanly without fetching or rescheduling when onboarding is incomplete`() =
        runTest {
            val env = WorkerEnv(onboardingCompleted = false)

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, env.promptCancelledCount)
            assertTrue(env.postedPrompts.isEmpty())
            verify(exactly = 0) { env.smsRepository.fetchHistory(any(), any(), any()) }
            verify(exactly = 0) { env.scheduler.scheduleNextDay() }
        }

    @Test
    fun `worker reschedules next day without fetching when SMS permission is missing`() =
        runTest {
            val env = WorkerEnv(hasSmsPermissions = false)

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, env.promptCancelledCount)
            assertTrue(env.postedPrompts.isEmpty())
            verify(exactly = 0) { env.smsRepository.fetchHistory(any(), any(), any()) }
            verify(exactly = 1) { env.scheduler.scheduleNextDay() }
        }

    @Test
    fun `worker reschedules next day without fetching when currency unconfirmed or model not prepared`() =
        runTest {
            val noCurrency = WorkerEnv(confirmedCurrency = null)
            assertEquals(ListenableWorker.Result.success(), noCurrency.run())
            assertTrue(noCurrency.postedPrompts.isEmpty())
            verify(exactly = 0) { noCurrency.smsRepository.fetchHistory(any(), any(), any()) }
            verify(exactly = 1) { noCurrency.scheduler.scheduleNextDay() }

            val noModel = WorkerEnv(modelPrepared = false)
            assertEquals(ListenableWorker.Result.success(), noModel.run())
            assertTrue(noModel.postedPrompts.isEmpty())
            verify(exactly = 0) { noModel.smsRepository.fetchHistory(any(), any(), any()) }
            verify(exactly = 1) { noModel.scheduler.scheduleNextDay() }
        }

    @Test
    fun `worker stays silent and cancels stale prompt when zero messages are eligible`() =
        runTest {
            val sms1 = syntheticSms(id = "101", body = "Your OTP is 123456")
            val sms2 = syntheticSms(id = "102", body = "Rs 400 debited at Test Cafe")
            val env = WorkerEnv(inboxMessages = listOf(sms1, sms2))
            coEvery { env.pipelineService.discoveryDisposition(sms1) } returns
                PipelineService.DiscoverySourceDisposition.TOMBSTONED
            coEvery { env.pipelineService.discoveryDisposition(sms2) } returns
                PipelineService.DiscoverySourceDisposition.ALREADY_SAVED

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(env.postedPrompts.isEmpty())
            assertEquals(1, env.promptCancelledCount)
            verify(exactly = 1) { env.scheduler.scheduleNextDay() }
        }

    @Test
    fun `worker excludes OTP delivery and personal SMS via prefilter and stays silent when none are eligible`() =
        runTest {
            val otp = syntheticSms(id = "111", body = "Your OTP is 482910. Do not share.")
            val delivery = syntheticSms(id = "112", body = "Your package #9921 is out for delivery today.")
            val personal = syntheticSms(id = "113", body = "Hey, see you at 7pm!")
            val env = WorkerEnv(inboxMessages = listOf(otp, delivery, personal))

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(env.postedPrompts.isEmpty())
            assertEquals(1, env.promptCancelledCount)
            verify(exactly = 1) { env.scheduler.scheduleNextDay() }
            coVerify(exactly = 0) { env.pipelineService.discoveryDisposition(any()) }
        }

    @Test
    fun `worker posts count-only prompt stamped with current generation when eligible messages exist`() =
        runTest {
            val sms1 = syntheticSms(id = "201", body = "Rs 250 debited at Bakery One")
            val sms2 = syntheticSms(id = "202", body = "Rs 999 debited at Market Two")
            val sms3 = syntheticSms(id = "203", body = "Rs 150 debited at Already Saved Cafe")
            val sms4 = syntheticSms(id = "204", body = "Your OTP is 482910. Do not share.")
            val env = WorkerEnv(
                inboxMessages = listOf(sms1, sms2, sms3, sms4),
                runGeneration = 7L
            )
            coEvery { env.pipelineService.discoveryDisposition(sms1) } returns
                PipelineService.DiscoverySourceDisposition.PROCESS
            coEvery { env.pipelineService.discoveryDisposition(sms2) } returns
                PipelineService.DiscoverySourceDisposition.PROCESS
            coEvery { env.pipelineService.discoveryDisposition(sms3) } returns
                PipelineService.DiscoverySourceDisposition.ALREADY_SAVED

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf(2 to 7L), env.postedPrompts)
            assertEquals(0, env.promptCancelledCount)
            verify(exactly = 1) { env.scheduler.scheduleNextDay() }
            coVerify(exactly = 3) {
                env.pipelineService.discoveryDisposition(any())
            }
            confirmVerified(env.pipelineService)
        }

    @Test
    fun `worker suppresses prompt if mode switches away during inbox scan`() =
        runTest {
            val sms = syntheticSms(id = "301", body = "Rs 100 debited at Test Shop")
            val env = WorkerEnv(inboxMessages = listOf(sms))
            coEvery { env.pipelineService.discoveryDisposition(sms) } coAnswers {
                env.modeFlow.value = SmsProcessingMode.MANUAL
                PipelineService.DiscoverySourceDisposition.PROCESS
            }

            val result = env.run()

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(env.postedPrompts.isEmpty())
            assertEquals(1, env.promptCancelledCount)
            verify(exactly = 0) { env.scheduler.scheduleNextDay() }
        }

    // ─── DailySyncActionReceiver (handleDailySyncAction) ────────────────────

    @Test
    fun `action receiver rejects wrong action without cancelling notification or starting sync`() {
        val env = ActionEnv()

        val started = env.invoke(action = "com.pocketfinancer.action.UNRELATED")

        assertFalse(started)
        assertEquals(0, env.cancelledPromptCount)
        assertTrue(env.startedRunIds.isEmpty())
    }

    @Test
    fun `action receiver cancels notification and rejects stale generation or incomplete onboarding`() {
        val staleGen = ActionEnv()
        assertFalse(staleGen.invoke(generationIsCurrent = false))
        assertEquals(1, staleGen.cancelledPromptCount)
        assertTrue(staleGen.startedRunIds.isEmpty())

        val incompleteOnboarding = ActionEnv()
        assertFalse(incompleteOnboarding.invoke(isOnboardingCompleted = false))
        assertEquals(1, incompleteOnboarding.cancelledPromptCount)
        assertTrue(incompleteOnboarding.startedRunIds.isEmpty())
    }

    @Test
    fun `action receiver reconciles missing SMS permission without cancelling prompt notification`() {
        val env = ActionEnv(hasSmsPermissions = false)

        val started = env.invoke()

        assertFalse(started)
        assertEquals(0, env.cancelledPromptCount)
        assertTrue(env.startedRunIds.isEmpty())
        verify(exactly = 1) { env.setupImportStore.reconcilePermission(granted = false) }
    }

    @Test
    fun `action receiver keeps prompt notification when another sync is already running`() {
        val env = ActionEnv(manualSyncRunning = true)

        val started = env.invoke()

        assertFalse(started)
        assertEquals(0, env.cancelledPromptCount)
        assertTrue(env.startedRunIds.isEmpty())
    }

    @Test
    fun `action receiver cancels stale prompt notification when erase is pending`() {
        val env = ActionEnv(erasePending = true)

        val started = env.invoke()

        assertFalse(started)
        assertEquals(1, env.cancelledPromptCount)
        assertTrue(env.startedRunIds.isEmpty())
    }

    @Test
    fun `action receiver reserves run starts SyncService and cancels prompt when valid`() {
        val env = ActionEnv(reservedRunId = "run-daily-123")

        val started = env.invoke()

        assertTrue(started)
        assertEquals(1, env.cancelledPromptCount)
        assertEquals(listOf("run-daily-123"), env.startedRunIds)
    }

    @Test
    fun `action receiver releases reservation and preserves prompt when SyncService start throws`() {
        val env = ActionEnv(
            reservedRunId = "run-daily-fail",
            failServiceStart = true
        )

        val started = env.invoke()

        assertFalse(started)
        assertEquals(0, env.cancelledPromptCount)
        verify(exactly = 1) {
            env.homeSyncManager.acknowledgeServiceStart(
                runId = "run-daily-fail",
                accepted = false
            )
        }
    }

    private fun syntheticSms(id: String, body: String) = SmsReader.SmsMessage(
        address = "TEST-BANK",
        body = body,
        date = 1_750_000_000_000L,
        type = 1,
        providerMessageId = id,
        sourceTimestamp = 1_750_000_000_000L
    )

    private class WorkerEnv(
        mode: SmsProcessingMode = SmsProcessingMode.DAILY_PROMPT,
        private val onboardingCompleted: Boolean = true,
        erasePending: Boolean = false,
        setupStatus: SetupImportStatus = SetupImportStatus.READY,
        modelPrepared: Boolean = true,
        confirmedCurrency: String? = "INR",
        hasSmsPermissions: Boolean = true,
        inboxMessages: List<SmsReader.SmsMessage> = emptyList(),
        runGeneration: Long = 3L
    ) {
        val modeFlow = MutableStateFlow(mode)
        val prefs = mockk<AutomaticProcessingPreferences>().apply {
            every { this@apply.mode } returns modeFlow
        }
        val setupImportStore = mockk<SetupImportStore>().apply {
            every { isLocalFinancialErasePending() } returns erasePending
            every { state } returns MutableStateFlow(
                SetupImportState(
                    status = setupStatus,
                    modelPrepared = modelPrepared
                )
            )
        }
        val configRepo = mockk<ProcessingConfigurationRepository>().apply {
            every { confirmedPrimaryCurrency() } returns confirmedCurrency
        }
        val smsRepository = mockk<SmsRepository>().apply {
            every { hasPermissions() } returns hasSmsPermissions
            every { fetchHistory(any(), any(), any()) } returns inboxMessages
        }
        val pipelineService = mockk<PipelineService>()
        val homeSyncManager = mockk<HomeSyncManager>().apply {
            every { syncState } returns MutableStateFlow(HomeSyncState())
            every { manualOperationReservation } returns MutableStateFlow(null)
        }
        val onboardingSyncManager = mockk<OnboardingSyncManager>().apply {
            every { syncState } returns MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState()
            )
        }
        val runGenerationStore = OnboardingRunGenerationStore(
            FakeSharedPreferences(
                mapOf(OnboardingRunGenerationStore.PREFERENCE_KEY to runGeneration)
            ).preferences
        )
        val scheduler = mockk<DailySyncPromptScheduler>(relaxed = true)
        val postedPrompts = mutableListOf<Pair<Int, Long>>()
        var promptCancelledCount = 0

        suspend fun run(): ListenableWorker.Result = executeDailySyncPromptCheck(
            isOnboardingCompleted = { onboardingCompleted },
            automaticProcessingPreferences = prefs,
            setupImportStore = setupImportStore,
            processingConfigurationRepository = configRepo,
            smsRepository = smsRepository,
            pipelineService = pipelineService,
            homeSyncManager = homeSyncManager,
            onboardingSyncManager = onboardingSyncManager,
            onboardingRunGenerationStore = runGenerationStore,
            dailySyncPromptScheduler = scheduler,
            showPromptNotification = { count, gen -> postedPrompts += count to gen },
            cancelPromptNotification = { promptCancelledCount += 1 },
            nowMillis = { 1_750_000_000_000L }
        )
    }

    private class ActionEnv(
        hasSmsPermissions: Boolean = true,
        setupStatus: SetupImportStatus = SetupImportStatus.READY,
        reservedRunId: String? = "run-1",
        manualSyncRunning: Boolean = false,
        erasePending: Boolean = false,
        private val failServiceStart: Boolean = false
    ) {
        val homeSyncManager = mockk<HomeSyncManager>(relaxed = true).apply {
            every { syncState } returns MutableStateFlow(
                HomeSyncState(
                    status = if (manualSyncRunning) {
                        HomeSyncState.Status.SYNCING
                    } else {
                        HomeSyncState.Status.IDLE
                    }
                )
            )
            every { manualOperationReservation } returns MutableStateFlow(null)
            every { withSmsOperationStartBoundary<String?>(any()) } answers {
                firstArg<() -> String?>().invoke()
            }
            every { tryReserveServiceStart() } returns reservedRunId
        }
        val onboardingSyncManager = mockk<OnboardingSyncManager>().apply {
            every { syncState } returns MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState()
            )
        }
        val setupImportStore = mockk<SetupImportStore>(relaxed = true).apply {
            every { isLocalFinancialErasePending() } returns erasePending
            every { state } returns MutableStateFlow(
                SetupImportState(status = setupStatus, modelPrepared = true)
            )
        }
        val smsRepository = mockk<SmsRepository>().apply {
            every { hasPermissions() } returns hasSmsPermissions
        }
        var cancelledPromptCount = 0
        val startedRunIds = mutableListOf<String>()

        fun invoke(
            action: String? = DailySyncActionReceiver.ACTION_SYNC_NOW,
            isOnboardingCompleted: Boolean = true,
            generationIsCurrent: Boolean = true
        ): Boolean = handleDailySyncAction(
            action = action,
            isOnboardingCompleted = isOnboardingCompleted,
            generationIsCurrent = generationIsCurrent,
            homeSyncManager = homeSyncManager,
            onboardingSyncManager = onboardingSyncManager,
            setupImportStore = setupImportStore,
            smsRepository = smsRepository,
            cancelPromptNotification = { cancelledPromptCount += 1 },
            startSyncService = { runId ->
                if (failServiceStart) {
                    throw IllegalStateException("Foreground service start denied")
                }
                startedRunIds += runId
            }
        )
    }
}
