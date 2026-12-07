package com.pocketfinancer.ui.home

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import com.pocketfinancer.pipeline.DailySyncDelayCalculator
import com.pocketfinancer.pipeline.SmsNotificationHelper
import com.pocketfinancer.pipeline.SmsProcessingMode
import com.pocketfinancer.setup.SetupImportStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the single WorkManager unique schedule for [SmsProcessingMode.DAILY_PROMPT].
 *
 * Reconciled on app startup, mode or schedule changes, and system time/timezone
 * changes; cancelled immediately on mode changes away from [SmsProcessingMode.DAILY_PROMPT]
 * and during local financial data erasure.
 */
@Singleton
class DailySyncPromptScheduler internal constructor(
    private val automaticProcessingPreferences: AutomaticProcessingPreferences,
    private val setupImportStore: SetupImportStore,
    private val isOnboardingCompleted: () -> Boolean,
    private val nowProvider: () -> ZonedDateTime,
    private val enqueuePromptWork: (delayMillis: Long, policy: ExistingWorkPolicy) -> Unit,
    private val cancelPromptWork: () -> Unit,
    private val cancelPromptNotification: () -> Unit
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        automaticProcessingPreferences: AutomaticProcessingPreferences,
        setupImportStore: SetupImportStore
    ) : this(
        automaticProcessingPreferences = automaticProcessingPreferences,
        setupImportStore = setupImportStore,
        isOnboardingCompleted = {
            context
                .getSharedPreferences(SetupImportStore.APP_SETTINGS, Context.MODE_PRIVATE)
                .getBoolean(SetupImportStore.KEY_ONBOARDING_COMPLETED, false)
        },
        nowProvider = { ZonedDateTime.now() },
        enqueuePromptWork = { delayMillis, policy ->
            val request = OneTimeWorkRequestBuilder<DailySyncPromptWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .addTag(WORK_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                policy,
                request
            )
        },
        cancelPromptWork = {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        },
        cancelPromptNotification = {
            SmsNotificationHelper.cancelDailySyncPromptNotification(context)
        }
    )

    fun reconcileSchedule(forceReplace: Boolean = false) {
        if (!shouldSchedule()) {
            cancel()
            return
        }
        val schedule = automaticProcessingPreferences.dailySchedule.value
        val delayMillis = DailySyncDelayCalculator.calculateDelayMillis(
            now = nowProvider(),
            schedule = schedule
        )
        val policy = if (forceReplace) {
            ExistingWorkPolicy.REPLACE
        } else {
            ExistingWorkPolicy.KEEP
        }
        runCatching {
            enqueuePromptWork(delayMillis, policy)
        }.onFailure { error ->
            Log.e(TAG, "Could not schedule daily sync prompt work", error)
        }
    }

    fun scheduleNextDay() {
        if (!shouldSchedule()) {
            cancel()
            return
        }
        val schedule = automaticProcessingPreferences.dailySchedule.value
        val delayMillis = DailySyncDelayCalculator.calculateNextDayDelayMillis(
            now = nowProvider(),
            schedule = schedule
        )
        runCatching {
            enqueuePromptWork(delayMillis, ExistingWorkPolicy.REPLACE)
        }.onFailure { error ->
            Log.e(TAG, "Could not reschedule next-day sync prompt work", error)
        }
    }

    fun cancel() {
        runCatching {
            cancelPromptWork()
        }.onFailure { error ->
            Log.w(TAG, "Could not cancel daily sync prompt work", error)
        }
        runCatching {
            cancelPromptNotification()
        }.onFailure { error ->
            Log.w(TAG, "Could not cancel daily sync prompt notification", error)
        }
    }

    private fun shouldSchedule(): Boolean =
        isOnboardingCompleted() &&
            !setupImportStore.isLocalFinancialErasePending() &&
            automaticProcessingPreferences.mode.value == SmsProcessingMode.DAILY_PROMPT

    companion object {
        private const val TAG = "DailySyncPromptScheduler"
        const val UNIQUE_WORK_NAME = "daily-sms-sync-prompt"
        const val WORK_TAG = "daily-sms-sync-prompt-tag"
    }
}
