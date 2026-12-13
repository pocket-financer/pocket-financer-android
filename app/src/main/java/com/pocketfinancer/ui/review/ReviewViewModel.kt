package com.pocketfinancer.ui.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.repository.DuplicateWindowTransactionSummary
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.data.repository.SmsFieldCorrection
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.data.repository.SmsReviewCommand
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.data.repository.SmsReviewRepository
import com.pocketfinancer.pipeline.PipelineService
import com.pocketfinancer.ui.common.CurrencyFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReviewUiState(
    val loading: Boolean = false,
    val cases: List<SmsReviewCaseEntity> = emptyList(),
    val inboxItems: List<SmsReviewInboxItem> = emptyList(),
    val details: SmsReviewDetails? = null,
    val error: String? = null,
    val actionCompleted: Boolean = false,
    val primaryCurrency: String = "INR"
)

@HiltViewModel
class ReviewViewModel private constructor(
    private val repository: SmsReviewRepository,
    private val pipelineService: PipelineService,
    private val processingConfigurationRepository: ProcessingConfigurationRepository?,
    @Suppress("UNUSED_PARAMETER") unusedMarker: Boolean
) : ViewModel() {

    @Inject
    constructor(
        repository: SmsReviewRepository,
        pipelineService: PipelineService,
        processingConfigurationRepository: ProcessingConfigurationRepository
    ) : this(
        repository = repository,
        pipelineService = pipelineService,
        processingConfigurationRepository = processingConfigurationRepository,
        unusedMarker = false
    )

    internal constructor(
        repository: SmsReviewRepository,
        pipelineService: PipelineService
    ) : this(
        repository = repository,
        pipelineService = pipelineService,
        processingConfigurationRepository = null,
        unusedMarker = true
    )

    private val _state = MutableStateFlow(
        ReviewUiState(
            primaryCurrency = CurrencyFormatter.normalizeCode(
                processingConfigurationRepository?.confirmedPrimaryCurrency(),
                "INR"
            )
        )
    )
    val state: StateFlow<ReviewUiState> = _state.asStateFlow()

    init {
        processingConfigurationRepository?.let { configRepo ->
            viewModelScope.launch {
                configRepo.confirmedPrimaryCurrencyFlow.collect { currency ->
                    _state.update {
                        it.copy(primaryCurrency = CurrencyFormatter.normalizeCode(currency, "INR"))
                    }
                }
            }
        }
        viewModelScope.launch {
            runCatching { repository.observeOpenInboxItems() }
                .getOrNull()
                ?.collect { items ->
                    _state.update {
                        it.copy(
                            inboxItems = items,
                            cases = items.map { item -> item.reviewCase }
                        )
                    }
                }
        }
    }

    fun loadInbox() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching { repository.openInboxItems() }
                .onSuccess { items ->
                    _state.update {
                        it.copy(
                            loading = false,
                            inboxItems = items,
                            cases = items.map { item -> item.reviewCase }
                        )
                    }
                }
                .onFailure { _state.update { it.copy(loading = false, error = SAFE_ERROR) } }
        }
    }

    fun loadDetails(reviewCaseId: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, actionCompleted = false) }
            runCatching { repository.details(reviewCaseId) }
                .onSuccess { details -> _state.update { it.copy(loading = false, details = details) } }
                .onFailure { _state.update { it.copy(loading = false, error = SAFE_ERROR) } }
        }
    }

    suspend fun matchingAccountIds(accountReference: String): List<String> =
        runCatching { repository.matchingAccountIds(accountReference) }.getOrDefault(emptyList())

    suspend fun matchingDuplicatesInWindow(
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long,
        excludeSourceId: String? = null,
        excludeOperationId: String? = null
    ): List<DuplicateWindowTransactionSummary> = runCatching {
        repository.matchingDuplicatesInWindow(
            accountId = accountId,
            direction = direction,
            minorUnits = minorUnits,
            currency = currency,
            occurredAtEpochMs = occurredAtEpochMs,
            excludeSourceId = excludeSourceId,
            excludeOperationId = excludeOperationId
        )
    }.getOrDefault(emptyList())

    fun resolve(
        action: SmsReviewAction,
        retryConfiguration: String? = null
    ) {
        if (_state.value.loading || _state.value.actionCompleted) return
        val details = _state.value.details ?: return
        val retryMode = retryConfiguration?.takeIf { it in setOf("original", "current") }
        if (action == SmsReviewAction.RETRY && retryMode == null) {
            _state.update { it.copy(error = SAFE_ERROR) }
            return
        }
        if (action !in setOf(SmsReviewAction.RETRY, SmsReviewAction.REJECT)) {
            _state.update { it.copy(error = SAFE_ERROR) }
            return
        }
        val command = SmsReviewCommand(
            actionId = UUID.randomUUID().toString(),
            reviewCaseId = details.reviewCase.id,
            expectedRevision = details.reviewCase.revision,
            action = action,
            corrections = emptyList(),
            retryConfiguration = retryMode
        )
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                repository.resolve(command, System.currentTimeMillis())
                if (action == SmsReviewAction.RETRY) {
                    when (pipelineService.retryReview(details.reviewCase.id, retryMode!!)) {
                        PipelineService.ProcessingResult.AwaitingConfiguration ->
                            error("Primary currency confirmation is required")
                        is PipelineService.ProcessingResult.Failure ->
                            error("Retry could not complete")
                        else -> Unit
                    }
                }
            }.onSuccess {
                _state.update {
                    it.copy(
                        loading = false,
                        actionCompleted = true
                    )
                }
                loadInbox()
            }.onFailure { failure ->
                _state.update { it.copy(loading = false, error = safeReviewError(failure)) }
            }
        }
    }

    fun resolveGrounded(
        action: SmsReviewAction,
        corrections: List<SmsFieldCorrection>
    ) {
        if (_state.value.loading || _state.value.actionCompleted) return
        val details = _state.value.details ?: return
        if (action !in setOf(
                SmsReviewAction.CONFIRM,
                SmsReviewAction.CORRECT,
                SmsReviewAction.SAVE_DRAFT,
                SmsReviewAction.REJECT
            )
        ) {
            _state.update { it.copy(error = SAFE_ERROR) }
            return
        }
        val command = SmsReviewCommand(
            actionId = UUID.randomUUID().toString(),
            reviewCaseId = details.reviewCase.id,
            expectedRevision = details.reviewCase.revision,
            action = action,
            corrections = corrections
        )
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                repository.resolve(command, System.currentTimeMillis())
                if (action == SmsReviewAction.SAVE_DRAFT) {
                    repository.details(details.reviewCase.id)
                } else {
                    null
                }
            }.onSuccess { refreshed ->
                _state.update {
                    it.copy(
                        loading = false,
                        details = refreshed ?: it.details,
                        actionCompleted = action != SmsReviewAction.SAVE_DRAFT
                    )
                }
                if (action != SmsReviewAction.SAVE_DRAFT) loadInbox()
            }.onFailure { failure ->
                _state.update { it.copy(loading = false, error = safeReviewError(failure)) }
            }
        }
    }

    fun mergeDuplicateReviewCase(
        targetTransactionId: String
    ) {
        if (_state.value.loading || _state.value.actionCompleted) return
        val details = _state.value.details ?: return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching {
                repository.mergeReviewCaseIntoTransaction(
                    reviewCaseId = details.reviewCase.id,
                    targetTransactionId = targetTransactionId,
                    now = System.currentTimeMillis()
                )
            }.onSuccess {
                _state.update {
                    it.copy(
                        loading = false,
                        actionCompleted = true
                    )
                }
                loadInbox()
            }.onFailure { failure ->
                _state.update { it.copy(loading = false, error = safeReviewError(failure)) }
            }
        }
    }

    private companion object {
        const val SAFE_ERROR = "This review changed or local storage was unavailable. Reload and try again."

        fun safeReviewError(error: Throwable): String {
            val message = error.message.orEmpty()
            return when {
                message.contains("Account reference is ambiguous", ignoreCase = true) ->
                    "Multiple local accounts match this reference. Choose an account below."
                message.contains("Selected account does not exist", ignoreCase = true) ->
                    "The selected account is no longer available. Choose another account."
                message.contains("already saved", ignoreCase = true) ||
                    message.contains("already has a transaction", ignoreCase = true) ->
                    "This source event was already saved as a transaction."
                message.contains("Primary currency confirmation is required", ignoreCase = true) ->
                    "Confirm a primary currency in Settings before retrying."
                message.contains("Retry could not complete", ignoreCase = true) ->
                    "Retry could not complete on this device."
                else -> SAFE_ERROR
            }
        }
    }
}
