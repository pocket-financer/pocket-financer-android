package com.pocketfinancer.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsProcessingAnalysisEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrossSourceMergerAndTombstoneTest {

    private lateinit var db: AppDatabase
    private lateinit var store: SmsProcessingStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var resolver: GroundedAccountResolver
    private lateinit var txRepository: TransactionRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = SmsProcessingStore(db, db.smsProcessingDao())
        accountRepository = AccountRepository(
            appDatabase = db,
            accountDao = db.accountDao(),
            transactionDao = db.transactionDao(),
            revisionDao = db.transactionRevisionDao()
        )
        resolver = GroundedAccountResolver(
            accountDao = db.accountDao(),
            revisionDao = db.transactionRevisionDao()
        )
        txRepository = TransactionRepository(
            appDatabase = db,
            transactionDao = db.transactionDao(),
            accountRepository = accountRepository,
            candidateDao = db.queuedSmsCandidateDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `notification followed by SMS merges via UTR, upgrades payment_app to bank_account, and deleting tombstones BOTH sources`() = runBlocking {
        val now = 1_780_000_000_000L

        val appRes = resolver.resolveOrCreate(
            sourceGroundedAlias = "app:demo pay",
            senderOrAppHint = "Demo Pay",
            sourceChannel = "android_notification",
            sourceAppPackage = "com.demo.pay",
            sourceAppDisplayName = "Demo Pay",
            now = now
        )
        assertTrue(appRes is GroundedAccountResolution.UniquelyResolved)
        val appAccountId = (appRes as GroundedAccountResolution.UniquelyResolved).accountId

        val bankRes = resolver.resolveOrCreate(
            sourceGroundedAlias = "A/c XX4821",
            senderOrAppHint = "DEMO-BANK",
            sourceChannel = "sms",
            now = now
        )
        assertTrue(bankRes is GroundedAccountResolution.UniquelyResolved)
        val bankAccountId = (bankRes as GroundedAccountResolution.UniquelyResolved).accountId

        val appAccount = db.accountDao().getById(appAccountId)!!
        val bankAccount = db.accountDao().getById(bankAccountId)!!
        assertEquals(GroundedAccountResolver.ACCOUNT_KIND_PAYMENT_APP, appAccount.accountKind)
        assertEquals(GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT, bankAccount.accountKind)

        // 1. Admit notification source and persist primary transaction
        val notifSource = AdmittedSmsSourceEntity(
            id = "src-notif-1",
            sourceConnector = "android_notification",
            sourceMessageId = "notif:com.demo.pay:101",
            sourceProviderMessageId = "notif:com.demo.pay:101",
            sourceFingerprint = SmsProcessingStore.sha256("fp-notif-1"),
            sourceAlternateFingerprint = null,
            sender = "com.demo.pay",
            rawMessage = "[Demo Pay]\nPaid $42.00\nTo Acme Coffee UTR 9988776655",
            sourceTimestamp = now,
            messageType = 1,
            origin = "automatic",
            admissionReceiptId = UUID.randomUUID().toString(),
            admittedAt = now,
            retentionState = "retained_for_transaction",
            deletionEpoch = 1L,
            tombstoneMetadataJson = null,
            sourceChannel = "android_notification",
            sourceAppPackage = "com.demo.pay",
            sourceAppDisplayName = "Demo Pay",
            sourceTitle = "Paid $42.00"
        )
        val notifClaim = claimSource(notifSource, "ev-notif-1", now)
        val primaryReceipt = store.persistEligibleTransaction(
            claim = notifClaim,
            input = SmsAutomaticTransactionInput(
                amountMinorUnits = 4200L,
                currency = "USD",
                direction = "debit",
                counterparty = "Acme Coffee",
                accountId = appAccountId,
                occurredAtEpochMs = now,
                timestampProvenance = "received_at",
                modelIdentifier = "qwen3-0.6b",
                processingResultJson = "{}",
                transactionFingerprint = SmsProcessingStore.sha256("tx-fp-1"),
                checksJson = "{}",
                accountResolutionJson = "{}"
            ),
            now = now
        )

        // 2. Admit SMS source carrying the same UTR 45 seconds later -> CrossSourceMerger AutoMerge
        val smsTime = now + 45_000L
        val smsSource = AdmittedSmsSourceEntity(
            id = "src-sms-1",
            sourceConnector = "android_sms",
            sourceMessageId = "sms:1001",
            sourceProviderMessageId = "1001",
            sourceFingerprint = SmsProcessingStore.sha256("fp-sms-1"),
            sourceAlternateFingerprint = SmsProcessingStore.sha256("alt-fp-sms-1"),
            sender = "DEMO-BANK",
            rawMessage = "Debited USD 42.00 A/c XX4821 at Acme Coffee Ref 9988776655",
            sourceTimestamp = smsTime,
            messageType = 1,
            origin = "automatic",
            admissionReceiptId = UUID.randomUUID().toString(),
            admittedAt = smsTime,
            retentionState = "retained_for_transaction",
            deletionEpoch = 1L,
            tombstoneMetadataJson = null,
            sourceChannel = "sms",
            sourceAppPackage = null,
            sourceAppDisplayName = null,
            sourceTitle = null
        )
        val smsClaim = claimSource(smsSource, "ev-sms-1", smsTime)
        val decision = store.evaluateCrossSourceMerge(
            sourceId = smsSource.id,
            amountMinorUnits = 4200L,
            currency = "USD",
            direction = "debit",
            counterparty = "Acme Coffee",
            accountId = bankAccountId,
            occurredAtEpochMs = smsTime,
            referenceIds = setOf("9988776655")
        )
        assertTrue(decision is CrossSourceMerger.Decision.AutoMerge, "Expected AutoMerge but got $decision")
        val autoMerge = decision as CrossSourceMerger.Decision.AutoMerge
        assertEquals(primaryReceipt.transactionId, autoMerge.targetTransactionId)
        assertTrue(autoMerge.upgradeAccount)

        store.mergeIntoExistingTransaction(
            claim = smsClaim,
            targetTransactionId = primaryReceipt.transactionId,
            linkReason = autoMerge.linkReason,
            input = SmsAutomaticTransactionInput(
                amountMinorUnits = 4200L,
                currency = "USD",
                direction = "debit",
                counterparty = "Acme Coffee",
                accountId = bankAccountId,
                occurredAtEpochMs = smsTime,
                timestampProvenance = "received_at",
                modelIdentifier = "qwen3-0.6b",
                processingResultJson = "{}",
                transactionFingerprint = SmsProcessingStore.sha256("tx-fp-2"),
                checksJson = "{}",
                accountResolutionJson = "{}"
            ),
            upgradeAccount = autoMerge.upgradeAccount,
            enrichCounterparty = autoMerge.enrichCounterparty,
            now = smsTime
        )

        val mergedTx = db.transactionDao().getById(primaryReceipt.transactionId)
        assertNotNull(mergedTx)
        assertEquals(bankAccountId, mergedTx.accountId)
        val linked = db.transactionLinkedSourceDao().getForTransaction(mergedTx.id)
        assertEquals(2, linked.size)

        // 3. Delete merged transaction -> BOTH sources must be tombstoned across 7-day resync
        assertTrue(txRepository.deleteTransaction(mergedTx.id))
        assertEquals(0, db.transactionLinkedSourceDao().getForTransaction(mergedTx.id).size)
        assertEquals(
            SmsProcessingStore.DISPOSITION_TOMBSTONED,
            store.discoverySourceDisposition(notifSource)
        )
        assertEquals(
            SmsProcessingStore.DISPOSITION_TOMBSTONED,
            store.discoverySourceDisposition(smsSource)
        )
    }

    @Test
    fun `signal 1 UTR matching reads nested metadata reference_ids from persisted SmsAnalysisJson`() = runBlocking {
        val now = 1_780_100_000_000L
        val appRes = resolver.resolveOrCreate(
            sourceGroundedAlias = "app:demo wallet",
            senderOrAppHint = "Demo Wallet",
            sourceChannel = "android_notification",
            sourceAppPackage = "com.demo.wallet",
            sourceAppDisplayName = "Demo Wallet",
            now = now
        ) as GroundedAccountResolution.UniquelyResolved
        val bankRes = resolver.resolveOrCreate(
            sourceGroundedAlias = "A/c XX9911",
            senderOrAppHint = "DEMO-BANK",
            sourceChannel = "sms",
            now = now
        ) as GroundedAccountResolution.UniquelyResolved

        val notifSource = AdmittedSmsSourceEntity(
            id = "src-notif-meta",
            sourceConnector = "android_notification",
            sourceMessageId = "notif:com.demo.wallet:201",
            sourceProviderMessageId = "notif:com.demo.wallet:201",
            sourceFingerprint = SmsProcessingStore.sha256("fp-notif-meta"),
            sourceAlternateFingerprint = null,
            sender = "com.demo.wallet",
            rawMessage = "[Demo Wallet]\nPaid USD 19.50 to Acme Books",
            sourceTimestamp = now,
            messageType = 1,
            origin = "automatic",
            admissionReceiptId = UUID.randomUUID().toString(),
            admittedAt = now,
            retentionState = "retained_for_transaction",
            deletionEpoch = 1L,
            tombstoneMetadataJson = null,
            sourceChannel = "android_notification",
            sourceAppPackage = "com.demo.wallet",
            sourceAppDisplayName = "Demo Wallet",
            sourceTitle = "Paid USD 19.50"
        )
        val notifClaim = claimSource(notifSource, "ev-notif-meta", now)
        // Store analysis using SmsAnalysisJson nested metadata.reference_ids shape
        db.smsProcessingDao().insertAnalysis(
            SmsProcessingAnalysisEntity(
                id = UUID.randomUUID().toString(),
                operationId = notifClaim.operationId,
                analysisId = UUID.randomUUID().toString(),
                contractVersion = "pocketfinancer.alert-analysis/3",
                sourceHash = notifSource.sourceFingerprint,
                configurationHash = SmsProcessingStore.sha256("cfg-digest"),
                canonicalJson = """{"metadata":{"reference_ids":["UTR774411"]}}""",
                createdAt = now
            )
        )
        val primaryReceipt = store.persistEligibleTransaction(
            claim = notifClaim,
            input = SmsAutomaticTransactionInput(
                amountMinorUnits = 1950L,
                currency = "USD",
                direction = "debit",
                counterparty = "Acme Books",
                accountId = appRes.accountId,
                occurredAtEpochMs = now,
                timestampProvenance = "received_at",
                modelIdentifier = "qwen3-0.6b",
                processingResultJson = "{}",
                transactionFingerprint = SmsProcessingStore.sha256("tx-fp-meta"),
                checksJson = "{}",
                accountResolutionJson = "{}"
            ),
            now = now
        )

        // Incoming SMS 2 days later with matching UTR774411 (outside 5m/24h windows; requires Signal 1)
        val smsTime = now + (2L * 86_400_000L)
        val smsSource = AdmittedSmsSourceEntity(
            id = "src-sms-meta",
            sourceConnector = "android_sms",
            sourceMessageId = "sms:2002",
            sourceProviderMessageId = "2002",
            sourceFingerprint = SmsProcessingStore.sha256("fp-sms-meta"),
            sourceAlternateFingerprint = null,
            sender = "DEMO-BANK",
            rawMessage = "Settled USD 19.50 on XX9911 Ref UTR774411",
            sourceTimestamp = smsTime,
            messageType = 1,
            origin = "automatic",
            admissionReceiptId = UUID.randomUUID().toString(),
            admittedAt = smsTime,
            retentionState = "retained_for_transaction",
            deletionEpoch = 1L,
            tombstoneMetadataJson = null,
            sourceChannel = "sms",
            sourceAppPackage = null,
            sourceAppDisplayName = null,
            sourceTitle = null
        )
        claimSource(smsSource, "ev-sms-meta", smsTime)

        val decision = store.evaluateCrossSourceMerge(
            sourceId = smsSource.id,
            amountMinorUnits = 1950L,
            currency = "USD",
            direction = "debit",
            counterparty = "Different Settlement Label",
            accountId = bankRes.accountId,
            occurredAtEpochMs = smsTime,
            referenceIds = setOf("UTR774411")
        )
        assertTrue(decision is CrossSourceMerger.Decision.AutoMerge, "Expected Signal 1 AutoMerge, got $decision")
        assertEquals(primaryReceipt.transactionId, (decision as CrossSourceMerger.Decision.AutoMerge).targetTransactionId)
        assertEquals("signal_1_utr", decision.linkReason)
    }

    @Test
    fun `accountsCompatible allows payment_app with wallet_pass and rejects two distinct specific bank accounts`() {
        val incomingPaymentApp = CrossSourceMerger.IncomingEvent(
            sourceId = "s-in",
            sourceChannel = "android_notification",
            sourceConnector = "android_notification",
            sourceAppPackage = "com.demo.pay",
            amountMinorUnits = 1000L,
            currency = "USD",
            direction = "debit",
            counterparty = "Acme Cafe",
            accountId = "acct-app",
            accountKind = GroundedAccountResolver.ACCOUNT_KIND_PAYMENT_APP,
            occurredAtEpochMs = 1_000L
        )
        val candidateWallet = CrossSourceMerger.CandidateTransaction(
            transactionId = "tx-w",
            amountMinorUnits = 1000L,
            currency = "USD",
            direction = "debit",
            counterparty = "Acme Cafe",
            accountId = "acct-wallet",
            accountKind = GroundedAccountResolver.ACCOUNT_KIND_WALLET_PASS,
            occurredAtEpochMs = 1_000L,
            isEdited = false,
            slots = emptyList()
        )
        assertTrue(CrossSourceMerger.accountsCompatible(incomingPaymentApp, candidateWallet))

        val incomingBankA = incomingPaymentApp.copy(
            accountId = "acct-bank-a",
            accountKind = GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT
        )
        val candidateBankB = candidateWallet.copy(
            accountId = "acct-bank-b",
            accountKind = GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT
        )
        assertFalse(CrossSourceMerger.accountsCompatible(incomingBankA, candidateBankB))
    }

    private suspend fun claimSource(
        source: AdmittedSmsSourceEntity,
        stableEventId: String,
        now: Long
    ): SmsOperationClaim {
        val admission = store.admitForProcessing(source) { admitted ->
            val operationId = UUID.randomUUID().toString()
            db.smsProcessingDao().insertOperation(
                SmsProcessingOperationEntity(
                    id = operationId,
                    sourceId = admitted.id,
                    parentOperationId = null,
                    stableEventId = stableEventId,
                    trigger = "automatic",
                    configurationJson = "{}",
                    configurationHash = SmsProcessingStore.sha256("cfg-digest"),
                    contractReleaseId = "pocketfinancer.alert-pipeline/2",
                    state = "ready",
                    transitionSequence = 0L,
                    ownerToken = null,
                    ownerGeneration = 0L,
                    claimExpiresAt = null,
                    createdAt = now,
                    updatedAt = now,
                    settledAt = null,
                    settlementReceiptJson = null,
                    deletionEpoch = admitted.deletionEpoch
                )
            )
            operationId
        }
        check(admission is SmsProcessingAdmission.Claimed) { "Expected claimed admission, got $admission" }
        return admission.claim
    }
}
