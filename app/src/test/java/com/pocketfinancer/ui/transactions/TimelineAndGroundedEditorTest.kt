package com.pocketfinancer.ui.transactions

import androidx.compose.ui.unit.dp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.review.GroundedEditorMode
import com.pocketfinancer.ui.review.GroundedField
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class TimelineAndGroundedEditorTest {
    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 5)

    private val accounts = listOf(
        Account("acct-hdfc", "HDFC Bank XX4821", "HDFC", "bank"),
        Account("acct-icici", "ICICI Card XX9012", "ICICI", "credit_card")
    )

    @Test
    fun `timeline locks monotonic newest-first days and intra-day entries with multi-currency safe daily totals`() {
        val transactions = listOf(
            // Deliberately out of order across days and times
            tx("old-1", 450.0, "Metro", TransactionType.DEBIT, epoch(2026, 12, 3, 9, 15), "acct-hdfc", "INR"),
            tx("today-early", 320.0, "Coffee", TransactionType.DEBIT, epoch(2026, 12, 5, 8, 51), "acct-hdfc", "INR"),
            tx("today-late", 1_240.0, "Dinner", TransactionType.DEBIT, epoch(2026, 12, 5, 18, 42), "acct-icici", "INR"),
            tx("today-usd", 45.0, "Cloud Host", TransactionType.DEBIT, epoch(2026, 12, 5, 14, 10), "acct-icici", "USD"),
            tx("today-in", 5_000.0, "Refund", TransactionType.CREDIT, epoch(2026, 12, 5, 12, 0), "acct-hdfc", "INR"),
            tx("yest-1", 800.0, "Groceries", TransactionType.DEBIT, epoch(2026, 12, 4, 17, 20), "acct-hdfc", "INR")
        )

        val groups = TimelineLedgerMath.filterAndGroup(
            transactions = transactions,
            directionFilter = TimelineDirectionFilter.ALL,
            selectedAccountFilter = TIMELINE_ALL_ACCOUNTS_FILTER,
            searchQuery = "",
            accounts = accounts,
            primaryCurrency = "INR",
            today = today,
            zoneId = utc
        )

        // Days strictly newest-first: TODAY -> YESTERDAY -> older
        assertEquals(listOf("2026-12-05", "2026-12-04", "2026-12-03"), groups.map { it.isoDate })
        assertTrue(groups[0].heading.startsWith("TODAY ·"))
        assertTrue(groups[1].heading.startsWith("YESTERDAY ·"))

        // Intra-day entries strictly newest-first: 18:42 -> 14:10 -> 12:00 -> 08:51
        assertEquals(
            listOf("today-late", "today-usd", "today-in", "today-early"),
            groups[0].entries.map { it.id }
        )

        // Multi-currency day totals are NEVER blended: INR and USD stay separate
        assertEquals(2, groups[0].currencyTotals.size)
        assertEquals("INR", groups[0].currencyTotals[0].currencyCode)
        assertEquals(5_000.0, groups[0].currencyTotals[0].inflow)
        assertEquals(1_560.0, groups[0].currencyTotals[0].outflow)
        assertEquals("USD", groups[0].currencyTotals[1].currencyCode)
        assertEquals(0.0, groups[0].currencyTotals[1].inflow)
        assertEquals(45.0, groups[0].currencyTotals[1].outflow)
    }

    @Test
    fun `timeline filters cleanly by direction, owned account, unassigned, and search query`() {
        val transactions = listOf(
            tx("1", 500.0, "Blue Tokai", TransactionType.DEBIT, epoch(2026, 12, 5, 10, 0), "acct-hdfc", "INR"),
            tx("2", 2_000.0, "Salary Bonus", TransactionType.CREDIT, epoch(2026, 12, 5, 9, 0), "acct-hdfc", "INR"),
            tx("3", 900.0, "Cab Ride", TransactionType.DEBIT, epoch(2026, 12, 4, 18, 0), "", "INR")
        )

        assertTrue(TimelineLedgerMath.hasUnassignedTransactions(transactions, accounts))

        val outOnly = TimelineLedgerMath.filterAndGroup(
            transactions = transactions,
            directionFilter = TimelineDirectionFilter.OUT,
            selectedAccountFilter = TIMELINE_ALL_ACCOUNTS_FILTER,
            searchQuery = "",
            accounts = accounts,
            primaryCurrency = "INR",
            today = today,
            zoneId = utc
        ).flatMap { it.entries }
        assertEquals(listOf("1", "3"), outOnly.map { it.id })

        val inOnly = TimelineLedgerMath.filterAndGroup(
            transactions = transactions,
            directionFilter = TimelineDirectionFilter.IN,
            selectedAccountFilter = TIMELINE_ALL_ACCOUNTS_FILTER,
            searchQuery = "",
            accounts = accounts,
            primaryCurrency = "INR",
            today = today,
            zoneId = utc
        ).flatMap { it.entries }
        assertEquals(listOf("2"), inOnly.map { it.id })

        val unassignedOnly = TimelineLedgerMath.filterAndGroup(
            transactions = transactions,
            directionFilter = TimelineDirectionFilter.ALL,
            selectedAccountFilter = TIMELINE_UNASSIGNED_ACCOUNT_FILTER,
            searchQuery = "",
            accounts = accounts,
            primaryCurrency = "INR",
            today = today,
            zoneId = utc
        ).flatMap { it.entries }
        assertEquals(listOf("3"), unassignedOnly.map { it.id })

        val searchByAccount = TimelineLedgerMath.filterAndGroup(
            transactions = transactions,
            directionFilter = TimelineDirectionFilter.ALL,
            selectedAccountFilter = TIMELINE_ALL_ACCOUNTS_FILTER,
            searchQuery = "4821",
            accounts = accounts,
            primaryCurrency = "INR",
            today = today,
            zoneId = utc
        ).flatMap { it.entries }
        assertEquals(listOf("1", "2"), searchByAccount.map { it.id })
    }

    @Test
    fun `grounded 4-field editor handles multi-word merchant, amount, and account with direction inference, explicit fallback, and cross-field unassignment`() {
        val raw = "INR 1,240.00 debited from HDFC Bank A/c *4821 at Blue Tokai Coffee"
        val tokens = GroundedEditorEngine.tokenize(raw)
        var draft = com.pocketfinancer.ui.review.GroundedEditorDraft(
            mode = GroundedEditorMode.REVIEW,
            sourceText = raw,
            sender = "VM-HDFCBK",
            receivedAtLabel = "2026-12-05 · 10:00",
            reasonSummary = "Missing merchant confirmation",
            currencyCode = "INR",
            tokens = tokens,
            activeField = GroundedField.MERCHANT
        )

        // Default hints say "Tap words" for Merchant, Amount, and Account
        assertEquals("Tap words", draft.fieldSummary(GroundedField.MERCHANT, accounts))
        assertEquals("Tap words", draft.fieldSummary(GroundedField.AMOUNT, accounts))
        assertEquals("Tap words", draft.fieldSummary(GroundedField.ACCOUNT, accounts))

        // Multi-word merchant: tap "Coffee" (11), "Blue" (9), "Tokai" (10) -> sorted ascending!
        draft = GroundedEditorEngine.tapToken(draft, 11, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 9, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 10, accounts)
        assertEquals(listOf(9, 10, 11), draft.merchantTokenIndices)
        assertEquals("Blue Tokai Coffee", draft.resolvedMerchant())

        // Multi-word Amount: tap "1,240.00" (1) and "INR" (0) -> sorted [0, 1], parses 124_000L!
        draft = GroundedEditorEngine.selectField(draft, GroundedField.AMOUNT)
        draft = GroundedEditorEngine.tapToken(draft, 1, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 0, accounts)
        assertEquals(listOf(0, 1), draft.amountTokenIndices)
        assertEquals("INR 1,240.00", draft.spanFor(GroundedField.AMOUNT)?.text)
        assertEquals(124_000L, draft.resolvedAmountMinorUnits())

        // Direction: tap "debited" (2) -> auto-infers DEBIT
        draft = GroundedEditorEngine.selectField(draft, GroundedField.DIRECTION)
        draft = GroundedEditorEngine.tapToken(draft, 2, accounts)
        assertEquals(listOf(2), draft.directionTokenIndices)
        assertEquals(TransactionType.DEBIT, draft.direction)

        // Explicit Debit | Credit fallback overrides direction cleanly
        draft = GroundedEditorEngine.setExplicitDirection(draft, TransactionType.CREDIT)
        assertEquals(TransactionType.CREDIT, draft.direction)
        draft = GroundedEditorEngine.setExplicitDirection(draft, TransactionType.DEBIT)

        // Multi-word Account: tap "*4821" (7), "HDFC" (4), "Bank" (5), "A/c" (6) -> sorted [4, 5, 6, 7]
        draft = GroundedEditorEngine.selectField(draft, GroundedField.ACCOUNT)
        draft = GroundedEditorEngine.tapToken(draft, 7, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 4, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 5, accounts)
        draft = GroundedEditorEngine.tapToken(draft, 6, accounts)
        assertEquals(listOf(4, 5, 6, 7), draft.accountTokenIndices)
        assertEquals("HDFC Bank A/c *4821", draft.resolvedAccountReference(accounts))
        assertEquals("HDFC Bank A/c *4821", draft.spanFor(GroundedField.ACCOUNT)?.text)
        assertEquals("acct-hdfc", draft.selectedAccountId)
        assertEquals("HDFC", GroundedEditorEngine.inferAccountBank("HDFC Bank A/c *4821"))
        assertEquals("credit_card", GroundedEditorEngine.inferAccountType("ICICI Card XX9012"))
        assertTrue(draft.canSubmitReview())

        // Toggling off one word ("Bank" = 5) keeps remaining words intact
        draft = GroundedEditorEngine.tapToken(draft, 5, accounts)
        assertEquals(listOf(4, 6, 7), draft.accountTokenIndices)
        assertEquals("HDFC A/c *4821", draft.resolvedAccountReference(accounts))

        // Cross-field unassignment: assign token 9 ("Blue") to Account -> removed from Merchant!
        draft = GroundedEditorEngine.tapToken(draft, 9, accounts)
        assertEquals(listOf(4, 6, 7, 9), draft.accountTokenIndices)
        assertEquals(listOf(10, 11), draft.merchantTokenIndices)
        assertEquals("Tokai Coffee", draft.resolvedMerchant())
    }

    @Test
    fun `edit mode auto-seeds word selections from saved transaction and expands fallback if SMS is missing`() {
        val saved = tx(
            id = "tx-edit",
            amount = 1_240.0,
            merchant = "Blue Tokai",
            type = TransactionType.DEBIT,
            date = epoch(2026, 12, 5, 11, 30),
            accountId = "acct-hdfc",
            currency = "INR",
            rawMessage = "INR 1240.00 debited from HDFC A/c XX4821 to Blue Tokai on 05-Dec"
        )

        val seeded = GroundedEditorEngine.seedForEdit(
            transaction = saved,
            accounts = accounts,
            primaryCurrency = "INR",
            zoneId = utc
        )
        assertEquals(GroundedEditorMode.EDIT, seeded.mode)
        assertEquals(TransactionType.DEBIT, seeded.direction)
        assertEquals("acct-hdfc", seeded.selectedAccountId)
        assertEquals("Blue Tokai", seeded.resolvedMerchant())
        assertEquals(124_000L, seeded.resolvedAmountMinorUnits())
        assertTrue(seeded.directionTokenIndices.isNotEmpty())
        assertTrue(seeded.accountTokenIndices.isNotEmpty())
        assertFalse(seeded.manualFallbackExpanded)
        assertTrue(seeded.canSubmitEdit(accounts))

        // Blank rawMessage auto-expands manual fallback so edit is still solvable
        val missingSource = saved.copy(rawMessage = "")
        val seededEmpty = GroundedEditorEngine.seedForEdit(
            transaction = missingSource,
            accounts = accounts,
            primaryCurrency = "INR",
            zoneId = utc
        )
        assertTrue(seededEmpty.tokens.isEmpty())
        assertTrue(seededEmpty.manualFallbackExpanded)
        assertEquals("Blue Tokai", seededEmpty.resolvedMerchant())
        assertEquals(124_000L, seededEmpty.resolvedAmountMinorUnits())
        assertTrue(seededEmpty.canSubmitEdit(accounts))

        // Unknown word for direction returns null inference
        assertNull(GroundedEditorEngine.inferDirectionFromWord("merchant"))
        assertEquals(TransactionType.CREDIT, GroundedEditorEngine.inferDirectionFromWord("Refunded"))
    }

    @Test
    fun `timeline spine center tracks rail width and formats 24h HHmm times consistently`() {
        assertEquals("08:51", TimelineLedgerMath.formatEntryTime(epoch(2026, 12, 5, 8, 51), utc))
        assertEquals("18:42", TimelineLedgerMath.formatEntryTime(epoch(2026, 12, 5, 18, 42), utc))
        assertEquals(TIMELINE_HORIZONTAL_PADDING + TIMELINE_RAIL_MIN_WIDTH / 2f, timelineSpineCenterX(TIMELINE_RAIL_MIN_WIDTH))
        assertEquals(16.dp + 40.dp, timelineSpineCenterX(80.dp))
    }

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).toInstant(utc).toEpochMilli()

    private fun tx(
        id: String,
        amount: Double,
        merchant: String,
        type: TransactionType,
        date: Long,
        accountId: String,
        currency: String,
        rawMessage: String = "Synthetic SMS for $merchant"
    ) = Transaction(
        id = id,
        amount = amount,
        merchant = merchant,
        type = type,
        date = date,
        accountId = accountId,
        accountLabel = accounts.firstOrNull { it.id == accountId }?.name,
        currencyCode = currency,
        rawMessage = rawMessage,
        sender = "VM-HDFCBK"
    )
}
