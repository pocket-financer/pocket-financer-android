package com.pocketfinancer.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.entity.AccountAliasEntity
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsProcessingAnalysisEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReconstructedResultEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseV2ExtensionEntity
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmsReviewRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: SmsReviewRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SmsReviewRepository(
            database,
            database.smsProcessingDao(),
            database.transactionDao(),
            database.transactionRevisionDao(),
            database.accountDao()
        )
    }

    @After
    fun tearDown() = database.close()

    // ── Consolidated sms-pipeline/1 automatic review flow ────────────

    @Test
    fun `details keep partial model fields separate from analyzer suggestions`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE)

        val details = repository.details(REVIEW_ID)
        val retained = requireNotNull(details.retainedEvidence)

        assertNull(details.groundedProposal)
        assertEquals(0, details.windowDuplicateMatchCount)
        assertEquals(setOf("amount", "account", "counterparty"), retained.slmFields.keys)
        assertFalse("direction" in retained.slmFields)
        assertTrue(retained.slmFields.values.all { it.origin == "slm" })
        assertEquals("valid", retained.slmFields.getValue("amount").validationState)
        assertEquals(1, retained.analyzerSuggestions.size)
        assertEquals("direction", retained.analyzerSuggestions.single().kind)
        assertEquals("sent", retained.analyzerSuggestions.single().summary)
        assertEquals(RECEIPT_TIME, retained.receiptTimestampEpochMs)
    }

    @Test
    fun `explicit direction and existing account confirm partial review exactly once`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE)
        val command = automaticCommand(includeAccount = true)

        val first = repository.resolve(command, NOW)
        val replay = repository.resolve(command, NOW + 1)

        assertFalse(first.replayed)
        assertTrue(replay.replayed)
        assertEquals(1, database.transactionDao().count())
        val transaction = database.transactionDao().getBySourceEvent(SOURCE_ID, EVENT_ID)!!
        assertEquals(ACCOUNT_ID, transaction.accountId)
        assertEquals("debit", transaction.type)
        assertEquals(1_000L, transaction.exactMinorUnits)
        assertEquals(10.0, transaction.amount)
        assertEquals(RECEIPT_TIME, transaction.date)
        assertEquals(1, database.transactionRevisionDao().getHistory(transaction.id).size)
        assertEquals("corrected", database.smsProcessingDao().getReviewCase(REVIEW_ID)?.state)
    }

    @Test
    fun `sms account creates an owned account and replays without duplicates`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = false)
        val command = automaticCommand(includeAccount = false)

        val first = repository.resolve(command, NOW)
        val replay = repository.resolve(command, NOW + 1)

        assertFalse(first.replayed)
        assertTrue(replay.replayed)
        assertEquals(1, database.accountDao().getAllOnce().size)
        val account = database.accountDao().getAllOnce().single()
        assertEquals("Account ••1234", account.name)
        assertEquals("AX-TEST", account.bank)
        assertEquals(account.id, database.transactionDao().getBySourceEvent(SOURCE_ID, EVENT_ID)?.accountId)
    }

    @Test
    fun `unique existing SMS account is reused without an explicit picker choice`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE)

        repository.resolve(automaticCommand(includeAccount = false), NOW)

        assertEquals(1, database.accountDao().getAllOnce().size)
        assertEquals(ACCOUNT_ID, database.transactionDao().getBySourceEvent(SOURCE_ID, EVENT_ID)?.accountId)
    }

    @Test
    fun `failed correction rolls back atomically and can be retried`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE)

        assertFails {
            repository.resolve(
                automaticCommand(includeAccount = false, includeAccountSpan = false),
                NOW
            )
        }

        assertEquals(0, database.transactionDao().count())
        assertEquals(1, database.accountDao().getAllOnce().size)
        assertNull(database.smsProcessingDao().getFeedbackByAction(ACTION_ID))
        assertEquals(0, database.smsProcessingDao().getReviewCase(REVIEW_ID)?.revision)

        val retried = repository.resolve(automaticCommand(includeAccount = false), NOW + 1)
        assertFalse(retried.replayed)
        assertEquals(1, database.transactionDao().count())
    }

    @Test
    fun `reject closes review case without creating transaction or account`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = false)
        val rejectCommand = SmsReviewCommand(
            actionId = ACTION_ID,
            reviewCaseId = REVIEW_ID,
            expectedRevision = 0,
            action = SmsReviewAction.REJECT
        )

        val first = repository.resolve(rejectCommand, NOW)
        val replay = repository.resolve(rejectCommand, NOW + 1)

        assertFalse(first.replayed)
        assertTrue(replay.replayed)
        assertEquals("rejected", database.smsProcessingDao().getReviewCase(REVIEW_ID)?.state)
        assertEquals(0, database.transactionDao().count())
        assertEquals(0, database.accountDao().getAllOnce().size)
        assertTrue(repository.openCases().isEmpty())

        // H-01: Review REJECT blanks raw SMS body/sender and scrubs analysis/selector/extension/draft artifacts.
        val sourceAfterReject = database.smsProcessingDao().getSource(SOURCE_ID)!!
        assertEquals("", sourceAfterReject.rawMessage)
        assertEquals("", sourceAfterReject.sender)
        assertEquals(SmsProcessingStore.RETENTION_TOMBSTONED_REJECTED, sourceAfterReject.retentionState)
        assertTrue(!sourceAfterReject.tombstoneMetadataJson.isNullOrBlank())
        val ext = database.smsProcessingDao().getReviewCaseV2Extension(REVIEW_ID)!!
        assertEquals("[]", ext.analyzerSuggestionsJson)
        assertEquals("[]", ext.fieldEvidenceJson)
    }

    @Test
    fun `reject scrubs analysis and selector request payloads across source operations`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = false)
        database.smsProcessingDao().insertAnalysis(
            SmsProcessingAnalysisEntity(
                id = "rev-an-1",
                operationId = OPERATION_ID,
                analysisId = "a1",
                contractVersion = "pocketfinancer.sms-analysis/2",
                sourceHash = SmsProcessingStore.sha256(SOURCE),
                configurationHash = "c".repeat(64),
                canonicalJson = "{\"raw_text\":\"$SOURCE\"}",
                createdAt = NOW
            )
        )
        database.smsProcessingDao().insertSelectorAttempt(
            com.pocketfinancer.data.db.entity.SmsSelectorAttemptEntity(
                id = "rev-att-1",
                operationId = OPERATION_ID,
                attemptIndex = 0,
                runtimeProfileJson = "{}",
                requestJson = "{\"prompt\":\"$SOURCE\"}",
                rawOutput = "{\"decision\":\"posted\"}",
                outputByteCount = 22,
                completion = "complete",
                validatedSelectionJson = null,
                safeErrorCode = null,
                startedAt = NOW,
                completedAt = NOW + 1
            )
        )

        repository.resolve(
            SmsReviewCommand(ACTION_ID, REVIEW_ID, 0, SmsReviewAction.REJECT),
            NOW
        )

        assertEquals("{}", database.smsProcessingDao().getAnalysis(OPERATION_ID)?.canonicalJson)
        assertEquals("{}", database.smsProcessingDao().getLatestSelectorAttempt(OPERATION_ID)?.requestJson)
        assertNull(database.smsProcessingDao().getLatestSelectorAttempt(OPERATION_ID)?.rawOutput)
    }

    @Test
    fun `ambiguous account matches expose matchingAccountIds and selecting account_id attaches confirmed alias`() =
        runBlocking {
            val altAccountId = "account-alt-2"
            database.accountDao().insert(
                AccountEntity(altAccountId, "Alt Bank XX1234", "Alt Bank", "manual", NOW, NOW)
            )
            insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = true)
            val aliasHash = SmsProcessingStore.sha256("suffix:1234")
            database.transactionRevisionDao().insertAccountAlias(
                AccountAliasEntity(
                    id = UUID.randomUUID().toString(),
                    accountId = ACCOUNT_ID,
                    normalizedAliasHash = aliasHash,
                    aliasKind = "suffix",
                    matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                    confirmedByUser = true,
                    createdAt = NOW - 50
                )
            )
            database.transactionRevisionDao().insertAccountAlias(
                AccountAliasEntity(
                    id = UUID.randomUUID().toString(),
                    accountId = altAccountId,
                    normalizedAliasHash = aliasHash,
                    aliasKind = "suffix",
                    matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                    confirmedByUser = true,
                    createdAt = NOW - 40
                )
            )

            val details = repository.details(REVIEW_ID)
            assertEquals(setOf(ACCOUNT_ID, altAccountId), details.matchingAccountIds.toSet())

            repository.resolve(automaticCommand(includeAccount = true), NOW)
            assertEquals(ACCOUNT_ID, database.transactionDao().getBySourceEvent(SOURCE_ID, EVENT_ID)?.accountId)
        }

    @Test
    fun `details surface 5-minute duplicate window match summaries for H-08 review comparison`() = runBlocking {
        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = true)
        database.transactionDao().insert(
            com.pocketfinancer.data.db.entity.TransactionEntity(
                id = "window-match-tx",
                amount = 10.0,
                merchant = "PRIOR SHOP",
                date = RECEIPT_TIME - 60_000L,
                type = "debit",
                accountId = ACCOUNT_ID,
                rawMessage = "INR 10.00 debited from XX1234 at PRIOR SHOP",
                sender = "AX-TEST",
                sourceProviderMessageId = "provider-prior",
                exactMinorUnits = 1_000L,
                currencyCode = "INR",
                currencyScale = 2,
                sourceEventId = "legacy"
            )
        )
        database.smsProcessingDao().insertReconstructedResult(
            SmsReconstructedResultEntity(
                id = "recon-dup",
                operationId = OPERATION_ID,
                contractVersion = "pocketfinancer.processing-result/3",
                recognitionDecision = "posted",
                semanticResultJson = JSONObject()
                    .put("contract", "pocketfinancer.processing-result/3")
                    .put("status", "blocked")
                    .put("recognition_decision", "posted")
                    .put(
                        "semantic_result",
                        JSONObject()
                            .put("money", JSONObject().put("minor_units", 1_000L).put("currency", "INR"))
                            .put("direction", "debit")
                            .put("account_reference", "1234")
                            .put("counterparty", "shop")
                            .put(
                                "evidence",
                                JSONObject()
                                    .put("amount", span(0, 9, "INR 10.00"))
                                    .put("direction", span(10, 14, "sent"))
                                    .put("account", span(20, 26, "XX1234"))
                                    .put("counterparty", span(30, 34, "SHOP"))
                            )
                    )
                    .put(
                        "receipt_timestamp",
                        JSONObject().put("epoch_ms", RECEIPT_TIME).put("provenance", "platform_received").put("read_only", true)
                    )
                    .put(
                        "account_resolution",
                        JSONObject()
                            .put("status", "uniquely_resolved")
                            .put("match_count", 1)
                            .put("account_id", ACCOUNT_ID)
                            .put("normalized_reference", "suffix:1234")
                            .put("matched_alias_hash", SmsProcessingStore.sha256("suffix:1234"))
                            .put("provenance", "pocketfinancer.account-resolution-profile/1")
                    )
                    .put(
                        "duplicate_assessment",
                        JSONObject()
                            .put("status", "possible_duplicate")
                            .put("idempotency_key", SOURCE_ID)
                            .put("source_event_key", EVENT_ID)
                            .put(
                                "transaction_fingerprint",
                                SmsProcessingStore.sha256("1000\u0000INR\u0000debit\u0000$ACCOUNT_ID\u0000$RECEIPT_TIME")
                            )
                    )
                    .toString(),
                transactionFingerprint = SmsProcessingStore.sha256("1000\u0000INR\u0000debit\u0000$ACCOUNT_ID\u0000$RECEIPT_TIME"),
                createdAt = NOW
            )
        )

        val details = repository.details(REVIEW_ID)
        assertEquals(1, details.windowDuplicateMatchCount)
        assertEquals(listOf("window-match-tx"), details.duplicateMatches.map { it.transactionId })
        assertEquals("PRIOR SHOP", details.duplicateMatches.single().merchant)
        assertEquals("A/c XX1234", details.duplicateMatches.single().accountLabel)
    }

    @Test
    fun `reactive open case and inbox observers reflect new and resolved reviews`() = runBlocking {
        assertEquals(0, repository.observeOpenCaseCount().first())
        assertTrue(repository.observeOpenInboxItems().first().isEmpty())

        insertAutomaticFixture(releaseId = CONSOLIDATED_RELEASE, includeExistingAccount = true)
        assertEquals(1, repository.observeOpenCaseCount().first())
        val inbox = repository.observeOpenInboxItems().first()
        assertEquals(1, inbox.size)
        assertEquals(1_000L, inbox.single().amountMinorUnits)
        assertEquals("INR", inbox.single().currency)

        repository.resolve(automaticCommand(includeAccount = true), NOW)
        assertEquals(0, repository.observeOpenCaseCount().first())
        assertTrue(repository.observeOpenInboxItems().first().isEmpty())
    }

    private suspend fun insertAutomaticFixture(
        releaseId: String,
        includeExistingAccount: Boolean = true
    ) {
        if (includeExistingAccount) {
            database.accountDao().insert(
                AccountEntity(ACCOUNT_ID, "A/c XX1234", "Test Bank", "manual", NOW, NOW)
            )
        }
        database.smsProcessingDao().insertSource(
            AdmittedSmsSourceEntity(
                SOURCE_ID, "android_sms", "provider:test-message", "test-message",
                "fingerprint", null, "AX-TEST", SOURCE, RECEIPT_TIME, 1,
                "manual", "receipt-id", NOW - 100, "admitted"
            )
        )
        val contract = if (releaseId == CONSOLIDATED_RELEASE) {
            CONSOLIDATED_RELEASE
        } else {
            "pocketfinancer.processing-config/5"
        }
        val payload = JSONObject()
            .put("contract", contract)
            .put("operation_id", OPERATION_ID)
            .put("source_ref_hash", SmsProcessingStore.sha256(SOURCE_ID))
            .put("contract_release", JSONObject().put("release_id", releaseId))
            .put("persistence_policy", JSONObject().put("rollout_mode", "automatic"))
            .put("currency_context", JSONObject().put("primary_currency", "INR"))
            .put(
                "received_timestamp",
                JSONObject()
                    .put("epoch_ms", RECEIPT_TIME)
                    .put("provenance", "platform_received")
                    .put("read_only", true)
            )
            .put("extractor", JSONObject().put("model_identifier", "test-model"))
        val hash = SmsProcessingStore.sha256(canonical(payload))
        payload.put("config_hash", hash)
        database.smsProcessingDao().insertOperation(
            SmsProcessingOperationEntity(
                OPERATION_ID, SOURCE_ID, null, EVENT_ID, "manual",
                canonical(payload), hash, releaseId, "retain_review",
                1, null, 1, null, NOW - 100, NOW - 50, NOW - 50, "{}", 0
            )
        )
        database.smsProcessingDao().insertReviewCase(
            SmsReviewCaseEntity(
                REVIEW_ID, SOURCE_ID, OPERATION_ID, "open", 0,
                "[\"extractor_missing_direction\"]", null, "[\"$EVENT_ID\"]", NOW - 50, NOW - 50
            )
        )
        database.smsProcessingDao().upsertReviewCaseV2Extension(
            SmsReviewCaseV2ExtensionEntity(
                REVIEW_ID,
                OPERATION_ID,
                "pocketfinancer.review-case/2",
                "extractor_validation",
                JSONArray().put(
                    JSONObject()
                        .put("kind", "direction")
                        .put("span", span(10, 14, "sent"))
                        .put("clause", JSONObject.NULL)
                        .put("suggested_interpretation", "debit")
                        .put("provenance", JSONObject().put("producer", "structural_analyzer"))
                        .put("analyzer_version", "pocketfinancer.structural-sms-analyzer/2")
                ).toString(),
                fieldEvidence().toString(),
                NOW - 50
            )
        )
    }

    private fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(
            prefix = "{", postfix = "}", separator = ","
        ) { key -> "${JSONObject.quote(key)}:${canonical(value.get(key))}" }
        is JSONArray -> (0 until value.length()).joinToString(
            prefix = "[", postfix = "]", separator = ","
        ) { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        is Boolean, is Int, is Long -> value.toString()
        else -> error("Unsupported value")
    }

    private fun automaticCommand(
        includeAccount: Boolean,
        includeAccountSpan: Boolean = true
    ): SmsReviewCommand {
        val corrections = mutableListOf(
            correction(
                "amount",
                span(0, 9, "INR 10.00"),
                JSONObject().put("minor_units", 1_000).put("currency", "INR").toString()
            ),
            correction(
                "direction",
                null,
                JSONObject.quote("debit"),
                SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
            ),
            correction("counterparty", span(30, 34, "SHOP"), JSONObject.quote("shop"))
        )
        if (includeAccountSpan) {
            corrections += correction(
                "account",
                span(20, 26, "XX1234"),
                JSONObject().put("reference", "1234").toString()
            )
        }
        if (includeAccount) {
            corrections += correction(
                "account_id",
                null,
                JSONObject.quote(ACCOUNT_ID),
                SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
            )
        }
        return SmsReviewCommand(ACTION_ID, REVIEW_ID, 0, SmsReviewAction.CORRECT, corrections)
    }

    private fun correction(
        field: String,
        evidence: JSONObject?,
        value: String,
        classification: SmsFieldGroundingClassification =
            SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS
    ) = SmsFieldCorrection(field, classification, null, null, evidence?.toString(), value)

    private fun fieldEvidence(): JSONArray = JSONArray()
        .put(field("amount", span(0, 9, "INR 10.00"), JSONObject().put("currency", "INR").put("minor_units", 1_000)))
        .put(field("account", span(20, 26, "XX1234"), "1234"))
        .put(field("counterparty", span(30, 34, "SHOP"), "shop"))
        .put(
            JSONObject()
                .put("field", "direction")
                .put("source_span", span(10, 14, "sent"))
                .put("normalized_value", "debit")
                .put("validation_state", "suggestion")
                .put("originating_stage", "analysis_advisory")
                .put("origin", "advisory_analyzer")
        )

    private fun field(name: String, sourceSpan: JSONObject, normalized: Any) = JSONObject()
        .put("field", name)
        .put("source_span", sourceSpan)
        .put("normalized_value", normalized)
        .put("validation_state", "valid")
        .put("originating_stage", "normalization")
        .put("origin", "slm")

    private fun span(start: Int, end: Int, text: String) = JSONObject()
        .put("start_scalar", start)
        .put("end_scalar", end)
        .put("text", text)

    private companion object {
        const val CONSOLIDATED_RELEASE = "pocketfinancer.sms-pipeline/1"
        const val SOURCE = "INR 10.00 sent from XX1234 to SHOP."
        const val NOW = 1_700_000_000_000L
        const val RECEIPT_TIME = NOW - 1_000
        const val SOURCE_ID = "review-source"
        const val ACCOUNT_ID = "account-id"
        const val OPERATION_ID = "11111111-1111-4111-8111-111111111111"
        const val EVENT_ID = "22222222-2222-4222-8222-222222222222"
        const val REVIEW_ID = "33333333-3333-4333-8333-333333333333"
        const val ACTION_ID = "44444444-4444-4444-8444-444444444444"
    }
}
