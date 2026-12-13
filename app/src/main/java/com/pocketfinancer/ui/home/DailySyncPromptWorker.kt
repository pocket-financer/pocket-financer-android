package com.pocketfinancer.ui.home

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.data.repository.SmsIngestionRepository
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import com.pocketfinancer.pipeline.PipelineService
import com.pocketfinancer.pipeline.SmsNotificationHelper
import com.pocketfinancer.pipeline.SmsProcessingMode
import com.pocketfinancer.pipeline.sms.SmsPrefilter
import com.pocketfinancer.setup.AdaptiveHistoryScanPolicy
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.onboarding.OnboardingRunGenerationStore
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException

/**
 * Scheduled daily check for unprocessed recent SMS alerts.
 *
 * Performs only lightweight discovery via [SmsRepository] and
 * [PipelineService.discoveryDisposition] without loading the on-device SLM.
 * Stays silent when zero eligible messages are found; otherwise posts a single
 * count-only prompt notification with a "Sync Now" action stamped with the
 * current [OnboardingRunGenerationStore] generation.
 */
class DailySyncPromptWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DailySyncPromptWorkerEntryPoint {
        fun automaticProcessingPreferences(): AutomaticProcessingPreferences
        fun setupImportStore(): SetupImportStore
        fun processingConfigurationRepository(): ProcessingConfigurationRepository
        fun smsRepository(): SmsRepository
        fun pipelineService(): PipelineService
        fun homeSyncManager(): HomeSyncManager
        fun onboardingSyncManager(): OnboardingSyncManager
        fun onboardingRunGenerationStore(): OnboardingRunGenerationStore
        fun dailySyncPromptScheduler(): DailySyncPromptScheduler
        fun alertSourcePreferences(): AlertSourcePreferences
        fun smsIngestionRepository(): SmsIngestionRepository
    }

    override suspend fun doWork(): Result {
        val entryPoint = try {
            EntryPointAccessors.fromApplication(
                applicationContext,
                DailySyncPromptWorkerEntryPoint::class.java
            )
        } catch (error: Exception) {
            Log.e(TAG, "Daily sync prompt worker dependency lookup failed", error)
            return if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.success()
            }
        }

        return executeDailySyncPromptCheck(
            isOnboardingCompleted = {
                applicationContext
                    .getSharedPreferences(SetupImportStore.APP_SETTINGS, Context.MODE_PRIVATE)
                    .getBoolean(SetupImportStore.KEY_ONBOARDING_COMPLETED, false)
            },
            automaticProcessingPreferences = entryPoint.automaticProcessingPreferences(),
            setupImportStore = entryPoint.setupImportStore(),
            processingConfigurationRepository = entryPoint.processingConfigurationRepository(),
            smsRepository = entryPoint.smsRepository(),
            pipelineService = entryPoint.pipelineService(),
            homeSyncManager = entryPoint.homeSyncManager(),
            onboardingSyncManager = entryPoint.onboardingSyncManager(),
            onboardingRunGenerationStore = entryPoint.onboardingRunGenerationStore(),
            dailySyncPromptScheduler = entryPoint.dailySyncPromptScheduler(),
            alertSourcePreferences = entryPoint.alertSourcePreferences(),
            smsIngestionRepository = entryPoint.smsIngestionRepository(),
            showPromptNotification = { eligibleCount, generation ->
                val pendingIntent = DailySyncActionReceiver.syncNowPendingIntent(
                    context = applicationContext,
                    generation = generation
                )
                SmsNotificationHelper.showDailySyncPromptNotification(
                    context = applicationContext,
                    eligibleCount = eligibleCount,
                    syncNowPendingIntent = pendingIntent
                )
            },
            cancelPromptNotification = {
                SmsNotificationHelper.cancelDailySyncPromptNotification(applicationContext)
            }
        )
    }

    private companion object {
        const val TAG = "DailySyncPromptWorker"
        const val MAX_RETRY_ATTEMPTS = 2
    }
}

