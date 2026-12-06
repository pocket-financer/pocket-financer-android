package com.pocketfinancer.ui.transactions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.ui.review.GroundedEditorDraft
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.review.GroundedEditorMode
import com.pocketfinancer.ui.review.GroundedField
import com.pocketfinancer.ui.review.UnifiedGroundedEditorContent
import com.pocketfinancer.ui.theme.AppearanceMode
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Phase4TimelineAndEditorComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 5)
    private val accounts = listOf(
        Account("acct-hdfc", "HDFC Bank XX4821", "HDFC", "bank")
    )

    private fun sampleTransactions(): List<Transaction> = listOf(
        Transaction(
            id = "tx-1",
            amount = 1_240.0,
            merchant = "Blue Tokai Coffee",
            type = TransactionType.DEBIT,
            date = LocalDate.of(2026, 12, 5).atTime(18, 42).toInstant(utc).toEpochMilli(),
            accountId = "acct-hdfc",
            accountLabel = "HDFC Bank XX4821",
            currencyCode = "INR",
            rawMessage = "INR 1240.00 debited from HDFC A/c XX4821 at Blue Tokai Coffee",
            sender = "VM-HDFCBK"
        ),
        Transaction(
            id = "tx-2",
            amount = 50_000.0,
            merchant = "Acme Payroll",
            type = TransactionType.CREDIT,
            date = LocalDate.of(2026, 12, 5).atTime(9, 15).toInstant(utc).toEpochMilli(),
            accountId = "acct-hdfc",
            accountLabel = "HDFC Bank XX4821",
            currencyCode = "INR",
            rawMessage = "INR 50000.00 credited to HDFC A/c XX4821 from Acme Payroll",
            sender = "VM-HDFCBK"
        )
    )

    @Test
    fun verticalTimelineChrome_filters_pinnedReviewCard_and_daySpineRenderCleanly() {
        val txs = sampleTransactions()
        var isSearching by mutableStateOf(false)
        var query by mutableStateOf("")
        var direction by mutableStateOf(TimelineDirectionFilter.ALL)
        var selectedAcc by mutableStateOf(TIMELINE_ALL_ACCOUNTS_FILTER)
        var openedReviewId by mutableStateOf<String?>(null)
        var clickedTxId by mutableStateOf<String?>(null)

        val reviewCase = SmsReviewCaseEntity(
            id = "rev-1",
            sourceId = "src-1",
            currentOperationId = "op-1",
            state = "open",
            revision = 1L,
            reasonCodesJson = "[\"missing_merchant\"]",
            draftJson = null,
            stableEventIdsJson = "[]",
            createdAt = 1_000L,
            updatedAt = 2_000L
        )

        composeRule.setContent {
            val groups = TimelineLedgerMath.filterAndGroup(
                transactions = txs,
                directionFilter = direction,
                selectedAccountFilter = selectedAcc,
                searchQuery = query,
                accounts = accounts,
                primaryCurrency = "INR",
                today = today,
                zoneId = utc
            )
            PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                Column(modifier = Modifier.fillMaxSize()) {
                    TransactionsTopChrome(
                        isSearching = isSearching,
                        searchQuery = query,
                        focusRequester = remember { FocusRequester() },
                        directionFilter = direction,
                        accounts = accounts,
                        selectedAccountId = selectedAcc,
                        hasUnassignedAccounts = true,
                        isSyncActive = false,
                        onOpenSearch = { isSearching = true },
                        onCloseSearch = {
                            isSearching = false
                            query = ""
                        },
                        onSearchQueryChange = { query = it },
                        onSyncClick = {},
                        onSelectDirection = { direction = it },
                        onSelectAccount = { selectedAcc = it }
                    )
                    PinnedNeedsReviewCard(
                        reviewCases = listOf(reviewCase),
                        onOpenReview = { openedReviewId = it }
                    )
                    groups.forEach { group ->
                        DayHeaderRow(
                            dateText = group.heading,
                            currencyTotals = group.currencyTotals,
                            isoDate = group.isoDate,
                            isHighlighted = group.isoDate == "2026-12-05"
                        )
                        TimelineDaySpineSection(
                            group = group,
                            accountsById = accounts.associateBy { it.id },
                            primaryCurrency = "INR",
                            onSelectTransaction = { clickedTxId = it.id }
                        )
                    }
                }
            }
        }

        // Verify sticky header, pinned review card, and highlighted date header
        composeRule.onNodeWithText("Transactions").assertIsDisplayed()
        composeRule.onNodeWithText("CHRONOLOGICAL TIMELINE").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline-needs-review-card").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline-review-item-rev-1").performClick()
        assertEquals("rev-1", openedReviewId)

        // Tap transaction entry on timeline spine
        composeRule.onNodeWithTag("timeline-entry-tx-1").assertIsDisplayed().performClick()
        assertEquals("tx-1", clickedTxId)

        // Direction filter switches to In -> only credit entry remains
        composeRule.onNodeWithTag("timeline-dir-in").performClick()
        composeRule.onNodeWithTag("timeline-entry-tx-2").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline-entry-tx-1").assertDoesNotExist()

        // Search expands inline and filters
        composeRule.onNodeWithTag("timeline-dir-all").performClick()
        composeRule.onNodeWithTag("timeline-open-search").performClick()
        composeRule.onNodeWithTag("timeline-search-input").performTextInput("Blue Tokai")
        composeRule.onNodeWithTag("timeline-entry-tx-1").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline-entry-tx-2").assertDoesNotExist()
        composeRule.onNodeWithTag("timeline-search-close").performClick()
    }

    @Test
    fun verifiedLedgerReceipt_showsSeparateLocalEvidenceCard_and_triggersEditAndDelete() {
        val tx = sampleTransactions().first()
        var editClicked = false
        var deleteClicked = false

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.DARK) {
                VerifiedLedgerReceiptContent(
                    transaction = tx,
                    accounts = accounts,
                    primaryCurrency = "INR",
                    onEdit = { editClicked = true },
                    onRequestDelete = { deleteClicked = true },
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("verified-ledger-receipt").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt-hero-amount").assertTextContains("−₹1,240")
        composeRule.onNodeWithTag("receipt-source-evidence-card").assertIsDisplayed()
        composeRule.onNodeWithText("VM-HDFCBK").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt-edit-button").performClick()
        assertTrue(editClicked)
        composeRule.onNodeWithTag("receipt-delete-button").performClick()
        assertTrue(deleteClicked)
    }

    @Test
    fun unifiedGroundedEditor_supportsReviewAndEdit_withDirectionFallbackAndManualDisclosure() {
        val raw = "INR 1240.00 debited from HDFC XX4821 at Blue Tokai"
        var draft by mutableStateOf(
            GroundedEditorDraft(
                mode = GroundedEditorMode.REVIEW,
                sourceText = raw,
                sender = "VM-HDFCBK",
                receivedAtLabel = "2026-12-05 · 18:42",
                reasonSummary = "Low confidence counterparty",
                currencyCode = "INR",
                tokens = GroundedEditorEngine.tokenize(raw),
                activeField = GroundedField.MERCHANT
            )
        )
        var primaryClicked = false
        var secondaryClicked = false

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                UnifiedGroundedEditorContent(
                    draft = draft,
                    accounts = accounts,
                    onDraftChange = { draft = it },
                    onSecondaryAction = { secondaryClicked = true },
                    onPrimaryAction = { primaryClicked = true },
                    onClose = {}
                )
            }
        }

        // Review mode context banner
        composeRule.onNodeWithTag("grounded-editor-eyebrow").assertTextContains("GROUNDED WORD REVIEW")
        composeRule.onNodeWithTag("grounded-editor-context-banner").assertIsDisplayed()
        composeRule.onNodeWithText("Why review: Low confidence counterparty").assertIsDisplayed()

        // Tap words for Merchant ("Blue" = 7, "Tokai" = 8)
        composeRule.onNodeWithTag("grounded-token-7").performClick()
        composeRule.onNodeWithTag("grounded-token-8").performClick()
        assertEquals("Blue Tokai", draft.resolvedMerchant())

        // Multi-word Amount ("INR" = 0, "1240.00" = 1)
        composeRule.onNodeWithTag("grounded-field-amount").performClick()
        composeRule.onNodeWithTag("grounded-token-0").performClick()
        composeRule.onNodeWithTag("grounded-token-1").performClick()
        assertEquals(listOf(0, 1), draft.amountTokenIndices)
        assertEquals(124_000L, draft.resolvedAmountMinorUnits())

        // Switch to Direction -> explicit Debit | Credit fallback bar appears!
        composeRule.onNodeWithTag("grounded-field-direction").performClick()
        composeRule.onNodeWithTag("grounded-direction-fallback-bar").assertIsDisplayed()
        composeRule.onNodeWithTag("grounded-dir-credit").performClick()
        assertEquals(TransactionType.CREDIT, draft.direction)
        // Tapping "debited" (2) infers Debit
        composeRule.onNodeWithTag("grounded-token-2").performClick()
        assertEquals(TransactionType.DEBIT, draft.direction)

        // Multi-word Account ("HDFC" = 4, "XX4821" = 5)
        composeRule.onNodeWithTag("grounded-field-account").performClick()
        composeRule.onNodeWithTag("grounded-token-4").performClick()
        composeRule.onNodeWithTag("grounded-token-5").performClick()
        assertEquals(listOf(4, 5), draft.accountTokenIndices)
        assertEquals("HDFC XX4821", draft.resolvedAccountReference(accounts))

        // Expand manual fallback disclosure
        composeRule.onNodeWithTag("grounded-manual-fallback-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("grounded-manual-merchant-input").performScrollTo().assertIsDisplayed()

        // Submit enabled and fires primary callback
        composeRule.onNodeWithTag("grounded-editor-primary").performScrollTo().assertIsEnabled().performClick()
        assertTrue(primaryClicked)
        composeRule.onNodeWithTag("grounded-editor-secondary").performScrollTo().performClick()
        assertTrue(secondaryClicked)
    }

    @Test
    fun timelineTimePill_staysSingleLine_and_centeredOverSpine_underLargeFontScaleAnd12HourTimes() {
        val txs = sampleTransactions()
        var measuredRailWidth = 0.dp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.8f)
            ) {
                val railWidth = rememberTimelineRailWidth(listOf("10:45 AM", "9:15 AM"))
                measuredRailWidth = railWidth
                PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        TimelineEntryRow(
                            transaction = txs[0],
                            accountDisplay = "HDFC ··4821",
                            primaryCurrency = "INR",
                            onClick = {},
                            railWidth = railWidth,
                            timeText = "10:45 AM"
                        )
                        TimelineEntryRow(
                            transaction = txs[1],
                            accountDisplay = "HDFC ··4821",
                            primaryCurrency = "INR",
                            onClick = {},
                            railWidth = railWidth,
                            timeText = "9:15 AM"
                        )
                    }
                }
            }
        }

        val pill1 = composeRule.onNodeWithTag("timeline-time-pill-tx-1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val pill2 = composeRule.onNodeWithTag("timeline-time-pill-tx-2", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val rail1 = composeRule.onNodeWithTag("timeline-time-rail-tx-1", useUnmergedTree = true)
            .getBoundsInRoot()

        assertTrue(measuredRailWidth > TIMELINE_RAIL_MIN_WIDTH)
        assertTrue((pill1.right - pill1.left) <= (rail1.right - rail1.left) + 0.5.dp)
        // Both pills remain single-line height (2 lines at 1.8x fontScale would exceed 38dp)
        assertTrue((pill1.bottom - pill1.top) < 34.dp)
        assertTrue((pill2.bottom - pill2.top) < 34.dp)
        // Both pills share the exact same horizontal center
        val center1 = (pill1.left + pill1.right) / 2f
        val center2 = (pill2.left + pill2.right) / 2f
        assertTrue(kotlin.math.abs((center1 - center2).value) < 1f)
    }
}
