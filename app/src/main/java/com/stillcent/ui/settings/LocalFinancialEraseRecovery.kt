package com.stillcent.ui.settings

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.stillcent.data.repository.ProcessingConfigurationRepository
import com.stillcent.data.repository.TransactionRepository
import com.stillcent.hardware.SlmTier
import com.stillcent.hardware.isPublishedModelArtifact
import com.stillcent.inference.SlmModelStorage
import com.stillcent.pipeline.AlertSourcePreferences
import com.stillcent.pipeline.AutomaticProcessingPreferences
import com.stillcent.pipeline.SmsWorkController
import com.stillcent.setup.SetupImportStore
import com.stillcent.ui.home.DailySyncPromptScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class LocalFinancialEraseRecoveryResult(
    val recovered: Boolean,
    val cleanupFailure: Throwable? = null
)

/**
 * Completes an erase whose durable begin commit survived process death.
 *
 * Startup calls this before selected-model restoration or encrypted-outbox
 * reconciliation. The persisted shell lock and generation already reject stale
 * service/worker starts; this process-local pause closes fresh scheduler
 * admission while the encrypted tables are cleared again idempotently.
 */
@Singleton
class LocalFinancialEraseRecovery internal constructor(
    private val setupImportStore: SetupImportStore,
    private val transactionRepository: TransactionRepository,
    private val processingConfigurationRepository: ProcessingConfigurationRepository,
    private val modelStorage: SlmModelStorage,
    private val smsWorkController: SmsWorkController,
    private val cancelFinancialNotifications: () -> Unit,
    private val cancelDailySyncPrompt: () -> Unit = {},
    private val resetAutomaticProcessing: suspend () -> Unit = {},
    private val resetAlertSourcePreferences: () -> Unit = {}
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        setupImportStore: SetupImportStore,
        transactionRepository: TransactionRepository,
        processingConfigurationRepository: ProcessingConfigurationRepository,
        modelStorage: SlmModelStorage,
        smsWorkController: SmsWorkController,
        dailySyncPromptScheduler: DailySyncPromptScheduler,
        automaticProcessingPreferences: AutomaticProcessingPreferences,
        alertSourcePreferences: AlertSourcePreferences
    ) : this(
        setupImportStore = setupImportStore,
        transactionRepository = transactionRepository,
        processingConfigurationRepository = processingConfigurationRepository,
        modelStorage = modelStorage,
        smsWorkController = smsWorkController,
        cancelFinancialNotifications = {
            NotificationManagerCompat.from(context).cancelAll()
        },
        cancelDailySyncPrompt = dailySyncPromptScheduler::cancel,
        resetAutomaticProcessing = automaticProcessingPreferences::resetToDefaults,
        resetAlertSourcePreferences = {
            alertSourcePreferences.bumpDeletionEpoch()
            alertSourcePreferences.resetForLocalErase()
        }
    )

    fun isRecoveryPending(): Boolean =
        setupImportStore.isLocalFinancialErasePending()

    suspend fun recoverIfNeeded(): LocalFinancialEraseRecoveryResult {
        if (!isRecoveryPending()) {
            return LocalFinancialEraseRecoveryResult(recovered = false)
        }

        val admissionPause = smsWorkController.pauseAdmissions()
        try {
            admissionPause.cancelPending()
            cancelDailySyncPrompt()
            val retainedModelPrepared = SlmTier.ALL_TIERS.any { tier ->
                isPublishedModelArtifact(modelStorage.modelFile(tier.modelFile))
            }
            val cleanupFailure = withContext(Dispatchers.IO) {
                runLocalFinancialEraseCriticalSection(
                    beginDurableErase = {
                        check(setupImportStore.isLocalFinancialErasePending()) {
                            "Local financial erase recovery marker disappeared"
                        }
                    },
                    onDurableEraseStarted = {},
                    clearEncryptedData = {
                        transactionRepository.clearDatabase()
                        processingConfigurationRepository.clear()
                        resetAutomaticProcessing()
                        resetAlertSourcePreferences()
                    },
                    cancelFinancialNotifications = cancelFinancialNotifications,
                    resetInMemoryState = {},
                    commitSetupReset = {
                        setupImportStore.finishLocalFinancialErase(
                            retainedModelPrepared = retainedModelPrepared
                        )
                    },
                    onCommitted = {}
                )
            }
            return LocalFinancialEraseRecoveryResult(
                recovered = true,
                cleanupFailure = cleanupFailure
            )
        } finally {
            withContext(NonCancellable) {
                admissionPause.release()
            }
        }
    }
}