internal suspend fun executeDailySyncPromptCheck(
    isOnboardingCompleted: () -> Boolean,
    automaticProcessingPreferences: AutomaticProcessingPreferences,
    setupImportStore: SetupImportStore,
    processingConfigurationRepository: ProcessingConfigurationRepository,
    smsRepository: SmsRepository,
    pipelineService: PipelineService,
    homeSyncManager: HomeSyncManager,
    onboardingSyncManager: OnboardingSyncManager,
    onboardingRunGenerationStore: OnboardingRunGenerationStore,
    dailySyncPromptScheduler: DailySyncPromptScheduler,
    showPromptNotification: (eligibleCount: Int, generation: Long) -> Unit,
    cancelPromptNotification: () -> Unit,
    nowMillis: () -> Long = { System.currentTimeMillis() },
    historyScanPolicy: AdaptiveHistoryScanPolicy = AdaptiveHistoryScanPolicy(),
    alertSourcePreferences: AlertSourcePreferences? = null,
    smsIngestionRepository: SmsIngestionRepository? = null
): androidx.work.ListenableWorker.Result {
    fun isScheduleOwned(): Boolean =
        isOnboardingCompleted() &&
            !setupImportStore.isLocalFinancialErasePending() &&
            automaticProcessingPreferences.mode.value == SmsProcessingMode.DAILY_PROMPT

    if (!isScheduleOwned()) {
        cancelPromptNotification()
        return androidx.work.ListenableWorker.Result.success()
    }

    val smsEnabled = alertSourcePreferences?.bankSmsEnabled?.value ?: true

    try {
        val setupState = setupImportStore.state.value
        val readyForDailyPrompt =
            manualRecentSyncAvailable(setupState.status) &&
                setupState.modelPrepared &&
                processingConfigurationRepository.confirmedPrimaryCurrency() != null &&
                (!smsEnabled || smsRepository.hasPermissions()) &&
                !onboardingSyncManager.syncState.value.isRunning &&
                !manualSmsOperationIsRunning(
                    state = homeSyncManager.syncState.value,
                    startPending = homeSyncManager.manualOperationReservation.value != null
                )

        if (!readyForDailyPrompt) {
            cancelPromptNotification()
            dailySyncPromptScheduler.scheduleNextDay()
            return androidx.work.ListenableWorker.Result.success()
        }

        val generationBeforeScan = onboardingRunGenerationStore.currentGeneration()
        val scanWindowDays = historyScanPolicy.firstWindowDays
        var eligibleCount = smsIngestionRepository?.pendingManualCandidates()?.size ?: 0
        if (smsEnabled) {
            val providerMaxDate = recentScanProviderMaxDate(
                state = setupState,
                scanWindowDays = scanWindowDays,
                nowMillis = nowMillis()
            )
            val rawMessages = smsRepository.fetchHistory(
                daysBack = scanWindowDays,
                limit = Int.MAX_VALUE,
                maxDate = providerMaxDate
            )
            for (message in rawMessages) {
                if (
                    SmsPrefilter.evaluate(message.body).passed &&
                    pipelineService.discoveryDisposition(message) ==
                    PipelineService.DiscoverySourceDisposition.PROCESS
                ) {
                    eligibleCount += 1
                }
            }
        }

        // Re-check ownership and generation after async inbox discovery so a
        // concurrent mode switch, permission revocation, or erase-all cannot
        // post a stale prompt.
        val stillEligibleToNotify = isScheduleOwned() &&
            onboardingRunGenerationStore.isCurrentGeneration(generationBeforeScan) &&
            (!smsEnabled || smsRepository.hasPermissions()) &&
            !onboardingSyncManager.syncState.value.isRunning &&
            !manualSmsOperationIsRunning(
                state = homeSyncManager.syncState.value,
                startPending = homeSyncManager.manualOperationReservation.value != null
            )

        if (!stillEligibleToNotify) {
            cancelPromptNotification()
            if (isScheduleOwned()) {
                dailySyncPromptScheduler.scheduleNextDay()
            }
            return androidx.work.ListenableWorker.Result.success()
        }

        if (eligibleCount > 0) {
            showPromptNotification(eligibleCount, generationBeforeScan)
        } else {
            cancelPromptNotification()
        }

        dailySyncPromptScheduler.scheduleNextDay()
        return androidx.work.ListenableWorker.Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (securityError: SecurityException) {
        runCatching {
            Log.w("DailySyncPromptWorker", "SMS permission unavailable during daily check", securityError)
        }
        cancelPromptNotification()
        if (isScheduleOwned()) {
            dailySyncPromptScheduler.scheduleNextDay()
        }
        return androidx.work.ListenableWorker.Result.success()
    } catch (error: Exception) {
        runCatching {
            Log.e("DailySyncPromptWorker", "Daily sync prompt check failed", error)
        }
        cancelPromptNotification()
        if (isScheduleOwned()) {
            dailySyncPromptScheduler.scheduleNextDay()
        }
        return androidx.work.ListenableWorker.Result.success()
    }
}
