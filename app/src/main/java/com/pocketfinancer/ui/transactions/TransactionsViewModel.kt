package com.pocketfinancer.ui.transactions

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pocketfinancer.SlmAppFlowCoordinator
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.AccountRepository
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.data.repository.SmsReviewRepository
import com.pocketfinancer.data.repository.TransactionRepository
import com.pocketfinancer.inference.SlmRuntimeOwner
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivityStore
import com.pocketfinancer.pipeline.sms.SmsContractAssets
import com.pocketfinancer.pipeline.sms.SmsPrefilter
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.common.CurrencyFormatter
import com.pocketfinancer.ui.home.HomeSyncManager
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.SyncService
import com.pocketfinancer.ui.home.SyncSmsItem
import com.pocketfinancer.ui.home.activeHistoricalSmsForHome
import com.pocketfinancer.ui.home.hasDiagnosticSourceEvidence
import com.pocketfinancer.ui.home.historicalImportIsRunning
import com.pocketfinancer.ui.home.manualRecentSyncAvailable
import com.pocketfinancer.ui.home.manualSmsOperationIsRunning
import com.pocketfinancer.ui.home.manualSyncPreDispatchRejectionMessage
import com.pocketfinancer.ui.home.manualSyncPresentationState
import com.pocketfinancer.ui.home.sanitizedManualSyncState
import com.pocketfinancer.ui.home.showManualSyncStopRejectionFeedback
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import com.pocketfinancer.ui.review.GroundedEditorDraft
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.smsprocessing.SmsProcessingTarget
import com.pocketfinancer.ui.smsprocessing.activeSmsPipelineItem
import com.pocketfinancer.ui.smsprocessing.isActiveInLiveEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SortOption {
    DATE_DESC,   // Newest First (Default)
    DATE_ASC,    // Oldest First
    AMOUNT_DESC, // Highest Amount First
    AMOUNT_ASC   // Lowest Amount First
}

data class TransactionsUiState(
    val transactions: List<Transaction> = emptyList(),
    val timelineGroups: List<TimelineDayGroup> = emptyList(),
    val activeSegment: String = "All",
    val directionFilter: TimelineDirectionFilter = TimelineDirectionFilter.ALL,
    val selectedTransaction: Transaction? = null,
    val accounts: List<Account> = emptyList(),
    val selectedAccountId: String = TIMELINE_ALL_ACCOUNTS_FILTER,
    val hasUnassignedAccounts: Boolean = false,
    val primaryCurrency: String = "INR",
    val syncState: HomeSyncState = HomeSyncState(),
    val searchQuery: String = "",
    val sortOption: SortOption = SortOption.DATE_DESC,
    val processingOperations: List<SmsProcessingOperationEntity> = emptyList(),
    val reviewCases: List<SmsReviewCaseEntity> = emptyList(),
    val reviewInboxItems: List<SmsReviewInboxItem> = emptyList(),
    val highlightedDateIso: String? = null
)

