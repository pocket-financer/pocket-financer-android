package com.stillcent

import android.app.Application
import android.content.Context
import android.util.Log
import com.stillcent.hardware.DeviceCapabilities
import com.stillcent.hardware.SlmTier
import com.stillcent.hardware.isPublishedModelArtifact
import com.stillcent.inference.SlmModelStorage
import com.stillcent.data.repository.SmsProcessingStore
import com.stillcent.pipeline.SmsNotificationHelper
import com.stillcent.setup.SetupImportStore
import com.stillcent.sms.SmsWorkScheduler
import com.stillcent.ui.home.DailySyncPromptScheduler
import com.stillcent.ui.settings.LocalFinancialEraseRecovery
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@HiltAndroidApp
class StillCentApp : Application() {
    @Inject
    lateinit var selectedModelResidency: SelectedModelResidency

    @Inject
    lateinit var modelStorage: SlmModelStorage

    @Inject
    lateinit var deviceCapabilities: DeviceCapabilities

    @Inject
    lateinit var smsWorkScheduler: SmsWorkScheduler

    @Inject
    lateinit var localFinancialEraseRecovery: LocalFinancialEraseRecovery

    @Inject
    lateinit var setupImportStore: SetupImportStore

    @Inject
    lateinit var smsProcessingStore: SmsProcessingStore

    @Inject
    lateinit var dailySyncPromptScheduler: DailySyncPromptScheduler

    private val applicationScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        SmsNotificationHelper.ensureChannels(this)
        recoverInterruptedLocalFinancialErase()
        if (!localFinancialEraseRecovery.isRecoveryPending()) {
            reconcileSetupModelAvailability()
            restoreSelectedModelPin()
            reconcileEncryptedSmsOutbox()
            dailySyncPromptScheduler.reconcileSchedule(forceReplace = false)
        } else {
            Log.e(
                TAG,
                "Local financial erase recovery is still pending; startup work remains locked"
            )
        }
    }

    /**
     * A pending erase has already durably locked the shell and advanced the
     * service generation. Finish it before UI, model restoration, or encrypted
     * outbox reconciliation can observe the new process.
     */
    private fun recoverInterruptedLocalFinancialErase() {
        if (!localFinancialEraseRecovery.isRecoveryPending()) return
        try {
            val result = runBlocking(Dispatchers.IO) {
                localFinancialEraseRecovery.recoverIfNeeded()
            }
            result.cleanupFailure?.let { failure ->
                Log.e(
                    TAG,
                    "Recovered local financial erase with ancillary cleanup failure",
                    failure
                )
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not complete interrupted local financial erase", error)
        }
    }

    private fun reconcileSetupModelAvailability() {
        val hasPublishedModel = SlmTier.ALL_TIERS.any { tier ->
            isPublishedModelArtifact(modelStorage.modelFile(tier.modelFile))
        }
        setupImportStore.reconcileModelAvailability(hasPublishedModel)
    }

    private fun reconcileEncryptedSmsOutbox() {
        applicationScope.launch {
            try {
                smsProcessingStore.recoverExpiredOperations()
                smsWorkScheduler.reconcilePendingAutomaticWork()
            } catch (error: Exception) {
                Log.e(TAG, "Could not reconcile encrypted SMS work", error)
            }
        }
    }

    /**
     * Runtime leases are intentionally in-memory, so process death clears them.
     * Recreate the persisted user-selection pin from the exact downloaded
     * artifact before any UI, service, or WorkManager entry point needs it.
     */
    private fun restoreSelectedModelPin() {
        val preferences = getSharedPreferences(APP_SETTINGS, Context.MODE_PRIVATE)
        if (!preferences.getBoolean(ONBOARDING_COMPLETED, false)) return
        val selectedId = preferences
            .getString(SELECTED_SLM_ID, null)
            ?: return
        val tier = SlmTier.ALL_TIERS.find { it.id == selectedId } ?: return
        val file = modelStorage.modelFile(tier.modelFile)
        if (!isPublishedModelArtifact(file)) return

        try {
            val spec = tier.toModelSpec(modelStorage, deviceCapabilities.assessDevice())
            selectedModelResidency.restore(spec)
        } catch (error: Exception) {
            Log.e(TAG, "Could not prepare selected-model residency restore", error)
        }
    }

    private companion object {
        const val TAG = "StillCentApp"
        const val APP_SETTINGS = ".app_settings"
        const val ONBOARDING_COMPLETED = "onboarding_completed"
        const val SELECTED_SLM_ID = "selected_slm_id"
    }
}
