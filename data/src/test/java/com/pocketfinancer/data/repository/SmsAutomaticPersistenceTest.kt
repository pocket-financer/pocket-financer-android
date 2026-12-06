package com.pocketfinancer.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsProcessingAnalysisEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.db.entity.SmsSelectorAttemptEntity
import com.pocketfinancer.data.db.entity.TransactionEntity
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmsAutomaticPersistenceTest {
    private lateinit var database: AppDatabase
    private lateinit var store: SmsProcessingStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = SmsProcessingStore(database, database.smsProcessingDao())
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `eligible posted transaction persists atomically with revision and decision`() = runBlocking {
        val claim = arrangeClaim()

        val receipt = store.persistEligibleTransaction(claim, input(), NOW + 2)

        assertEquals(transactionId(), receipt.transactionId)
        assertEquals(1, database.transactionDao().count())
        val saved = database.transactionDao().getById(receipt.transactionId)!!
        assertEquals(1_000L, saved.exactMinorUnits)
        assertEquals("INR", saved.currencyCode)
        assertEquals("debit", saved.type)
        assertEquals(ACCOUNT_ID, saved.accountId)
        assertEquals(1, database.transactionRevisionDao().getHistory(saved.id).size)
        assertEquals("persisted", database.smsProcessingDao().getOperation(OPERATION_ID)?.state)
        assertEquals("eligible", database.smsProcessingDao().getPersistenceDecision(OPERATION_ID)?.result)
    }

    @Test
    fun `failure before owner settlement rolls back every automatic write`() = runBlocking {
        val claim = arrangeClaim()

        assertFails {
            store.persistEligibleTransaction(claim, input(), NOW + 2) {
                error("injected pre-settlement failure")
            }
        }

        assertEquals(0, database.transactionDao().count())
        assertEquals(emptyList(), database.transactionRevisionDao().getHistory(transactionId()))
        assertNull(database.smsProcessingDao().getReconstructedResult(OPERATION_ID))
        assertNull(database.smsProcessingDao().getPersistenceDecision(OPERATION_ID))
        val operation = database.smsProcessingDao().getOperation(OPERATION_ID)!!
        assertEquals("claimed", operation.state)
        assertNull(operation.settledAt)
        assertEquals(claim.ownerToken, operation.ownerToken)
    }

    @Test
    fun `same source event cannot create a second automatic transaction`() = runBlocking {
        val firstClaim = arrangeClaim()
        store.persistEligibleTransaction(firstClaim, input(), NOW + 2)
        store.createOperation(
            operation(
                id = SECOND_OPERATION_ID,
                parentOperationId = OPERATION_ID,
                configurationHash = "c".repeat(64)
            )
        )
        val retryClaim = store.claim(SECOND_OPERATION_ID, NOW + 3)

        assertFails {
            store.persistEligibleTransaction(retryClaim, input(), NOW + 4)
        }

        assertEquals(1, database.transactionDao().count())
        assertEquals(1, database.transactionRevisionDao().getHistory(transactionId()).size)
        assertEquals("persisted", database.smsProcessingDao().getOperation(OPERATION_ID)?.state)
        assertEquals("claimed", database.smsProcessingDao().getOperation(SECOND_OPERATION_ID)?.state)
        assertNull(database.smsProcessingDao().getReconstructedResult(SECOND_OPERATION_ID))
        assertNull(database.smsProcessingDao().getPersistenceDecision(SECOND_OPERATION_ID))
    }

    @Test
    fun `inside-tx duplicate window check rejects concurrent and v1_2 legacy null-currency duplicates`() =
        runBlocking {
            val claim = arrangeClaim()
            // Migrated v1.2.0 transaction has null exactMinorUnits/currencyCode/currencyScale.
            database.transactionDao().insert(
                TransactionEntity(
                    id = "legacy-tx-1",
                    amount = 10.0,
                    merchant = "SHOP",
                    date = NOW - 60_000L,
                    type = "debit",
                    accountId = ACCOUNT_ID,
                    rawMessage = "Rs 10.00 debited",
                    sender = "AX-TEST",
                    sourceProviderMessageId = "legacy-provider-msg",
                    exactMinorUnits = null,
                    currencyCode = null,
                    currencyScale = null,
                    sourceEventId = "legacy"
                )
            )
            assertEquals(
                1,
                store.duplicateMatchCounts(
                    operationId = OPERATION_ID,
                    sourceId = SOURCE_ID,
                    stableEventId = EVENT_ID,
                    transactionFingerprint = "b".repeat(64),
                    accountId = ACCOUNT_ID,
                    direction = "debit",
                    minorUnits = 1_000L,
                    currency = "INR",
                    primaryCurrency = "INR",
                    occurredAtEpochMs = NOW,
                    duplicateWindowMs = 300_000L
                ).windowDuplicateMatches
            )
            assertFailsWith<SmsAutomaticDuplicateWindowConflict> {
                store.persistEligibleTransaction(claim, input(), NOW + 2)
            }
            assertEquals(1, database.transactionDao().count())
        }

    @Test
    fun `retried persistEligibleTransaction and settleDiscarded close open waiting_retry review cases and scrub artifacts`() =
        runBlocking {
            val claim = arrangeClaim()
            database.smsProcessingDao().insertAnalysis(
                SmsProcessingAnalysisEntity(
                    id = "an-1",
                    operationId = OPERATION_ID,
                    analysisId = "a1",
                    contractVersion = "pocketfinancer.sms-analysis/2",
                    sourceHash = "s".repeat(64),
                    configurationHash = "c".repeat(64),
                    canonicalJson = "{\"raw_text\":\"sensitive body\"}",
                    createdAt = NOW
                )
            )
            database.smsProcessingDao().insertSelectorAttempt(
                SmsSelectorAttemptEntity(
                    id = "att-1",
                    operationId = OPERATION_ID,
                    attemptIndex = 0,
                    runtimeProfileJson = "{}",
                    requestJson = "{\"prompt\":\"sensitive body\"}",
                    rawOutput = "{\"decision\":\"none\"}",
                    outputByteCount = 20,
                    completion = "complete",
                    validatedSelectionJson = null,
                    safeErrorCode = null,
                    startedAt = NOW,
                    completedAt = NOW + 1
                )
            )
            database.smsProcessingDao().insertReviewCase(
                SmsReviewCaseEntity(
                    id = "rev-retry",
                    sourceId = SOURCE_ID,
                    currentOperationId = OPERATION_ID,
                    state = "waiting_retry",
                    revision = 1,
                    reasonCodesJson = "[\"runtime_unavailable\"]",
                    draftJson = null,
                    stableEventIdsJson = "[\"$EVENT_ID\"]",
                    createdAt = NOW,
                    updatedAt = NOW
                )
            )

            store.settleDiscarded(
                claim = claim,
                reason = "extractor_none",
                now = NOW + 5,
                retentionState = SmsProcessingStore.RETENTION_TOMBSTONED_NONE
            )

            assertEquals("discarded", database.smsProcessingDao().getReviewCase("rev-retry")?.state)
            assertEquals("{}", database.smsProcessingDao().getAnalysis(OPERATION_ID)?.canonicalJson)
            assertEquals("{}", database.smsProcessingDao().getLatestSelectorAttempt(OPERATION_ID)?.requestJson)
            assertNull(database.smsProcessingDao().getLatestSelectorAttempt(OPERATION_ID)?.rawOutput)
            val tombstoned = database.smsProcessingDao().getSource(SOURCE_ID)!!
            assertEquals("", tombstoned.rawMessage)
            assertTrue(!tombstoned.tombstoneMetadataJson.isNullOrBlank())
        }

    @Test
    fun `persisted retry transaction closes open waiting_retry review case`() = runBlocking {
        val claim = arrangeClaim()
        database.smsProcessingDao().insertReviewCase(
            SmsReviewCaseEntity(
                id = "rev-persist",
                sourceId = SOURCE_ID,
                currentOperationId = OPERATION_ID,
                state = "waiting_retry",
                revision = 1,
                reasonCodesJson = "[\"runtime_unavailable\"]",
                draftJson = null,
                stableEventIdsJson = "[\"$EVENT_ID\"]",
                createdAt = NOW,
                updatedAt = NOW
            )
        )

        store.persistEligibleTransaction(claim, input(), NOW + 5)

        assertEquals("resolved_automatic", database.smsProcessingDao().getReviewCase("rev-persist")?.state)
        assertTrue(database.smsProcessingDao().getOpenReviewCases().isEmpty())
    }

    private suspend fun arrangeClaim(): SmsOperationClaim {
        database.accountDao().insert(
            AccountEntity(ACCOUNT_ID, "A/c XX1234", "Test Bank", "manual", NOW, NOW)
        )
        store.admitSource(
            AdmittedSmsSourceEntity(
                SOURCE_ID,
                "android_sms",
                "provider:test-message",
                "test-message",
                "source-fingerprint",
                null,
                "AX-TEST",
                "INR 10.00 debited from account XX1234 at SHOP.",
                NOW,
                1,
                "manual",
                RECEIPT_ID,
                NOW,
                "admitted"
            )
        )
        store.createOperation(operation(OPERATION_ID, null, "a".repeat(64)))
        return store.claim(OPERATION_ID, NOW + 1)
    }

    private fun operation(
        id: String,
        parentOperationId: String?,
        configurationHash: String
    ) = SmsProcessingOperationEntity(
        id,
        SOURCE_ID,
        parentOperationId,
        EVENT_ID,
        if (parentOperationId == null) "manual" else "retry",
        "{}",
        configurationHash,
        "pocketfinancer.sms-pipeline/1",
        "ready",
        0,
        null,
        0,
        null,
        NOW,
        NOW,
        null,
        null,
        0
    )

    private fun input() = SmsAutomaticTransactionInput(
        amountMinorUnits = 1_000,
        currency = "INR",
        direction = "debit",
        counterparty = "shop",
        accountId = ACCOUNT_ID,
        occurredAtEpochMs = NOW,
        timestampProvenance = "platform_received",
        modelIdentifier = "test-model",
        processingResultJson = "{}",
        transactionFingerprint = "b".repeat(64),
        checksJson = "[]",
        accountResolutionJson = "{}"
    )

    private fun transactionId(): String = UUID.nameUUIDFromBytes(
        "$SOURCE_ID|$EVENT_ID".toByteArray(Charsets.UTF_8)
    ).toString()

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val SOURCE_ID = "automatic-source"
        const val ACCOUNT_ID = "account-id"
        const val RECEIPT_ID = "receipt-id"
        const val OPERATION_ID = "11111111-1111-4111-8111-111111111111"
        const val SECOND_OPERATION_ID = "33333333-3333-4333-8333-333333333333"
        const val EVENT_ID = "22222222-2222-4222-8222-222222222222"
    }
}