@HiltViewModel
class TransactionsViewModel private constructor(
    @ApplicationContext private val context: Context,
    private val transactionRepository: TransactionRepository,
    private val accountRepository: AccountRepository,
    private val syncManager: HomeSyncManager,
    private val onboardingSyncManager: OnboardingSyncManager,
    private val automaticSmsProcessingActivityStore: AutomaticSmsProcessingActivityStore,
    private val appFlowCoordinator: SlmAppFlowCoordinator,
    private val smsReviewRepository: SmsReviewRepository,
    private val processingConfigurationRepository: ProcessingConfigurationRepository?,
    private val setupImportStore: SetupImportStore?,
    private val smsRepository: SmsRepository?,
    private val alertSourcePreferences: AlertSourcePreferences? = null,
    @Suppress("UNUSED_PARAMETER") unusedMarker: Boolean
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        transactionRepository: TransactionRepository,
        accountRepository: AccountRepository,
        syncManager: HomeSyncManager,
        onboardingSyncManager: OnboardingSyncManager,
        automaticSmsProcessingActivityStore: AutomaticSmsProcessingActivityStore,
        appFlowCoordinator: SlmAppFlowCoordinator,
        smsReviewRepository: SmsReviewRepository,
        processingConfigurationRepository: ProcessingConfigurationRepository,
        setupImportStore: SetupImportStore,
        smsRepository: SmsRepository,
        alertSourcePreferences: AlertSourcePreferences
    ) : this(
        context = context,
        transactionRepository = transactionRepository,
        accountRepository = accountRepository,
        syncManager = syncManager,
        onboardingSyncManager = onboardingSyncManager,
        automaticSmsProcessingActivityStore = automaticSmsProcessingActivityStore,
        appFlowCoordinator = appFlowCoordinator,
        smsReviewRepository = smsReviewRepository,
        processingConfigurationRepository = processingConfigurationRepository,
        setupImportStore = setupImportStore,
        smsRepository = smsRepository,
        alertSourcePreferences = alertSourcePreferences,
        unusedMarker = false
    )

    internal constructor(
        context: Context,
        transactionRepository: TransactionRepository,
        accountRepository: AccountRepository,
        syncManager: HomeSyncManager,
        onboardingSyncManager: OnboardingSyncManager,
        automaticSmsProcessingActivityStore: AutomaticSmsProcessingActivityStore,
        appFlowCoordinator: SlmAppFlowCoordinator,
        smsReviewRepository: SmsReviewRepository,
        setupImportStore: SetupImportStore? = null,
        smsRepository: SmsRepository? = null
    ) : this(
        context = context,
        transactionRepository = transactionRepository,
        accountRepository = accountRepository,
        syncManager = syncManager,
        onboardingSyncManager = onboardingSyncManager,
        automaticSmsProcessingActivityStore = automaticSmsProcessingActivityStore,
        appFlowCoordinator = appFlowCoordinator,
        smsReviewRepository = smsReviewRepository,
        processingConfigurationRepository = null,
        setupImportStore = setupImportStore,
        smsRepository = smsRepository,
        unusedMarker = true
    )

    private val _activeSegment = MutableStateFlow("All")
    val activeSegment: StateFlow<String> = _activeSegment.asStateFlow()

    private val _selectedTransaction = MutableStateFlow<Transaction?>(null)
    val selectedTransaction: StateFlow<Transaction?> = _selectedTransaction.asStateFlow()

    private val _selectedAccountId = MutableStateFlow("All")
    val selectedAccountId: StateFlow<String> = _selectedAccountId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOption = MutableStateFlow(SortOption.DATE_DESC)
    val sortOption: StateFlow<SortOption> = _sortOption.asStateFlow()

    private val _highlightedDateIso = MutableStateFlow<String?>(null)
    val highlightedDateIso: StateFlow<String?> = _highlightedDateIso.asStateFlow()

    private val primaryCurrencyFlow: StateFlow<String?> =
        processingConfigurationRepository?.confirmedPrimaryCurrencyFlow
            ?: MutableStateFlow(
                processingConfigurationRepository?.confirmedPrimaryCurrency()
                    ?: runCatching {
                        context.getSharedPreferences(".app_settings", Context.MODE_PRIVATE)
                            .getString("primary_currency_code", null)
                    }.getOrNull()
            )

    /** Full evidence is collected only by an open telemetry sheet. */
    val manualSyncTelemetry: StateFlow<HomeSyncState> = syncManager.syncState

    /** Source-preserving, telemetry-free state for the visible screen. */
    val manualSyncPresentation = manualSyncPresentationState(
        syncManager.syncState
    )

    val manualSyncUiState = sanitizedManualSyncState(
        source = syncManager.syncState,
        scope = viewModelScope
    )

    private val activeLiveSourceIds: StateFlow<Set<String>> = combine(
        manualSyncUiState,
        onboardingSyncManager.syncState
            .map { state ->
                historicalImportIsRunning(state) to activeHistoricalSmsForHome(state)?.candidateKey
            }
            .distinctUntilChanged(),
        automaticSmsProcessingActivityStore.activity
            .map { activity ->
                activity?.takeIf { it.isActiveInLiveEngine() }?.owner?.candidateKey
            }
            .distinctUntilChanged()
    ) { manualState, (historicalRunning, historicalCandidateKey), automaticCandidateKey ->
        activeLiveSourceIdentities(
            manualState = manualState,
            historicalRunning = historicalRunning,
            historicalCandidateKey = historicalCandidateKey,
            automaticCandidateKey = automaticCandidateKey
        )
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptySet()
        )

    private val visibleProcessingOperations = combine(
        smsReviewRepository.observeActiveOperations(),
        activeLiveSourceIds
    ) { operations, liveIds ->
        deduplicateProcessingOperations(operations, liveIds)
    }

    val uiState: StateFlow<TransactionsUiState> = combine(
        transactionRepository.getAllByDateDesc(),
        _activeSegment,
        _selectedTransaction,
        accountRepository.getAll(),
        _selectedAccountId,
        manualSyncUiState,
        _searchQuery,
        _sortOption,
        visibleProcessingOperations,
        smsReviewRepository.observeOpenInboxItems(),
        _highlightedDateIso,
        primaryCurrencyFlow
    ) { flowsArray ->
        @Suppress("UNCHECKED_CAST")
        val txs = flowsArray[0] as List<Transaction>
        val segment = flowsArray[1] as String
        val selected = flowsArray[2] as Transaction?
        @Suppress("UNCHECKED_CAST")
        val accountsList = flowsArray[3] as List<Account>
        val selectedAccId = flowsArray[4] as String
        val syncState = flowsArray[5] as HomeSyncState
        val query = flowsArray[6] as String
        val sort = flowsArray[7] as SortOption
        @Suppress("UNCHECKED_CAST")
        val processing = flowsArray[8] as List<SmsProcessingOperationEntity>
        @Suppress("UNCHECKED_CAST")
        val inboxItems = flowsArray[9] as List<SmsReviewInboxItem>
        val highlightedDate = flowsArray[10] as String?
        val confirmedPrimary = flowsArray[11] as String?

        val directionFilter = TimelineDirectionFilter.fromLegacySegment(segment)
        val primaryCurrency = CurrencyFormatter.normalizeCode(confirmedPrimary, "INR")

        val hasUnassigned = TimelineLedgerMath.hasUnassignedTransactions(txs, accountsList)
        val timelineGroups = TimelineLedgerMath.filterAndGroup(
            transactions = txs,
            directionFilter = directionFilter,
            selectedAccountFilter = selectedAccId,
            searchQuery = query,
            accounts = accountsList,
            primaryCurrency = primaryCurrency
        )

        val knownIds = accountsList.map { it.id }.toSet()
        val filteredBySegment = when (directionFilter) {
            TimelineDirectionFilter.OUT -> txs.filter { it.type == TransactionType.DEBIT }
            TimelineDirectionFilter.IN -> txs.filter { it.type == TransactionType.CREDIT }
            TimelineDirectionFilter.ALL -> txs
        }
        val filteredByAccount = when (selectedAccId) {
            TIMELINE_ALL_ACCOUNTS_FILTER -> filteredBySegment
            TIMELINE_UNASSIGNED_ACCOUNT_FILTER -> filteredBySegment.filter {
                TimelineLedgerMath.isUnassigned(it, knownIds)
            }
            else -> filteredBySegment.filter { it.accountId == selectedAccId }
        }

        val filteredBySearch = if (query.isBlank()) {
            filteredByAccount
        } else {
            filteredByAccount.filter { tx ->
                tx.merchant.contains(query, ignoreCase = true) ||
                tx.amount.toString().contains(query) ||
                (tx.accountLabel?.contains(query, ignoreCase = true) == true)
            }
        }

        val sortedTransactions = when (sort) {
            SortOption.DATE_DESC -> filteredBySearch.sortedByDescending { it.date }
            SortOption.DATE_ASC -> filteredBySearch.sortedBy { it.date }
            SortOption.AMOUNT_DESC -> filteredBySearch.sortedByDescending { it.amount }
            SortOption.AMOUNT_ASC -> filteredBySearch.sortedBy { it.amount }
        }

        TransactionsUiState(
            transactions = sortedTransactions,
            timelineGroups = timelineGroups,
            activeSegment = segment,
            directionFilter = directionFilter,
            selectedTransaction = selected,
            accounts = accountsList,
            selectedAccountId = selectedAccId,
            hasUnassignedAccounts = hasUnassigned,
            primaryCurrency = primaryCurrency,
            syncState = syncState,
            searchQuery = query,
            sortOption = sort,
            processingOperations = processing,
            reviewCases = inboxItems.map { it.reviewCase },
            reviewInboxItems = inboxItems,
            highlightedDateIso = highlightedDate
        )
    }
    .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TransactionsUiState()
    )

    fun updateSegment(segment: String) {
        _highlightedDateIso.value = null
        _activeSegment.value = segment
    }

    fun updateDirectionFilter(filter: TimelineDirectionFilter) {
        _highlightedDateIso.value = null
        _activeSegment.value = when (filter) {
            TimelineDirectionFilter.ALL -> "All"
            TimelineDirectionFilter.OUT -> "Debits"
            TimelineDirectionFilter.IN -> "Credits"
        }
    }

    fun selectTransaction(transaction: Transaction?) {
        _selectedTransaction.value = transaction
    }

    fun selectAccount(accountId: String) {
        _highlightedDateIso.value = null
        _selectedAccountId.value = accountId
    }

    fun updateSearchQuery(query: String) {
        _highlightedDateIso.value = null
        _searchQuery.value = query
    }

    fun updateSortOption(option: SortOption) {
        _highlightedDateIso.value = null
        _sortOption.value = option
    }

    fun triggerRecentSync() {
        val reservationId = syncManager.withSmsOperationStartBoundary {
            if (
                setupImportStore?.isLocalFinancialErasePending() == true ||
                onboardingSyncManager.syncState.value.isRunning ||
                manualSmsOperationIsRunning(
                    state = syncManager.syncState.value,
                    startPending = syncManager.manualOperationReservation.value != null
                ) ||
                (setupImportStore != null &&
                    !manualRecentSyncAvailable(setupImportStore.state.value.status))
            ) {
                null
            } else if (
                alertSourcePreferences?.bankSmsEnabled?.value != false &&
                smsRepository != null &&
                !smsRepository.hasPermissions()
            ) {
                setupImportStore?.reconcilePermission(granted = false)
                null
            } else {
                syncManager.tryReserveServiceStart()
            }
        } ?: return

        val started = try {
            SyncService.start(context, reservationId)
            true
        } catch (_: RuntimeException) {
            false
        }
        if (!started) {
            syncManager.acknowledgeServiceStart(
                runId = reservationId,
                accepted = false
            )
            android.widget.Toast.makeText(
                context,
                "SMS processing did not start. Please try again.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun saveGroundedEdit(
        original: Transaction,
        draft: GroundedEditorDraft,
        onResult: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        val merchant = draft.resolvedMerchant().trim()
        val direction = draft.direction
        val currency = draft.currencyCode.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val amountText = GroundedEditorEngine.formatAmountForProjection(
            draft.resolvedAmountText(),
            currency
        )
        if (merchant.isEmpty()) {
            onResult(false, "Select or type a counterparty name.")
            return
        }
        if (amountText == null) {
            onResult(false, "Select or type a valid positive amount.")
            return
        }
        if (direction == null) {
            onResult(false, "Select Debit or Credit.")
            return
        }

        viewModelScope.launch {
            val outcome = runCatching {
                withLedgerEditAdmission(appFlowCoordinator) {
                    val accounts = accountRepository.getAllOnce()
                    val accountRef = draft.resolvedAccountReference(accounts)
                    val resolvedAccountId = when {
                        draft.manualAccountReference.isNotBlank() -> {
                            val ref = draft.manualAccountReference.trim()
                            GroundedEditorEngine.matchAccount(ref, accounts)?.id
                                ?: @Suppress("DEPRECATION") accountRepository.getOrCreate(
                                    name = ref,
                                    bank = GroundedEditorEngine.inferAccountBank(ref),
                                    type = GroundedEditorEngine.inferAccountType(ref)
                                ).id
                        }
                        draft.accountTokenIndices.isNotEmpty() -> {
                            GroundedEditorEngine.matchAccount(accountRef, accounts)?.id
                                ?: @Suppress("DEPRECATION") accountRepository.getOrCreate(
                                    name = accountRef,
                                    bank = GroundedEditorEngine.inferAccountBank(accountRef),
                                    type = GroundedEditorEngine.inferAccountType(accountRef)
                                ).id
                        }
                        !draft.selectedAccountId.isNullOrBlank() &&
                            accounts.any { it.id == draft.selectedAccountId } -> draft.selectedAccountId
                        accounts.any { it.id == original.accountId } -> original.accountId
                        accountRef.isNotBlank() -> {
                            @Suppress("DEPRECATION") accountRepository.getOrCreate(
                                name = accountRef,
                                bank = GroundedEditorEngine.inferAccountBank(accountRef),
                                type = GroundedEditorEngine.inferAccountType(accountRef)
                            ).id
                        }
                        else -> accounts.firstOrNull()?.id ?: original.accountId
                    }

                    val existingFormattedAmount = GroundedEditorEngine.formatEditableAmount(
                        original.amount,
                        original.currencyCode?.uppercase(Locale.ROOT) ?: currency
                    )
                    val unchanged =
                        merchant == original.merchant &&
                            amountText == existingFormattedAmount &&
                            currency == (original.currencyCode?.uppercase(Locale.ROOT) ?: currency) &&
                            direction == original.type &&
                            resolvedAccountId == original.accountId
                    if (unchanged) {
                        return@withLedgerEditAdmission original
                    }

                    transactionRepository.editProjection(
                        TransactionRepository.ProjectionEditCommand(
                            actionId = UUID.randomUUID().toString(),
                            transactionId = original.id,
                            expectedRevisionId = original.currentRevisionId,
                            amountText = amountText,
                            currencyCode = currency,
                            merchant = merchant,
                            type = direction,
                            accountId = resolvedAccountId
                        )
                    ).transaction
                }
            }

            val updated = outcome.getOrNull()
            if (updated != null) {
                if (_selectedTransaction.value?.id == original.id) {
                    _selectedTransaction.value = updated
                }
                onResult(true, null)
            } else {
                onResult(
                    false,
                    outcome.exceptionOrNull()?.message
                        ?: "Could not save changes. Check that the fields are valid."
                )
            }
        }
    }

    fun deleteTransaction(
        transactionId: String,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            val deleted = runCatching {
                withLedgerEditAdmission(appFlowCoordinator) {
                    transactionRepository.deleteTransaction(transactionId)
                } ?: false
            }.getOrDefault(false)
            if (deleted && _selectedTransaction.value?.id == transactionId) {
                _selectedTransaction.value = null
            }
            onResult(deleted)
        }
    }

    fun saveManualTransaction(
        amountMinorUnits: Long,
        currencyCode: String,
        type: TransactionType,
        counterparty: String,
        selectedAccountId: String?,
        newAccountName: String,
        occurredAtEpochMs: Long,
        note: String,
        onResult: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val outcome = runCatching {
                withLedgerEditAdmission(appFlowCoordinator) {
                    val accountId = if (!selectedAccountId.isNullOrBlank()) {
                        selectedAccountId
                    } else {
                        val trimmedName = newAccountName.trim().ifEmpty { "Cash / Manual" }
                        accountRepository.createAccount(
                            name = trimmedName,
                            bank = trimmedName,
                            accountKind = "manual",
                            type = "manual"
                        ).id
                    }
                    transactionRepository.insertManualTransaction(
                        amountMinorUnits = amountMinorUnits,
                        currencyCode = currencyCode,
                        type = type,
                        counterparty = counterparty,
                        accountId = accountId,
                        occurredAtEpochMs = occurredAtEpochMs,
                        note = note
                    )
                } ?: error("Ledger is busy. Try again in a moment.")
            }
            if (outcome.isSuccess) {
                onResult(true, null)
            } else {
                onResult(
                    false,
                    outcome.exceptionOrNull()?.message ?: "Could not save manual entry."
                )
            }
        }
    }

    /**
     * Clears any active segment, account, search, or sort filters that could
     * hide the target date jumped to from the Home heatmap, then marks
     * [isoDate] as the highlighted date header.
     */
    fun prepareTimelineJumpToDate(isoDate: String) {
        _activeSegment.value = "All"
        _selectedAccountId.value = "All"
        _searchQuery.value = ""
        _sortOption.value = SortOption.DATE_DESC
        _highlightedDateIso.value = isoDate
    }

    fun clearHighlightedDate() {
        _highlightedDateIso.value = null
    }

    fun resetSyncState() {
        syncManager.resetState()
    }

    fun stopManualSync(target: SmsProcessingTarget.ManualRecent) {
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
            return
        }
        // SyncService applies the exact run/candidate CAS on delivery. Do not
        // publish a run-only cancellation here: the candidate may advance
        // between this UI callback and the service command.
    }

    fun updateTransaction(
        id: String,
        expectedRevisionId: String?,
        amountText: String,
        currencyCode: String,
        merchant: String,
        type: TransactionType,
        accountId: String,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            val receipt = runCatching {
                withLedgerEditAdmission(appFlowCoordinator) {
                    transactionRepository.editProjection(
                        TransactionRepository.ProjectionEditCommand(
                            actionId = java.util.UUID.randomUUID().toString(),
                            transactionId = id,
                            expectedRevisionId = expectedRevisionId,
                            amountText = amountText,
                            currencyCode = currencyCode,
                            merchant = merchant,
                            type = type,
                            accountId = accountId
                        )
                    )
                }
            }.getOrNull()
            val updated = receipt?.transaction
            if (updated != null && _selectedTransaction.value?.id == id) {
                _selectedTransaction.value = updated
            }
            onResult(updated != null)
        }
    }

    fun getFilterLogs(item: SyncSmsItem): List<String> {
        if (!item.hasDiagnosticSourceEvidence()) {
            return listOf(SOURCE_EVIDENCE_UNAVAILABLE)
        }
        val result = SmsPrefilter.evaluate(item.body)
        return listOf(
            "Policy: ${SmsPrefilter.POLICY_ID}",
            "Decision: ${result.decision.wireValue} (${result.traceReasonCode})"
        )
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

    private companion object {
        const val SOURCE_EVIDENCE_UNAVAILABLE =
            "Source evidence is unavailable after terminal processing."
        const val DECISION_TRACE_MESSAGE =
            "Contract: ${SmsContractAssets.RELEASE_ID} (${SmsContractAssets.PROCESSING_RESULT_CONTRACT}). " +
                "Open Saved alert reviews to inspect the durable Decision Trace."
    }
}

