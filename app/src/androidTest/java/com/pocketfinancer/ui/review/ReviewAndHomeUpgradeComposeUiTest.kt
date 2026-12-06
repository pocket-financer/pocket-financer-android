package com.pocketfinancer.ui.review

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.repository.DuplicateWindowTransactionSummary
import com.pocketfinancer.data.repository.SmsFieldCorrection
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.data.repository.SmsReviewFieldEvidence
import com.pocketfinancer.data.repository.SmsReviewGrounding
import com.pocketfinancer.data.repository.SmsReviewRetainedEvidence
import com.pocketfinancer.pipeline.sms.SmsContractAssets
import com.pocketfinancer.ui.home.PrimaryCurrencyConfirmationBanner
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewAndHomeUpgradeComposeUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun ambiguousAccountBanner_requiresSelectionAndPassesSelectedAccountId() {
        val raw = "Rs.500.00 debited from A/c XX1234 at Coffee Shop"
        val details = reviewDetails(
            rawMessage = raw,
            reasonCodesJson = """["account_ambiguous"]""",
            accounts = listOf(
                AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank"),
                AccountEntity("acct-2", "ICICI XX1234", "ICICI", "bank")
            )
        )
        var capturedAction: SmsReviewAction? = null
        var capturedCorrections: List<SmsFieldCorrection> = emptyList()

        composeRule.setContent {
            PocketFinancerTheme {
                GroundedReviewBody(
                    details = details,
                    loading = false,
                    error = null,
                    onResolveGrounded = { action, corrections ->
                        capturedAction = action
                        capturedCorrections = corrections
                    },
                    onRetry = {},
                    onLookupMatchingAccounts = { listOf("acct-1", "acct-2") }
                )
            }
        }

        composeRule.onNodeWithTag("review_account_ambiguous_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("review_confirm_button")
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.onNodeWithTag("review_ambiguous_account_acct-2")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("review_confirm_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeRule.runOnIdle {
            assertEquals(SmsReviewAction.CORRECT, capturedAction)
            val accountIdCorrection = capturedCorrections.first { it.field == "account_id" }
            assertEquals("\"acct-2\"", accountIdCorrection.newValueJson)
        }
    }

    @Test
    fun possibleDuplicateBanner_displaysMatchingTransactionAndDismissesAsReject() {
        val raw = "Rs.500.00 debited from A/c XX1234 at Coffee Roasters"
        val details = reviewDetails(
            rawMessage = raw,
            reasonCodesJson = """["possible_duplicate"]""",
            accounts = listOf(AccountEntity("acct-1", "HDFC XX1234", "HDFC", "bank")),
            duplicateMatches = listOf(
                DuplicateWindowTransactionSummary(
                    transactionId = "tx-dup-1",
                    merchant = "Coffee Roasters",
                    direction = "debit",
                    amountMinorUnits = 50_000L,
                    currencyCode = "INR",
                    accountId = "acct-1",
                    accountLabel = "HDFC XX1234",
                    occurredAtEpochMs = 10_000L
                )
            )
        )
        var capturedAction: SmsReviewAction? = null

        composeRule.setContent {
            PocketFinancerTheme {
                GroundedReviewBody(
                    details = details,
                    loading = false,
                    error = null,
                    onResolveGrounded = { action, _ -> capturedAction = action },
                    onRetry = {},
                    onLookupMatchingAccounts = { listOf("acct-1") },
                    onLookupDuplicates = { _, _, _, _, _ -> details.duplicateMatches }
                )
            }
        }

        composeRule.onNodeWithTag("review_duplicate_warning_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Possible duplicate within 5 minutes")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Coffee Roasters")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Confirm as separate transaction")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Dismiss as duplicate")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle {
            assertEquals(SmsReviewAction.REJECT, capturedAction)
        }
    }

    @Test
    fun upgradePrimaryCurrencyBanner_selectsCurrencyAndConfirms() {
        var confirmedCode: String? = null
        composeRule.setContent {
            PocketFinancerTheme {
                var selected by remember { mutableStateOf("INR") }
                PrimaryCurrencyConfirmationBanner(
                    selectedCurrency = selected,
                    pendingAlertCount = 2,
                    onSelectCurrency = { selected = it },
                    onConfirm = { confirmedCode = selected }
                )
            }
        }

        composeRule.onNodeWithText("Confirm your primary currency").assertIsDisplayed()
        composeRule.onNodeWithText("Primary currency: INR").performClick()
        composeRule.onNodeWithText("USD").performClick()
        composeRule.onNodeWithText("Confirm USD").assertIsDisplayed().performClick()

        composeRule.runOnIdle {
            assertEquals("USD", confirmedCode)
            assertTrue(confirmedCode == "USD")
        }
    }

    private fun reviewDetails(
        rawMessage: String,
        reasonCodesJson: String,
        accounts: List<AccountEntity>,
        duplicateMatches: List<DuplicateWindowTransactionSummary> = emptyList()
    ): SmsReviewDetails {
        val amountStart = rawMessage.indexOf("500.00")
        val amountSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, amountStart),
            rawMessage.codePointCount(0, amountStart + "500.00".length)
        )
        val dirStart = rawMessage.indexOf("debited")
        val dirSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, dirStart),
            rawMessage.codePointCount(0, dirStart + "debited".length)
        )
        val accStart = rawMessage.indexOf("XX1234")
        val accSpan = SmsReviewGrounding.span(
            rawMessage,
            rawMessage.codePointCount(0, accStart),
            rawMessage.codePointCount(0, accStart + "XX1234".length)
        )
        val retained = SmsReviewRetainedEvidence(
            furthestStage = "persistence_gate",
            primaryCurrency = "INR",
            receiptTimestampEpochMs = 10_000L,
            receiptProvenance = "platform_received",
            slmFields = mapOf(
                "amount" to SmsReviewFieldEvidence(
                    field = "amount",
                    sourceSpan = amountSpan,
                    normalizedValueJson = JSONObject().put("minor_units", 50_000L).put("currency", "INR").toString(),
                    validationState = "valid",
                    originatingStage = "extractor",
                    origin = "slm"
                ),
                "direction" to SmsReviewFieldEvidence(
                    field = "direction",
                    sourceSpan = dirSpan,
                    normalizedValueJson = JSONObject.quote("debit"),
                    validationState = "valid",
                    originatingStage = "extractor",
                    origin = "slm"
                ),
                "account" to SmsReviewFieldEvidence(
                    field = "account",
                    sourceSpan = accSpan,
                    normalizedValueJson = JSONObject.quote("1234"),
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
            draftCorrections = emptyList(),
            retainedEvidence = retained,
            windowDuplicateMatchCount = duplicateMatches.size,
            duplicateMatches = duplicateMatches
        )
    }
}
