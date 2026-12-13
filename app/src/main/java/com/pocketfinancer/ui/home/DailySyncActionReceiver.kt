package com.pocketfinancer.ui.home

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.pipeline.SmsNotificationHelper
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.onboarding.OnboardingRunGenerationStore
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Non-exported receiver for the daily sync prompt notification's "Sync Now" action.
 *
 * Validates action, shell unlock, and [OnboardingRunGenerationStore] generation,
 * cancels the prompt notification, reserves a manual sync run under the same
 * process-wide admission lock as [HomeViewModel.startSync], and starts
 * [SyncService].
 */
class DailySyncActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DailySyncActionReceiverEntryPoint {
        fun homeSyncManager(): HomeSyncManager
        fun onboardingSyncManager(): OnboardingSyncManager
        fun onboardingRunGenerationStore(): OnboardingRunGenerationStore
        fun setupImportStore(): SetupImportStore
        fun smsRepository(): SmsRepository
        fun alertSourcePreferences(): AlertSourcePreferences
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_SYNC_NOW) return
        val appContext = context.applicationContext
        val entryPoint = try {
            EntryPointAccessors.fromApplication(
                appContext,
                DailySyncActionReceiverEntryPoint::class.java
            )
        } catch (error: Exception) {
            Log.e(TAG, "Daily sync action dependency lookup failed", error)
            SmsNotificationHelper.cancelDailySyncPromptNotification(appContext)
            return
        }

        handleDailySyncAction(
            action = intent.action,
            isOnboardingCompleted = appContext
                .getSharedPreferences(SetupImportStore.APP_SETTINGS, Context.MODE_PRIVATE)
                .getBoolean(SetupImportStore.KEY_ONBOARDING_COMPLETED, false),
            generationIsCurrent = entryPoint.onboardingRunGenerationStore().isCurrent(intent),
            homeSyncManager = entryPoint.homeSyncManager(),
            onboardingSyncManager = entryPoint.onboardingSyncManager(),
            setupImportStore = entryPoint.setupImportStore(),
            smsRepository = entryPoint.smsRepository(),
            alertSourcePreferences = entryPoint.alertSourcePreferences(),
            cancelPromptNotification = {
                SmsNotificationHelper.cancelDailySyncPromptNotification(appContext)
            },
            startSyncService = { runId ->
                SyncService.start(appContext, runId)
            }
        )
    }

    companion object {
        private const val TAG = "DailySyncActionReceiver"
        const val ACTION_SYNC_NOW = "com.pocketfinancer.action.DAILY_SYNC_NOW"
        private const val REQUEST_CODE_SYNC_NOW = 20003

        fun syncNowIntent(context: Context, generation: Long): Intent =
            Intent(context, DailySyncActionReceiver::class.java).apply {
                action = ACTION_SYNC_NOW
                putExtra(OnboardingRunGenerationStore.EXTRA_RUN_GENERATION, generation)
            }

        fun syncNowPendingIntent(context: Context, generation: Long): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_SYNC_NOW,
                syncNowIntent(context, generation),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}

internal fun handleDailySyncAction(
    action: String?,
    isOnboardingCompleted: Boolean,
    generationIsCurrent: Boolean,
    homeSyncManager: HomeSyncManager,
    onboardingSyncManager: OnboardingSyncManager,
    setupImportStore: SetupImportStore,
    smsRepository: SmsRepository,
    cancelPromptNotification: () -> Unit,
    startSyncService: (runId: String) -> Unit,
    alertSourcePreferences: AlertSourcePreferences? = null
): Boolean {
    if (action != DailySyncActionReceiver.ACTION_SYNC_NOW) {
        return false
    }

    if (!isOnboardingCompleted || !generationIsCurrent) {
        cancelPromptNotification()
        return false
    }

    val smsEnabled = alertSourcePreferences?.bankSmsEnabled?.value ?: true
    var shouldCancelStalePrompt = false
    val runId = homeSyncManager.withSmsOperationStartBoundary {
        if (setupImportStore.isLocalFinancialErasePending()) {
            shouldCancelStalePrompt = true
            null
        } else if (
            onboardingSyncManager.syncState.value.isRunning ||
            manualSmsOperationIsRunning(
                state = homeSyncManager.syncState.value,
                startPending = homeSyncManager.manualOperationReservation.value != null
            ) ||
            !manualRecentSyncAvailable(setupImportStore.state.value.status)
        ) {
            null
        } else if (smsEnabled && !smsRepository.hasPermissions()) {
            setupImportStore.reconcilePermission(granted = false)
            null
        } else {
            homeSyncManager.tryReserveServiceStart()
        }
    }
    if (shouldCancelStalePrompt) {
        cancelPromptNotification()
    }
    if (runId == null) {
        return false
    }

    return try {
        startSyncService(runId)
        cancelPromptNotification()
        true
    } catch (error: IllegalStateException) {
        // Covers Android 12+ ForegroundServiceStartNotAllowedException (including
        // Android 15+ dataSync quota limits). Release the reservation and keep
        // ID=20003 visible so the user can tap the notification body to open the
        // app and run sync in the foreground.
        homeSyncManager.acknowledgeServiceStart(
            runId = runId,
            accepted = false
        )
        runCatching {
            Log.e("DailySyncActionReceiver", "Foreground service start not allowed from daily prompt", error)
        }
        false
    } catch (error: RuntimeException) {
        homeSyncManager.acknowledgeServiceStart(
            runId = runId,
            accepted = false
        )
        runCatching {
            Log.e("DailySyncActionReceiver", "Could not start SyncService from daily prompt", error)
        }
        false
    }
}
