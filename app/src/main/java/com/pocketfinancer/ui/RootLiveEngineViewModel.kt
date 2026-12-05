package com.pocketfinancer.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pocketfinancer.data.repository.SmsReviewRepository
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivityStore
import com.pocketfinancer.pipeline.sms.SmsPrefilter
import com.pocketfinancer.ui.home.HomeSyncManager
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.SyncService
import com.pocketfinancer.ui.home.SyncSmsItem
import com.pocketfinancer.ui.home.activeHistoricalSmsForHome
import com.pocketfinancer.ui.home.automaticSmsCardState
import com.pocketfinancer.ui.home.hasDiagnosticSourceEvidence
import com.pocketfinancer.ui.home.historicalImportIsFinishing
import com.pocketfinancer.ui.home.historicalImportIsRunning
import com.pocketfinancer.ui.home.historicalSmsCardState
import com.pocketfinancer.ui.home.manualSyncPreDispatchRejectionMessage
import com.pocketfinancer.ui.home.manualSyncPresentationState
import com.pocketfinancer.ui.home.sanitizedManualSyncState
import com.pocketfinancer.ui.home.showManualSyncStopRejectionFeedback
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingActivity
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import com.pocketfinancer.ui.smsprocessing.SmsProcessingTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class RootHistoricalRunState(
    val runId: String? = null,
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false,
    val isCancellationAllowed: Boolean = false,
    val isFinishing: Boolean = false,
    val isPreparingModel: Boolean = false
)

/**
 * Root-scoped state holder for the Direction B 3-tab shell and single canonical
 * [com.pocketfinancer.ui.smsprocessing.LiveEngineInspectorSheet].
 *
 * Preserves the privacy/performance boundary:
 * - Visible surfaces (Home strip / Transactions live row) collect only cold,
 *   token-scrubbed presentation flows.
 * - Full live token/source telemetry flows are collected exclusively while
 *   the root inspector sheet is open.
 */
@HiltViewModel
class RootLiveEngineViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncManager: HomeSyncManager,
    private val onboardingSyncManager: OnboardingSyncManager,
    private val automaticSmsProcessingActivityStore: AutomaticSmsProcessingActivityStore,
    smsReviewRepository: SmsReviewRepository
) : ViewModel() {

    val openReviewCount: StateFlow<Int> = smsReviewRepository.observeOpenReviewCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val manualSyncUiState: StateFlow<HomeSyncState> = sanitizedManualSyncState(
        source = syncManager.syncState,
        scope = viewModelScope
    )

    val manualSyncPresentation: Flow<HomeSyncState> =
        manualSyncPresentationState(syncManager.syncState)

    val manualSyncTelemetry: StateFlow<HomeSyncState> = syncManager.syncState

    val manualOperationStartPending: StateFlow<Boolean> = syncManager.manualOperationReservation
        .map { it != null }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val activeHistoricalSmsCard: Flow<HistoricalSmsProcessingActivity?> =
        historicalSmsCardState(onboardingSyncManager.syncState)

    val activeHistoricalSmsTelemetry: Flow<HistoricalSmsProcessingActivity?> =
        onboardingSyncManager.syncState.map(::activeHistoricalSmsForHome)

    val historicalRunState: StateFlow<RootHistoricalRunState> = onboardingSyncManager.syncState
        .map { state ->
            val running = historicalImportIsRunning(state)
            RootHistoricalRunState(
                runId = state.runId.takeIf { running },
                isRunning = running,
                isCancelling = running && state.isCancelling,
                isCancellationAllowed = running && state.isCancellationAllowed && !state.isCancelling,
                isFinishing = historicalImportIsFinishing(state),
                isPreparingModel = running && state.isPreparingHistoricalModel && !state.isCancelling
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = RootHistoricalRunState()
        )

    val automaticSmsPresentation: Flow<AutomaticSmsProcessingActivity?> =
        automaticSmsCardState(automaticSmsProcessingActivityStore.activity)

    val automaticSmsTelemetry: StateFlow<AutomaticSmsProcessingActivity?> =
        automaticSmsProcessingActivityStore.activity

    fun stopTarget(target: SmsProcessingTarget) {
        when (target) {
            is SmsProcessingTarget.Automatic -> Unit
            is SmsProcessingTarget.ManualResult -> Unit
            is SmsProcessingTarget.ManualRecent -> stopManualSync(target)
            is SmsProcessingTarget.Historical -> stopHistoricalImport(target)
        }
    }

    fun resetManualSyncState() {
        syncManager.resetState()
    }

    fun getFilterLogs(item: SyncSmsItem): List<String> {
        if (!item.hasDiagnosticSourceEvidence()) {
            return listOf(SOURCE_EVIDENCE_UNAVAILABLE)
        }
        return filterLogsForBody(item.body)
    }

    fun getKvCacheLogs(item: SyncSmsItem): List<String> {
        if (!item.hasDiagnosticSourceEvidence()) {
            return listOf(SOURCE_EVIDENCE_UNAVAILABLE)
        }
        return listOf(
            "KV cache telemetry is captured from the exact runtime request.",
            "Historical transactions do not currently persist cache-hit diagnostics."
        )
    }

    fun getSlmPrompt(item: SyncSmsItem): String {
        if (!item.hasDiagnosticSourceEvidence()) {
            return SOURCE_EVIDENCE_UNAVAILABLE
        }
        return DECISION_TRACE_MESSAGE
    }

    fun filterLogsForBody(body: String): List<String> {
        if (body.isBlank()) return listOf(SOURCE_EVIDENCE_UNAVAILABLE)
        val result = SmsPrefilter.evaluate(body)
        return listOf(
            "Policy: ${SmsPrefilter.POLICY_ID}",
            "Decision: ${result.decision.wireValue} (${result.traceReasonCode})"
        )
    }

    fun defaultSlmPrompt(): String = DECISION_TRACE_MESSAGE

    private fun stopManualSync(target: SmsProcessingTarget.ManualRecent) {
        manualSyncPreDispatchRejectionMessage(
            state = syncManager.syncState.value,
            target = target
        )?.let { message ->
            showManualSyncStopRejectionFeedback(
                context = context,
                message = message
            )
            return
        }
        val commandAccepted = try {
            SyncService.requestStop(context, target)
        } catch (_: RuntimeException) {
            false
        }
        if (!commandAccepted) {
            android.widget.Toast.makeText(
                context,
                "Could not request a stop. Please try again.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun stopHistoricalImport(target: SmsProcessingTarget.Historical) {
        val requested = onboardingSyncManager.requestHistoricalImportCancellation(
            context = context,
            expectedRunId = target.runId,
            expectedCandidateKey = target.candidateKey
        )
        val current = onboardingSyncManager.syncState.value
        if (
            !requested &&
            current.runId == target.runId &&
            current.activeHistoricalSms?.candidateKey == target.candidateKey &&
            current.isCancellationAllowed
        ) {
            android.widget.Toast.makeText(
                context,
                "Could not request a stop. Please try again.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private companion object {
        const val SOURCE_EVIDENCE_UNAVAILABLE =
            "Source evidence is unavailable after terminal processing."
        const val DECISION_TRACE_MESSAGE =
            "The legacy extraction prompt is no longer used. Open Saved alert reviews to inspect the durable Decision Trace."
    }
}
