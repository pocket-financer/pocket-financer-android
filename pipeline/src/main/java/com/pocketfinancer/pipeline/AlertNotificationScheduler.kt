package com.pocketfinancer.pipeline

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.pocketfinancer.data.model.SmsCandidateOrigin
import com.pocketfinancer.data.repository.SmsIngestionRepository
import com.pocketfinancer.pipeline.sms.SmsPrefilter
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates prefiltering, encrypted candidate persistence, and WorkManager handoff for
 * notification-originated alerts without holding any [com.pocketfinancer.inference.SlmRuntime]
 * lease during intake.
 */
@Singleton
class AlertNotificationScheduler @Inject internal constructor(
    @ApplicationContext private val context: Context,
    private val admissionGate: SmsWorkAdmissionGate,
    private val ingestionRepository: SmsIngestionRepository,
    private val automaticProcessingPreferences: AutomaticProcessingPreferences,
    private val alertSourcePreferences: AlertSourcePreferences
) {
    sealed interface ScheduleOutcome {
        data object Ignored : ScheduleOutcome
        data class Prefiltered(val reason: String) : ScheduleOutcome
        data class AlreadySaved(val transactionId: String) : ScheduleOutcome
        data class DeferredUntilSync(val candidateKey: String) : ScheduleOutcome
        data class ScheduledInstant(val candidateKey: String) : ScheduleOutcome
        data object BlockedByMaintenance : ScheduleOutcome
    }

    /**
     * Evaluates [SmsPrefilter] before acquiring any durable lock or SLM lease.
     * In [SmsProcessingMode.INSTANT] (after onboarding completes), admits the candidate and
     * enqueues [SmsParserWorker]; in [SmsProcessingMode.DAILY_PROMPT] and
     * [SmsProcessingMode.MANUAL], stores the candidate in encrypted `queued_sms_candidates`
     * with [SmsCandidateOrigin.MANUAL] without loading the GGUF model.
     */
    suspend fun ingestNotificationCandidate(
        candidate: SmsIngestionRepository.NewCandidate,
        deletionEpochAtStart: Long,
        forceManualSyncOnly: Boolean = false
    ): ScheduleOutcome {
        if (!alertSourcePreferences.appNotificationsEnabled.value ||
            alertSourcePreferences.isEraseInProgress() ||
            alertSourcePreferences.currentDeletionEpoch() != deletionEpochAtStart
        ) {
            return ScheduleOutcome.Ignored
        }

        val prefilter = SmsPrefilter.evaluate(candidate.rawMessage)
        if (prefilter.excluded) {
            return ScheduleOutcome.Prefiltered(prefilter.reason)
        }

        return automaticProcessingPreferences.withConsistencyBoundary { instantEnabled ->
            if (!alertSourcePreferences.appNotificationsEnabled.value ||
                alertSourcePreferences.isEraseInProgress() ||
                alertSourcePreferences.currentDeletionEpoch() != deletionEpochAtStart
            ) {
                return@withConsistencyBoundary ScheduleOutcome.Ignored
            }

            val runInstant =
                !forceManualSyncOnly &&
                    instantEnabled &&
                    alertSourcePreferences.isOnboardingCompleted()

            val targetOrigin = if (runInstant) {
                SmsCandidateOrigin.AUTOMATIC
            } else {
                SmsCandidateOrigin.MANUAL
            }

            val admission = ingestionRepository.admit(candidate.copy(origin = targetOrigin))
            if (admission is SmsIngestionRepository.AdmissionResult.AlreadySaved) {
                return@withConsistencyBoundary ScheduleOutcome.AlreadySaved(admission.transactionId)
            }

            if (alertSourcePreferences.isEraseInProgress() ||
                alertSourcePreferences.currentDeletionEpoch() != deletionEpochAtStart
            ) {
                if (runInstant) {
                    ingestionRepository.discardTerminal(admission.candidateKey)
                }
                return@withConsistencyBoundary ScheduleOutcome.Ignored
            }

            if (!runInstant) {
                return@withConsistencyBoundary ScheduleOutcome.DeferredUntilSync(admission.candidateKey)
            }

            val request = OneTimeWorkRequestBuilder<SmsParserWorker>()
                .setInputData(
                    workDataOf(SmsParserWorker.KEY_CANDIDATE_KEY to admission.candidateKey)
                )
                .addTag(SmsParserWorker.WORK_TAG)
                .build()
            val enqueued = admissionGate.enqueueIfOpen {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    SmsParserWorker.uniqueWorkName(admission.candidateKey),
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
            if (!enqueued) {
                ingestionRepository.discardPendingAutomatic()
                ScheduleOutcome.BlockedByMaintenance
            } else {
                ScheduleOutcome.ScheduledInstant(admission.candidateKey)
            }
        }
    }

    companion object {
        fun createForTesting(
            context: Context,
            ingestionRepository: SmsIngestionRepository,
            automaticProcessingPreferences: AutomaticProcessingPreferences,
            alertSourcePreferences: AlertSourcePreferences
        ): AlertNotificationScheduler = AlertNotificationScheduler(
            context = context,
            admissionGate = SmsWorkAdmissionGate(),
            ingestionRepository = ingestionRepository,
            automaticProcessingPreferences = automaticProcessingPreferences,
            alertSourcePreferences = alertSourcePreferences
        )
    }
}