internal fun activeLiveSourceIdentities(
    manualState: HomeSyncState,
    historicalRunning: Boolean,
    historicalCandidateKey: String?,
    automaticCandidateKey: String?
): Set<String> = buildSet {
    val activeManualItem = manualState.activeSmsPipelineItem()
    if (activeManualItem != null) {
        add(activeManualItem.sourceIdentity.opaqueCandidateKey)
        if (activeManualItem.id.isNotBlank()) {
            add(activeManualItem.id)
        }
    }
    if (historicalRunning && !historicalCandidateKey.isNullOrBlank()) {
        add(historicalCandidateKey)
    }
    if (!automaticCandidateKey.isNullOrBlank()) {
        add(automaticCandidateKey)
    }
}

internal fun activeLiveSourceIdentities(
    manualState: HomeSyncState,
    historicalRunning: Boolean,
    historicalCandidateKey: String?,
    automaticActivity: AutomaticSmsProcessingActivity?
): Set<String> = activeLiveSourceIdentities(
    manualState = manualState,
    historicalRunning = historicalRunning,
    historicalCandidateKey = historicalCandidateKey,
    automaticCandidateKey = automaticActivity
        ?.takeIf { it.isActiveInLiveEngine() }
        ?.owner
        ?.candidateKey
)

/**
 * Suppresses any unsettled Room [SmsProcessingOperationEntity] whose canonical
 * `sourceId` is already represented by the single live telemetry row so two
 * cards never represent the same SMS, while genuinely distinct queued
 * operations remain visible.
 */
internal fun deduplicateProcessingOperations(
    operations: List<SmsProcessingOperationEntity>,
    activeLiveSourceIds: Set<String>
): List<SmsProcessingOperationEntity> =
    if (activeLiveSourceIds.isEmpty()) {
        operations
    } else {
        operations.filterNot { it.sourceId in activeLiveSourceIds }
    }

/**
 * Admits the complete financial write before it can create an account or
 * mutate a ledger row. Erase-all pauses this coordinator, cancels and joins
 * already-admitted edits, then rejects new edits until encrypted tables are
 * empty and the shell has been durably reset.
 */
internal suspend fun <T> withLedgerEditAdmission(
    coordinator: SlmAppFlowCoordinator,
    block: suspend () -> T
): T? {
    val lease = coordinator.tryEnter(SlmRuntimeOwner.LEDGER_EDIT) ?: return null
    return try {
        block()
    } finally {
        withContext(NonCancellable) {
            lease.release()
        }
    }
}
