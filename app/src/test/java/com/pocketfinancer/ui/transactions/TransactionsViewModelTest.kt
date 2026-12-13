package com.pocketfinancer.ui.transactions

import android.content.Context
import com.pocketfinancer.SlmAppFlowCoordinator
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.SmsSourceIdentity
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.AccountRepository
import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.data.repository.SmsReviewRepository
import com.pocketfinancer.data.repository.TransactionRepository
import com.pocketfinancer.inference.SlmRuntimeOwner
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivityStore
import com.pocketfinancer.pipeline.AutomaticSmsProcessingOwner
import com.pocketfinancer.pipeline.AutomaticSmsProcessingStage
import com.pocketfinancer.setup.SetupImportState
import com.pocketfinancer.setup.SetupImportStatus
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.home.HomeSyncManager
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.SyncSmsItem
import com.pocketfinancer.ui.home.withPrivacySafeStatus
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingActivity
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `erase pause cancels and drains an admitted ledger edit`() = runTest(testDispatcher) {
        val coordinator = SlmAppFlowCoordinator()
        val editStarted = CompletableDeferred<Unit>()
        var reachedAfterSuspension = false

        val edit = launch {
            withLedgerEditAdmission(coordinator) {
                editStarted.complete(Unit)
                awaitCancellation()
                reachedAfterSuspension = true
            }
        }
        editStarted.await()

        val pause = coordinator.tryPauseAndDrain(SlmRuntimeOwner.SETTINGS_MANUAL)

        assertTrue(edit.isCancelled)
        assertFalse(reachedAfterSuspension)
        assertTrue(coordinator.state.value.admissionPaused)
        pause!!.release()
    }

    @Test
    fun `ledger edits are rejected while erase owns admission`() = runTest(testDispatcher) {
        val coordinator = SlmAppFlowCoordinator()
        val pause = coordinator.tryPauseAndDrain(SlmRuntimeOwner.SETTINGS_MANUAL)!!
        var mutated = false

        val result = withLedgerEditAdmission(coordinator) {
            mutated = true
        }
        runCurrent()

        assertNull(result)
        assertFalse(mutated)
        pause.release()
    }

    @Test
    fun `filters by segment account search query and applies all sort orders`() =
        runTest(testDispatcher) {
            val txs = listOf(
                tx("1", 500.0, "Coffee Roasters", TransactionType.DEBIT, 3_000L, "acct-1", "HDFC ••1234"),
                tx("2", 1_500.0, "Payroll Deposit", TransactionType.CREDIT, 2_000L, "acct-1", "HDFC ••1234"),
                tx("3", 120.0, "Metro Transit", TransactionType.DEBIT, 1_000L, "acct-2", "ICICI ••5678")
            )
            val viewModel = buildViewModel(txs)
            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertEquals(listOf("1", "2", "3"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSegment("Debits")
            runCurrent()
            assertEquals(listOf("1", "3"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSegment("Credits")
            runCurrent()
            assertEquals(listOf("2"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSegment("All")
            viewModel.selectAccount("acct-2")
            runCurrent()
            assertEquals(listOf("3"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.selectAccount("All")
            viewModel.updateSearchQuery("icici")
            runCurrent()
            assertEquals(listOf("3"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSearchQuery("1500")
            runCurrent()
            assertEquals(listOf("2"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSearchQuery("")
            viewModel.updateSortOption(SortOption.DATE_ASC)
            runCurrent()
            assertEquals(listOf("3", "2", "1"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSortOption(SortOption.AMOUNT_DESC)
            runCurrent()
            assertEquals(listOf("2", "1", "3"), viewModel.uiState.value.transactions.map { it.id })

            viewModel.updateSortOption(SortOption.AMOUNT_ASC)
            runCurrent()
            assertEquals(listOf("3", "1", "2"), viewModel.uiState.value.transactions.map { it.id })

            collector.cancel()
        }

    @Test
    fun `updateTransaction persists projection edit and refreshes selected transaction`() =
        runTest(testDispatcher) {
            val original = tx("tx-1", 250.0, "Demo Shop", TransactionType.DEBIT, 1_000L, "acct-1", "HDFC")
            val updated = original.copy(amount = 300.0, merchant = "Updated Shop", currentRevisionId = "rev-2")
            val txRepo = mockk<TransactionRepository>()
            every { txRepo.getAllByDateDesc() } returns MutableStateFlow(listOf(original))
            coEvery { txRepo.editProjection(any()) } returns TransactionRepository.ProjectionEditReceipt(
                actionId = "action-1",
                transaction = updated,
                resultingRevision = 2L,
                replayed = false
            )
            val viewModel = buildViewModel(listOf(original), transactionRepository = txRepo)
            viewModel.selectTransaction(original)

            var callbackResult: Boolean? = null
            viewModel.updateTransaction(
                id = "tx-1",
                expectedRevisionId = "rev-1",
                amountText = "300.00",
                currencyCode = "INR",
                merchant = "Updated Shop",
                type = TransactionType.DEBIT,
                accountId = "acct-1"
            ) { callbackResult = it }
            runCurrent()

            assertEquals(true, callbackResult)
            assertEquals(updated, viewModel.selectedTransaction.value)
        }

    @Test
    fun `diagnostic log helpers respect terminal privacy scrubbing`() = runTest(testDispatcher) {
        val viewModel = buildViewModel(emptyList())
        val pending = SyncSmsItem("c1", "AX-BANK", "Your OTP is 123456", 1L, status = "pending")
        val filterLogs = viewModel.getFilterLogs(pending)
        assertTrue(filterLogs.any { it.contains("alert-prefilter/2") })
        assertTrue(filterLogs.any { it.contains("exclude") })
        assertTrue(viewModel.getKvCacheLogs(pending).any { it.contains("KV cache") })
        assertTrue(viewModel.getSlmPrompt(pending).contains("Decision Trace"))

        val scrubbed = pending.withPrivacySafeStatus("synced")
        assertEquals(
            listOf("Source evidence is unavailable after terminal processing."),
            viewModel.getFilterLogs(scrubbed)
        )
        assertEquals(
            listOf("Source evidence is unavailable after terminal processing."),
            viewModel.getKvCacheLogs(scrubbed)
        )
        assertEquals(
            "Source evidence is unavailable after terminal processing.",
            viewModel.getSlmPrompt(scrubbed)
        )
    }

    @Test
    fun `transactions view model observes review inbox items and active operations reactively`() =
        runTest(testDispatcher) {
            val activeOpsFlow = MutableStateFlow<List<SmsProcessingOperationEntity>>(emptyList())
            val inboxItemsFlow = MutableStateFlow<List<SmsReviewInboxItem>>(emptyList())
            val reviewRepo = mockk<SmsReviewRepository>()
            every { reviewRepo.observeActiveOperations() } returns activeOpsFlow
            every { reviewRepo.observeOpenInboxItems() } returns inboxItemsFlow

            val accountRepo = mockk<AccountRepository>()
            every { accountRepo.getAll() } returns MutableStateFlow(emptyList())
            val txRepo = mockk<TransactionRepository>()
            every { txRepo.getAllByDateDesc() } returns MutableStateFlow(emptyList())
            val syncManager = mockk<HomeSyncManager>(relaxed = true)
            every { syncManager.syncState } returns MutableStateFlow(HomeSyncState())
            val onboardingSyncManager = mockk<OnboardingSyncManager>(relaxed = true)
            every { onboardingSyncManager.syncState } returns MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState()
            )
            val automaticStore = mockk<AutomaticSmsProcessingActivityStore>(relaxed = true)
            every { automaticStore.activity } returns MutableStateFlow(null)

            val viewModel = TransactionsViewModel(
                context = mockk<Context>(relaxed = true),
                transactionRepository = txRepo,
                accountRepository = accountRepo,
                syncManager = syncManager,
                onboardingSyncManager = onboardingSyncManager,
                automaticSmsProcessingActivityStore = automaticStore,
                appFlowCoordinator = SlmAppFlowCoordinator(),
                smsReviewRepository = reviewRepo
            )
            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertTrue(viewModel.uiState.value.reviewInboxItems.isEmpty())

            val reviewCase = mockk<SmsReviewCaseEntity>(relaxed = true)
            every { reviewCase.id } returns "rev-live-1"
            inboxItemsFlow.value = listOf(
                SmsReviewInboxItem(
                    reviewCase = reviewCase,
                    sender = "AX-HDFCBK",
                    receiptTimestampEpochMs = 2_000L,
                    direction = "debit",
                    amountMinorUnits = 50_000L,
                    currency = "INR",
                    counterparty = "Swiggy"
                )
            )
            runCurrent()

            assertEquals(1, viewModel.uiState.value.reviewInboxItems.size)
            assertEquals("rev-live-1", viewModel.uiState.value.reviewCases.single().id)
            collector.cancel()
        }

    @Test
    fun `suppresses room processing operation matching active manual telemetry while preserving distinct queued ops`() =
        runTest(testDispatcher) {
            val activeIdentity = SmsSourceIdentity.androidSms(
                providerMessageId = "4201",
                sender = "VM-HDFCBK",
                body = "Rs 640 debited from A/c *4821",
                sourceTimestamp = 10_000L,
                messageType = 1
            )
            val activeSms = SyncSmsItem(
                id = "manual-item-1",
                sender = "VM-HDFCBK",
                body = "Rs 640 debited from A/c *4821",
                date = 10_000L,
                sourceIdentity = activeIdentity,
                status = "syncing"
            )
            val matchingOp = operation(id = "op-match", sourceId = activeIdentity.opaqueCandidateKey)
            val distinctOp = operation(id = "op-other", sourceId = "sms_distinct_queued_source")

            val syncFlow = MutableStateFlow(
                HomeSyncState(
                    status = HomeSyncState.Status.SYNCING,
                    activeRunId = "run-1",
                    queue = listOf(activeSms),
                    currentIndex = 0,
                    currentStageIndex = 1
                )
            )
            val opsFlow = MutableStateFlow(listOf(matchingOp, distinctOp))

            val viewModel = buildViewModel(
                transactions = emptyList(),
                syncStateFlow = syncFlow,
                activeOperationsFlow = opsFlow
            )
            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertEquals(
                listOf("op-other"),
                viewModel.uiState.value.processingOperations.map { it.id }
            )

            // Once manual sync settles to IDLE, any still-unsettled DB op becomes visible again.
            syncFlow.value = HomeSyncState(status = HomeSyncState.Status.IDLE)
            runCurrent()
            assertEquals(
                listOf("op-match", "op-other"),
                viewModel.uiState.value.processingOperations.map { it.id }
            )

            collector.cancel()
        }

    @Test
    fun `suppresses room processing operation matching active historical and automatic telemetry`() =
        runTest(testDispatcher) {
            val historicalOp = operation(id = "op-hist", sourceId = "hist-candidate-7")
            val autoOp = operation(id = "op-auto", sourceId = "auto-candidate-9")
            val queuedOp = operation(id = "op-queued", sourceId = "queued-candidate-11")

            val onboardingFlow = MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState(
                    isRunning = true,
                    runPurpose = OnboardingSyncManager.RunPurpose.INITIAL_SETUP,
                    runId = "hist-run-1",
                    activeHistoricalSms = HistoricalSmsProcessingActivity(
                        candidateKey = "hist-candidate-7",
                        sender = "AD-ICICIB",
                        body = "INR 1,290 spent on Card XX9012",
                        date = 2_000L,
                        position = 1,
                        total = 3
                    )
                )
            )
            val autoFlow = MutableStateFlow<AutomaticSmsProcessingActivity?>(
                AutomaticSmsProcessingActivity(
                    owner = AutomaticSmsProcessingOwner(
                        candidateKey = "auto-candidate-9",
                        claimToken = "claim-9"
                    ),
                    sender = "JD-SBIINB",
                    body = "Your A/c X1104 is debited by Rs.899",
                    date = 3_000L,
                    stage = AutomaticSmsProcessingStage.GENERATING
                )
            )
            val opsFlow = MutableStateFlow(listOf(historicalOp, autoOp, queuedOp))

            val viewModel = buildViewModel(
                transactions = emptyList(),
                onboardingStateFlow = onboardingFlow,
                automaticActivityFlow = autoFlow,
                activeOperationsFlow = opsFlow
            )
            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertEquals(
                listOf("op-queued"),
                viewModel.uiState.value.processingOperations.map { it.id }
            )

            // Terminal automatic activity no longer owns live deduplication.
            autoFlow.value = autoFlow.value?.copy(stage = AutomaticSmsProcessingStage.SAVED)
            runCurrent()
            assertEquals(
                listOf("op-auto", "op-queued"),
                viewModel.uiState.value.processingOperations.map { it.id }
            )

            collector.cancel()
        }

    @Test
    fun `prepareTimelineJumpToDate clears conflicting filters and sets highlighted date`() =
        runTest(testDispatcher) {
            val txs = listOf(
                tx("1", 500.0, "Coffee Roasters", TransactionType.DEBIT, 3_000L, "acct-1", "HDFC ••1234"),
                tx("2", 1_500.0, "Payroll Deposit", TransactionType.CREDIT, 2_000L, "acct-2", "ICICI ••5678")
            )
            val viewModel = buildViewModel(txs)
            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            // Set conflicting filters that hide tx "2"
            viewModel.updateSegment("Debits")
            viewModel.selectAccount("acct-1")
            viewModel.updateSearchQuery("Coffee")
            viewModel.updateSortOption(SortOption.AMOUNT_ASC)
            runCurrent()
            assertEquals(listOf("1"), viewModel.uiState.value.transactions.map { it.id })

            // Jump from Home heatmap must clear all conflicting filters and highlight target date
            viewModel.prepareTimelineJumpToDate("2026-11-29")
            runCurrent()

            val state = viewModel.uiState.value
            assertEquals("All", state.activeSegment)
            assertEquals("All", state.selectedAccountId)
            assertEquals("", state.searchQuery)
            assertEquals(SortOption.DATE_DESC, state.sortOption)
            assertEquals("2026-11-29", state.highlightedDateIso)
            assertEquals(listOf("1", "2"), state.transactions.map { it.id })

            // Subsequent user filter interaction clears the jump highlight
            viewModel.updateSegment("Credits")
            runCurrent()
            assertNull(viewModel.uiState.value.highlightedDateIso)

            collector.cancel()
        }

    @Test
    fun `timelineDateHeaderIndex accounts for optional live queued and review prefixes`() {
        val keys = listOf("2026-12-05", "2026-12-03", "2026-11-29")
        assertEquals(
            4,
            timelineDateHeaderIndex(
                dateKeys = keys,
                targetIsoDate = "2026-11-29",
                hasLiveSummary = false,
                processingCount = 0,
                reviewCount = 0
            )
        )
        // live(1) + processing(1 header + 2 rows) + single pinned review card(1) = 5 prefix items
        assertEquals(
            9,
            timelineDateHeaderIndex(
                dateKeys = keys,
                targetIsoDate = "2026-11-29",
                hasLiveSummary = true,
                processingCount = 2,
                reviewCount = 1
            )
        )
        assertNull(
            timelineDateHeaderIndex(
                dateKeys = keys,
                targetIsoDate = "2026-11-01",
                hasLiveSummary = false,
                processingCount = 0,
                reviewCount = 0
            )
        )
    }

    @Test
    fun `deleteTransaction removes transaction and clears selected state`() = runTest(testDispatcher) {
        val original = tx("tx-del", 250.0, "Demo Shop", TransactionType.DEBIT, 1_000L, "acct-1", "HDFC")
        val txRepo = mockk<TransactionRepository>()
        every { txRepo.getAllByDateDesc() } returns MutableStateFlow(listOf(original))
        coEvery { txRepo.deleteTransaction("tx-del") } returns true
        val viewModel = buildViewModel(listOf(original), transactionRepository = txRepo)
        viewModel.selectTransaction(original)

        var deletedResult: Boolean? = null
        viewModel.deleteTransaction("tx-del") { deletedResult = it }
        runCurrent()

        assertEquals(true, deletedResult)
        assertNull(viewModel.selectedTransaction.value)
    }

    private fun buildViewModel(
        transactions: List<Transaction>,
        transactionRepository: TransactionRepository = mockk<TransactionRepository>().apply {
            every { getAllByDateDesc() } returns MutableStateFlow(transactions)
        },
        syncStateFlow: MutableStateFlow<HomeSyncState> = MutableStateFlow(HomeSyncState()),
        onboardingStateFlow: MutableStateFlow<OnboardingSyncManager.OnboardingSyncState> =
            MutableStateFlow(OnboardingSyncManager.OnboardingSyncState()),
        automaticActivityFlow: MutableStateFlow<AutomaticSmsProcessingActivity?> =
            MutableStateFlow(null),
        activeOperationsFlow: MutableStateFlow<List<SmsProcessingOperationEntity>> =
            MutableStateFlow(emptyList())
    ): TransactionsViewModel {
        val accountRepo = mockk<AccountRepository>()
        every { accountRepo.getAll() } returns MutableStateFlow(
            listOf(
                Account("acct-1", "HDFC ••1234", "HDFC", "bank"),
                Account("acct-2", "ICICI ••5678", "ICICI", "bank")
            )
        )
        val syncManager = mockk<HomeSyncManager>(relaxed = true)
        every { syncManager.syncState } returns syncStateFlow
        val onboardingSyncManager = mockk<OnboardingSyncManager>(relaxed = true)
        every { onboardingSyncManager.syncState } returns onboardingStateFlow
        val automaticStore = mockk<AutomaticSmsProcessingActivityStore>(relaxed = true)
        every { automaticStore.activity } returns automaticActivityFlow
        val reviewRepo = mockk<SmsReviewRepository>()
        every { reviewRepo.observeActiveOperations() } returns activeOperationsFlow
        every { reviewRepo.observeOpenInboxItems() } returns MutableStateFlow(emptyList())

        return TransactionsViewModel(
            context = mockk<Context>(relaxed = true),
            transactionRepository = transactionRepository,
            accountRepository = accountRepo,
            syncManager = syncManager,
            onboardingSyncManager = onboardingSyncManager,
            automaticSmsProcessingActivityStore = automaticStore,
            appFlowCoordinator = SlmAppFlowCoordinator(),
            smsReviewRepository = reviewRepo
        )
    }

    @Test
    fun `triggerRecentSync enforces setup readiness erase lock and sms permissions`() =
        runTest(testDispatcher) {
            val syncManager = mockk<HomeSyncManager>(relaxed = true)
            every { syncManager.syncState } returns MutableStateFlow(HomeSyncState())
            every { syncManager.manualOperationReservation } returns MutableStateFlow(null)
            every {
                syncManager.withSmsOperationStartBoundary<String?>(any())
            } answers {
                firstArg<() -> String?>().invoke()
            }
            every { syncManager.tryReserveServiceStart() } returns "run-1"

            val onboardingSyncManager = mockk<OnboardingSyncManager>(relaxed = true)
            every { onboardingSyncManager.syncState } returns MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState()
            )
            val automaticStore = mockk<AutomaticSmsProcessingActivityStore>(relaxed = true)
            every { automaticStore.activity } returns MutableStateFlow(null)
            val reviewRepo = mockk<SmsReviewRepository>()
            every { reviewRepo.observeActiveOperations() } returns MutableStateFlow(emptyList())
            every { reviewRepo.observeOpenInboxItems() } returns MutableStateFlow(emptyList())
            val txRepo = mockk<TransactionRepository>()
            every { txRepo.getAllByDateDesc() } returns MutableStateFlow(emptyList())
            val accountRepo = mockk<AccountRepository>()
            every { accountRepo.getAll() } returns MutableStateFlow(emptyList())

            val setupState = MutableStateFlow(SetupImportState(status = SetupImportStatus.NOT_STARTED))
            val setupStore = mockk<SetupImportStore>(relaxed = true)
            every { setupStore.state } returns setupState
            every { setupStore.isLocalFinancialErasePending() } returns false
            val smsRepo = mockk<SmsRepository>()
            every { smsRepo.hasPermissions() } returns true

            val viewModel = TransactionsViewModel(
                context = mockk<Context>(relaxed = true),
                transactionRepository = txRepo,
                accountRepository = accountRepo,
                syncManager = syncManager,
                onboardingSyncManager = onboardingSyncManager,
                automaticSmsProcessingActivityStore = automaticStore,
                appFlowCoordinator = SlmAppFlowCoordinator(),
                smsReviewRepository = reviewRepo,
                setupImportStore = setupStore,
                smsRepository = smsRepo
            )

            // Blocked when setup is NOT_STARTED
            viewModel.triggerRecentSync()
            verify(exactly = 0) { syncManager.tryReserveServiceStart() }

            // Blocked when erase is pending even if status is READY
            setupState.value = SetupImportState(status = SetupImportStatus.READY)
            every { setupStore.isLocalFinancialErasePending() } returns true
            viewModel.triggerRecentSync()
            verify(exactly = 0) { syncManager.tryReserveServiceStart() }

            // Blocked when SMS permissions revoked, and reconciles permission state
            every { setupStore.isLocalFinancialErasePending() } returns false
            every { smsRepo.hasPermissions() } returns false
            viewModel.triggerRecentSync()
            verify(exactly = 0) { syncManager.tryReserveServiceStart() }
            verify(exactly = 1) { setupStore.reconcilePermission(granted = false) }
        }

    private fun operation(id: String, sourceId: String) = SmsProcessingOperationEntity(
        id = id,
        sourceId = sourceId,
        parentOperationId = null,
        stableEventId = "evt-$id",
        trigger = "automatic",
        configurationJson = "{}",
        configurationHash = "hash",
        contractReleaseId = "pocketfinancer.sms-pipeline/1",
        state = "selector_started",
        transitionSequence = 1L,
        ownerToken = "owner",
        ownerGeneration = 1L,
        claimExpiresAt = null,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        settledAt = null,
        settlementReceiptJson = null,
        deletionEpoch = 0L
    )

    private fun tx(
        id: String,
        amount: Double,
        merchant: String,
        type: TransactionType,
        date: Long,
        accountId: String,
        accountLabel: String?
    ) = Transaction(
        id = id,
        amount = amount,
        merchant = merchant,
        type = type,
        date = date,
        accountId = accountId,
        accountLabel = accountLabel,
        rawMessage = "Synthetic SMS for $merchant",
        sender = "AX-SYNTH",
        currentRevisionId = "rev-1"
    )
}
