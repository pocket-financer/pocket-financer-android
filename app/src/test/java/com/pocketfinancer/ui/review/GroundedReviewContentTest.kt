package com.pocketfinancer.ui.review

import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.SmsFieldCorrection
import com.pocketfinancer.data.repository.SmsFieldGroundingClassification
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.data.repository.SmsReviewFieldEvidence
import com.pocketfinancer.data.repository.SmsReviewGrounding
import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.data.repository.SmsReviewRetainedEvidence
import com.pocketfinancer.pipeline.sms.SmsContractAssets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundedReviewContentTest {

    @Test
    fun `ambiguous account seed requires explicit choice and forwards selected account_id`() {
        val rawMessage = "Rs.500.00 debited from A/c XX1234 at Coffee Shop"
        val details = buildDetails(
            rawMessage = rawMessage,
            reasonCodesJson = """["account_ambiguous"]""",
            accounts = listOf(
                AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank"),
                AccountEntity("acct-2", "ICICI XX1234", "ICICI", "bank")
            ),
            accountRef = "1234"
        )
        val seed = automaticReviewSeed(details, details.retainedEvidence!!)
        assertEquals(ReviewAccountMode.EXISTING, seed.initialAccountMode)
        assertNull(seed.initialSelectedAccountId)
        assertEquals(listOf("acct-1", "acct-2"), seed.initialMatchingAccountIds)

        val corrections = automaticReviewCorrections(
            working = seed.working,
            selections = seed.selections,
            selectedAccountId = "acct-2"
        )
        val accountIdCorrection = corrections.first { it.field == "account_id" }
        assertEquals("\"acct-2\"", accountIdCorrection.newValueJson)
    }

    @Test
    fun `credit span with neutral payment word grounds credit direction cleanly`() {
        val rawMessage = "Payment of Rs. 500.00 received towards Credit Card XX1234"
        val paymentStart = rawMessage.indexOf("Payment")
        val receivedEnd = rawMessage.indexOf("received") + "received".length
        val span = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, paymentStart),
            rawMessage.codePointCount(0, receivedEnd)
        )
        val updated = updateAutomaticSelection(
            field = ReviewField.DIRECTION,
            span = span,
            current = AutomaticReviewWorking(
                amountMinorUnits = 50_000L,
                currency = "INR",
                direction = null,
                accountReference = "1234",
                counterparty = null
            )
        )
        assertNotNull(updated)
        assertEquals("credit", updated!!.direction)
    }

    @Test
    fun `review presentation formats human readable reasons and inbox amounts`() {
        assertEquals(
            "Possible duplicate within 5 minutes · Multiple local accounts matched",
            reviewReasonSummary("""["possible_duplicate","account_ambiguous"]""")
        )
        val item = SmsReviewInboxItem(
            reviewCase = SmsReviewCaseEntity(
                id = "rev-1",
                sourceId = "src-1",
                currentOperationId = "op-1",
                state = "open",
                revision = 0L,
                reasonCodesJson = """["possible_duplicate"]""",
                draftJson = null,
                stableEventIdsJson = "[]",
                createdAt = 1L,
                updatedAt = 1L
            ),
            sender = "AX-HDFCBK",
            receiptTimestampEpochMs = 1_000L,
            direction = "debit",
            amountMinorUnits = 12_500L,
            currency = "USD",
            counterparty = "Cloud Host"
        )
        val formatted = formatInboxItemAmount(item)
        assertNotNull(formatted)
        assertTrue(formatted!!.startsWith("−"))
        assertTrue(formatted.contains("125.00"))
    }

    @Test
    fun `seedForReview preserves foreign currency from retained evidence and draft corrections`() {
        val usdRaw = "USD 50.00 debited from A/c XX1234 at Cloud Host"
        val usdDetails = buildDetails(
            rawMessage = usdRaw,
            reasonCodesJson = """["counterparty_missing"]""",
            accounts = listOf(AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank")),
            accountRef = "1234",
            amountText = "50.00",
            amountMinorUnits = 5_000L,
            currency = "USD",
            primaryCurrency = "INR"
        )
        val usdDraft = GroundedEditorEngine.seedForReview(usdDetails, "Review")
        assertEquals("USD", usdDraft.currencyCode)
        assertEquals(5_000L, usdDraft.resolvedAmountMinorUnits())
        val usdCorrections = GroundedEditorEngine.toReviewFieldCorrections(usdDraft)
        val usdAmountJson = JSONObject(usdCorrections.first { it.field == "amount" }.newValueJson)
        assertEquals("USD", usdAmountJson.getString("currency"))
        assertEquals(5_000L, usdAmountJson.getLong("minor_units"))

        // Zero-decimal currency (JPY) saved in draft correction overrides retained INR primary
        val jpyRaw = "JPY 1500 debited from A/c XX1234 at Tokyo Mart"
        val jpyStart = jpyRaw.indexOf("1500")
        val jpySpan = SmsReviewGrounding.span(
            jpyRaw,
            jpyRaw.codePointCount(0, jpyStart),
            jpyRaw.codePointCount(0, jpyStart + "1500".length)
        )
        val jpyDetails = buildDetails(
            rawMessage = jpyRaw,
            reasonCodesJson = """["currency_ungrounded"]""",
            accounts = listOf(AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank")),
            accountRef = "1234",
            amountText = "1500",
            amountMinorUnits = 150_000L,
            currency = "INR",
            primaryCurrency = "INR",
            draftCorrections = listOf(
                SmsFieldCorrection(
                    field = "amount",
                    classification = SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS,
                    previousRevisionId = null,
                    candidateId = null,
                    evidenceJson = JSONObject()
                        .put("start_scalar", jpySpan.startScalar)
                        .put("end_scalar", jpySpan.endScalar)
                        .put("text", jpySpan.text)
                        .toString(),
                    newValueJson = JSONObject()
                        .put("minor_units", 1_500L)
                        .put("currency", "JPY")
                        .toString()
                )
            )
        )
        val jpyDraft = GroundedEditorEngine.seedForReview(jpyDetails, "Review")
        assertEquals("JPY", jpyDraft.currencyCode)
        assertEquals(1_500L, jpyDraft.resolvedAmountMinorUnits())
        val jpyCorrections = GroundedEditorEngine.toReviewFieldCorrections(jpyDraft)
        val jpyAmountJson = JSONObject(jpyCorrections.first { it.field == "amount" }.newValueJson)
        assertEquals("JPY", jpyAmountJson.getString("currency"))
        assertEquals(1_500L, jpyAmountJson.getLong("minor_units"))
    }

    @Test
    fun `explicit direction override clears incompatible span while keeping neutral-word credit grounding`() {
        // 1. Opposite direction override: "debited" overridden to CREDIT clears incompatible span
        val debitRaw = "Rs.500.00 debited from A/c XX1234 at Coffee Shop"
        val debitDetails = buildDetails(
            rawMessage = debitRaw,
            reasonCodesJson = """["direction_ambiguous"]""",
            accounts = listOf(AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank")),
            accountRef = "1234"
        )
        val seededDebit = GroundedEditorEngine.seedForReview(debitDetails, "Review")
        assertEquals(TransactionType.DEBIT, seededDebit.direction)
        assertTrue(seededDebit.directionTokenIndices.isNotEmpty())

        val overriddenToCredit = GroundedEditorEngine.setExplicitDirection(seededDebit, TransactionType.CREDIT)
        assertEquals(TransactionType.CREDIT, overriddenToCredit.direction)
        assertTrue(overriddenToCredit.directionTokenIndices.isEmpty())
        val overriddenCorr = GroundedEditorEngine.toReviewFieldCorrections(overriddenToCredit)
            .first { it.field == "direction" }
        assertEquals("\"credit\"", overriddenCorr.newValueJson)
        assertNull(overriddenCorr.evidenceJson)
        assertEquals(
            SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE,
            overriddenCorr.classification
        )

        // 2. Neutral-word credit grounding: "Payment ... received" stays grounded for CREDIT and DEBIT
        val neutralRaw = "Payment of Rs. 500.00 received towards Credit Card XX1234"
        val neutralDetails = buildDetails(
            rawMessage = neutralRaw,
            reasonCodesJson = """["direction_ambiguous"]""",
            accounts = listOf(AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank")),
            accountRef = "1234",
            directionText = "Payment of Rs. 500.00 received",
            directionWire = "credit"
        )
        val seededCredit = GroundedEditorEngine.seedForReview(neutralDetails, "Review")
        assertEquals(TransactionType.CREDIT, seededCredit.direction)
        assertTrue(seededCredit.directionTokenIndices.isNotEmpty())
        val creditCorr = GroundedEditorEngine.toReviewFieldCorrections(seededCredit)
            .first { it.field == "direction" }
        assertEquals("\"credit\"", creditCorr.newValueJson)
        assertNotNull(creditCorr.evidenceJson)
        assertTrue(
            SmsReviewGrounding.directionGrounded(
                "credit",
                JSONObject(creditCorr.evidenceJson!!).getString("text")
            )
        )
        assertEquals(
            SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS,
            creditCorr.classification
        )

        // Toggling to DEBIT on the neutral span keeps it grounded because "payment" is a neutral debit cue
        val switchedToDebit = GroundedEditorEngine.setExplicitDirection(seededCredit, TransactionType.DEBIT)
        assertEquals(TransactionType.DEBIT, switchedToDebit.direction)
        assertTrue(switchedToDebit.directionTokenIndices.isNotEmpty())
        val debitCorr = GroundedEditorEngine.toReviewFieldCorrections(switchedToDebit)
            .first { it.field == "direction" }
        assertEquals("\"debit\"", debitCorr.newValueJson)
        assertNotNull(debitCorr.evidenceJson)
        assertTrue(
            SmsReviewGrounding.directionGrounded(
                "debit",
                JSONObject(debitCorr.evidenceJson!!).getString("text")
            )
        )
    }

    private fun buildDetails(
        rawMessage: String,
        reasonCodesJson: String,
        accounts: List<AccountEntity>,
        accountRef: String,
        amountText: String = "500.00",
        amountMinorUnits: Long = 50_000L,
        currency: String = "INR",
        primaryCurrency: String = "INR",
        directionText: String = "debited",
        directionWire: String = "debit",
        draftCorrections: List<SmsFieldCorrection> = emptyList()
    ): SmsReviewDetails {
        val amountStart = rawMessage.indexOf(amountText)
        val amountSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, amountStart),
            rawMessage.codePointCount(0, amountStart + amountText.length)
        )
        val dirStart = rawMessage.indexOf(directionText)
        val dirSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, dirStart),
            rawMessage.codePointCount(0, dirStart + directionText.length)
        )
        val accStart = rawMessage.indexOf("XX1234")
        val accSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, accStart),
            rawMessage.codePointCount(0, accStart + "XX1234".length)
        )
        val retained = SmsReviewRetainedEvidence(
            furthestStage = "account_resolution",
            primaryCurrency = primaryCurrency,
            receiptTimestampEpochMs = 10_000L,
            receiptProvenance = "platform_received",
            slmFields = mapOf(
                "amount" to SmsReviewFieldEvidence(
                    field = "amount",
                    sourceSpan = amountSpan,
                    normalizedValueJson = JSONObject().put("minor_units", amountMinorUnits).put("currency", currency).toString(),
                    validationState = "valid",
                    originatingStage = "extractor",
                    origin = "slm"
                ),
                "direction" to SmsReviewFieldEvidence(
                    field = "direction",
                    sourceSpan = dirSpan,
                    normalizedValueJson = JSONObject.quote(directionWire),
                    validationState = "valid",
                    originatingStage = "extractor",
                    origin = "slm"
                ),
                "account" to SmsReviewFieldEvidence(
                    field = "account",
                    sourceSpan = accSpan,
                    normalizedValueJson = JSONObject.quote(accountRef),
                    validationState = "valid",
                    originatingStage = "extractor",
                    origin = "slm"
                )
            ),
            analyzerSuggestions = emptyList()
        )
        return SmsReviewDetails(
            reviewCase = SmsReviewCaseEntity(
                id = "rev-1",
                sourceId = "src-1",
                currentOperationId = "op-1",
                state = "open",
                revision = 0L,
                reasonCodesJson = reasonCodesJson,
                draftJson = null,
                stableEventIdsJson = "[]",
                createdAt = 10_000L,
                updatedAt = 10_000L
            ),
            source = AdmittedSmsSourceEntity(
                id = "src-1",
                sourceConnector = "android_sms",
                sourceMessageId = "provider:1",
                sourceProviderMessageId = "1",
                sourceFingerprint = "fp",
                sourceAlternateFingerprint = null,
                sender = "AX-HDFCBK",
                rawMessage = rawMessage,
                sourceTimestamp = 10_000L,
                messageType = 1,
                origin = "manual",
                admissionReceiptId = "rcpt-1",
                admittedAt = 10_000L,
                retentionState = "retained_review"
            ),
            operation = SmsProcessingOperationEntity(
                id = "op-1",
                sourceId = "src-1",
                parentOperationId = null,
                stableEventId = "evt-1",
                trigger = "manual",
                configurationJson = "{}",
                configurationHash = "hash",
                contractReleaseId = SmsContractAssets.RELEASE_ID,
                state = "retain_review",
                transitionSequence = 1L,
                ownerToken = null,
                ownerGeneration = 0L,
                claimExpiresAt = null,
                createdAt = 10_000L,
                updatedAt = 10_000L,
                settledAt = 10_000L,
                settlementReceiptJson = null,
                deletionEpoch = 0L
            ),
            trace = emptyList(),
            reconstructedResult = null,
            persistenceDecision = null,
            feedback = emptyList(),
            accounts = accounts,
            groundedProposal = null,
            draftProposal = null,
            draftCorrections = draftCorrections,
            retainedEvidence = retained
        )
    }
}
