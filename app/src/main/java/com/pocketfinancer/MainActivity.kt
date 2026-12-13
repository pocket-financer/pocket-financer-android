package com.pocketfinancer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.pipeline.SmsNotificationHelper
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.PocketFinancerRoot
import com.pocketfinancer.ui.home.HomeSyncManager
import com.pocketfinancer.ui.home.SyncService
import com.pocketfinancer.ui.home.manualRecentSyncAvailable
import com.pocketfinancer.ui.home.manualSmsOperationIsRunning
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import com.pocketfinancer.ui.theme.AppearancePreferences
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var appearancePreferences: AppearancePreferences

    @Inject
    lateinit var homeSyncManager: HomeSyncManager

    @Inject
    lateinit var onboardingSyncManager: OnboardingSyncManager

    @Inject
    lateinit var setupImportStore: SetupImportStore

    @Inject
    lateinit var smsRepository: SmsRepository

    @Inject
    lateinit var alertSourcePreferences: AlertSourcePreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleDailySyncIntent(intent)
        enableEdgeToEdge()
        setContent {
            val appearanceMode by appearancePreferences.appearanceMode.collectAsStateWithLifecycle()
            val darkTheme = appearanceMode.resolveDarkTheme(isSystemInDarkTheme())

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
                onDispose {}
            }

            PocketFinancerRoot(appearanceMode = appearanceMode)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDailySyncIntent(intent)
    }

    private fun handleDailySyncIntent(launchIntent: Intent?) {
        if (launchIntent == null) return
        val shouldStartDailySync = launchIntent.getBooleanExtra(
            SmsNotificationHelper.EXTRA_START_DAILY_SYNC,
            false
        )
        if (!shouldStartDailySync) return
        launchIntent.removeExtra(SmsNotificationHelper.EXTRA_START_DAILY_SYNC)

        val appContext = applicationContext
        val isOnboardingCompleted = appContext
            .getSharedPreferences(SetupImportStore.APP_SETTINGS, Context.MODE_PRIVATE)
            .getBoolean(SetupImportStore.KEY_ONBOARDING_COMPLETED, false)

        handleDailySyncLaunchIntent(
            shouldStartDailySync = true,
            isOnboardingCompleted = isOnboardingCompleted,
            homeSyncManager = homeSyncManager,
            onboardingSyncManager = onboardingSyncManager,
            setupImportStore = setupImportStore,
            smsRepository = smsRepository,
            alertSourcePreferences = alertSourcePreferences,
            cancelPromptNotification = {
                SmsNotificationHelper.cancelDailySyncPromptNotification(appContext)
            },
            startSyncService = { runId ->
                SyncService.start(appContext, runId)
            }
        )
    }
}

internal fun handleDailySyncLaunchIntent(
    shouldStartDailySync: Boolean,
    isOnboardingCompleted: Boolean,
    homeSyncManager: HomeSyncManager,
    onboardingSyncManager: OnboardingSyncManager,
    setupImportStore: SetupImportStore,
    smsRepository: SmsRepository,
    cancelPromptNotification: () -> Unit,
    startSyncService: (runId: String) -> Unit,
    alertSourcePreferences: AlertSourcePreferences? = null
): Boolean {
    if (!shouldStartDailySync) return false

    cancelPromptNotification()

    if (!isOnboardingCompleted) return false

    val smsEnabled = alertSourcePreferences?.bankSmsEnabled?.value ?: true
    val runId = homeSyncManager.withSmsOperationStartBoundary {
        if (
            setupImportStore.isLocalFinancialErasePending() ||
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
    } ?: return false

    return try {
        startSyncService(runId)
        true
    } catch (error: RuntimeException) {
        homeSyncManager.acknowledgeServiceStart(
            runId = runId,
            accepted = false
        )
        runCatching {
            Log.e("MainActivity", "Could not start SyncService from daily prompt tap", error)
        }
        false
    }
}
