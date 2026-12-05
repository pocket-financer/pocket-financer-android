package com.pocketfinancer.ui.home

import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class CashFlowHeatmapMathTest {
    private val utc = ZoneOffset.UTC

    @Test
    fun `percentile thresholds P28 P58 P84 resist large outliers`() {
        // 10 everyday spends plus a huge rent outlier (34,000)
        val values = listOf(
            250.0, 320.0, 410.0, 540.0, 680.0,
            820.0, 950.0, 1_150.0, 1_400.0, 34_000.0
        )
        val thresholds = CashFlowHeatmapMath.percentileThresholds(values)

        // floor(0.28 * 10) = 2 -> 410; floor(0.58 * 10) = 5 -> 820; floor(0.84 * 10) = 8 -> 1400
        assertEquals(410.0, thresholds.p28)
        assertEquals(820.0, thresholds.p58)
        assertEquals(1_400.0, thresholds.p84)

        // Everyday spends distribute cleanly across levels 1..3 despite the 34k rent spike!
        assertEquals(0, CashFlowHeatmapMath.levelFor(0.0, thresholds))
        assertEquals(1, CashFlowHeatmapMath.levelFor(320.0, thresholds))
        assertEquals(2, CashFlowHeatmapMath.levelFor(680.0, thresholds))
        assertEquals(3, CashFlowHeatmapMath.levelFor(1_150.0, thresholds))
        assertEquals(4, CashFlowHeatmapMath.levelFor(34_000.0, thresholds))
    }

    @Test
    fun `net mode uses separate positive and negative scales and marks balanced non-zero days`() {
        val today = LocalDate.of(2026, 12, 5)
        val transactions = listOf(
            tx("out-1", 500.0, "Swiggy", TransactionType.DEBIT, epochOn(2026, 12, 1)),
            tx("out-2", 2_500.0, "Electricity", TransactionType.DEBIT, epochOn(2026, 12, 2)),
            tx("in-1", 1_000.0, "Refund", TransactionType.CREDIT, epochOn(2026, 12, 3)),
            tx("in-2", 50_000.0, "Salary", TransactionType.CREDIT, epochOn(2026, 12, 4)),
            // Balanced day: 750 in and 750 out -> net == 0, count == 2
            tx("bal-out", 750.0, "Dinner Split", TransactionType.DEBIT, epochOn(2026, 12, 5)),
            tx("bal-in", 750.0, "Friend UPI", TransactionType.CREDIT, epochOn(2026, 12, 5))
        )

        val state = CashFlowHeatmapMath.buildState(
            transactions = transactions,
            primaryCurrency = "INR",
            selectedCurrency = null,
            mode = HeatmapMode.NET,
            selectedDayIso = null,
            today = today,
            zoneId = utc
        )

        val netOutStyle = state.cellStyleFor("2026-12-02")
        assertEquals(HeatmapCellTone.OUTFLOW, netOutStyle.tone)
        assertTrue(netOutStyle.level in 1..4)
        assertFalse(netOutStyle.balanced)

        val netInStyle = state.cellStyleFor("2026-12-04")
        assertEquals(HeatmapCellTone.INFLOW, netInStyle.tone)
        assertTrue(netInStyle.level in 1..4)
        assertFalse(netInStyle.balanced)

        val balancedStyle = state.cellStyleFor("2026-12-05")
        assertEquals(HeatmapCellTone.BALANCED, balancedStyle.tone)
        assertEquals(0, balancedStyle.level)
        assertTrue(balancedStyle.balanced)

        // Truly empty day stays EMPTY and not balanced
        val emptyStyle = state.cellStyleFor("2026-11-30")
        assertEquals(HeatmapCellTone.EMPTY, emptyStyle.tone)
        assertFalse(emptyStyle.balanced)
    }

    @Test
    fun `month blocks align Mon=0 to Sun=6, label January year crossings, and guarantee trailing 12-week window`() {
        // Day-1 zero-transaction case crossing year boundary: 2026-02-10 minus 12 weeks = 2025-11-18
        val today = LocalDate.of(2026, 2, 10)
        val blocks = CashFlowHeatmapMath.buildMonthBlocks(
            today = today,
            earliestTransactionDate = null
        )

        assertEquals(listOf("2025-11", "2025-12", "2026-01", "2026-02"), blocks.map { it.monthKey })
        assertEquals("NOV", blocks[0].label)
        assertEquals("DEC", blocks[1].label)
        assertEquals("JAN '26", blocks[2].label)
        assertEquals("FEB", blocks[3].label)

        // 2026-01-01 is a Thursday -> Mon=0, Tue=1, Wed=2, Thu=3
        val janFirstWeek = blocks[2].weeks.first()
        assertNull(janFirstWeek[0])
        assertNull(janFirstWeek[1])
        assertNull(janFirstWeek[2])
        assertEquals("2026-01-01", janFirstWeek[3])
        assertEquals("2026-01-04", janFirstWeek[6])

        // Current month stops cleanly at Today (2026-02-10)
        val febDates = blocks.last().weeks.flatten().filterNotNull()
        assertEquals("2026-02-01", febDates.first())
        assertEquals("2026-02-10", febDates.last())
    }

    @Test
    fun `multi-currency isolation never blends currencies and hides picker for single currency`() {
        val today = LocalDate.of(2026, 12, 5)
        val singleCurrency = CashFlowHeatmapMath.buildState(
            transactions = listOf(
                tx("1", 500.0, "Cafe", TransactionType.DEBIT, epochOn(2026, 12, 4), currency = "INR")
            ),
            primaryCurrency = "INR",
            selectedCurrency = null,
            mode = HeatmapMode.OUT,
            selectedDayIso = null,
            today = today,
            zoneId = utc
        )
        assertFalse(singleCurrency.showCurrencyPicker)
        assertEquals(listOf("INR"), singleCurrency.availableCurrencies)

        val mixedTransactions = listOf(
            tx("inr-1", 1_200.0, "Swiggy", TransactionType.DEBIT, epochOn(2026, 12, 4), currency = "INR"),
            tx("usd-1", 45.0, "Cloud Host", TransactionType.DEBIT, epochOn(2026, 12, 4), currency = "USD"),
            tx("usd-2", 200.0, "Client Payout", TransactionType.CREDIT, epochOn(2026, 12, 5), currency = "USD")
        )

        val inrState = CashFlowHeatmapMath.buildState(
            transactions = mixedTransactions,
            primaryCurrency = "INR",
            selectedCurrency = "INR",
            mode = HeatmapMode.OUT,
            selectedDayIso = null,
            today = today,
            zoneId = utc
        )
        assertTrue(inrState.showCurrencyPicker)
        assertEquals(listOf("INR", "USD"), inrState.availableCurrencies)
        assertEquals(1_200.0, inrState.heroOutflow)
        assertEquals(0.0, inrState.heroInflow)
        assertEquals(listOf("inr-1"), inrState.activityEntries.map { it.id })

        val usdState = CashFlowHeatmapMath.buildState(
            transactions = mixedTransactions,
            primaryCurrency = "INR",
            selectedCurrency = "USD",
            mode = HeatmapMode.NET,
            selectedDayIso = null,
            today = today,
            zoneId = utc
        )
        assertEquals("USD", usdState.activeCurrency)
        assertEquals(45.0, usdState.heroOutflow)
        assertEquals(200.0, usdState.heroInflow)
        assertEquals(155.0, usdState.heroNet)
        assertEquals(listOf("usd-2", "usd-1"), usdState.activityEntries.map { it.id })
    }

    @Test
    fun `selected day locks activity and disables timeline jump only on zero-entry day`() {
        val today = LocalDate.of(2026, 12, 5)
        val transactions = listOf(
            tx("1", 420.0, "Blue Tokai", TransactionType.DEBIT, epochOn(2026, 11, 29)),
            tx("2", 1_800.0, "Metro Pass", TransactionType.DEBIT, epochOn(2026, 12, 4))
        )

        // Default (no day selected): Timeline jump is enabled with no specific target date
        val defaultState = CashFlowHeatmapMath.buildState(
            transactions = transactions,
            primaryCurrency = "INR",
            selectedCurrency = null,
            mode = HeatmapMode.OUT,
            selectedDayIso = null,
            today = today,
            zoneId = utc
        )
        assertTrue(defaultState.timelineJump.enabled)
        assertEquals("Timeline", defaultState.timelineJump.label)
        assertNull(defaultState.timelineJump.targetIsoDate)

        // Populated day selected: Timeline jump enabled with formatted day label and targetIsoDate
        val populatedDay = CashFlowHeatmapMath.buildState(
            transactions = transactions,
            primaryCurrency = "INR",
            selectedCurrency = null,
            mode = HeatmapMode.OUT,
            selectedDayIso = "2026-11-29",
            today = today,
            zoneId = utc
        )
        assertTrue(populatedDay.timelineJump.enabled)
        assertEquals("Timeline (29 Nov)", populatedDay.timelineJump.label)
        assertEquals("2026-11-29", populatedDay.timelineJump.targetIsoDate)
        assertEquals(listOf("1"), populatedDay.activityEntries.map { it.id })

        // Empty day selected: Timeline jump disabled
        val emptyDay = CashFlowHeatmapMath.buildState(
            transactions = transactions,
            primaryCurrency = "INR",
            selectedCurrency = null,
            mode = HeatmapMode.OUT,
            selectedDayIso = "2026-12-01",
            today = today,
            zoneId = utc
        )
        assertFalse(emptyDay.timelineJump.enabled)
        assertEquals("Timeline", emptyDay.timelineJump.label)
        assertNull(emptyDay.timelineJump.targetIsoDate)
        assertTrue(emptyDay.activityEntries.isEmpty())
    }

    @Test
    fun `monthly statement aggregates top 5 outflow merchants and by-account split including unassigned`() {
        val accounts = listOf(
            Account("acct-hdfc", "HDFC ••4821", "HDFC", "bank"),
            Account("acct-icici", "ICICI ••9012", "ICICI", "credit_card")
        )
        val transactions = listOf(
            tx("1", 10_000.0, "Rent", TransactionType.DEBIT, epochOn(2026, 11, 2), accountId = "acct-hdfc"),
            tx("2", 2_000.0, "Swiggy", TransactionType.DEBIT, epochOn(2026, 11, 5), accountId = "acct-icici"),
            tx("3", 1_500.0, "Swiggy", TransactionType.DEBIT, epochOn(2026, 11, 8), accountId = "acct-icici"),
            tx("4", 1_800.0, "Amazon", TransactionType.DEBIT, epochOn(2026, 11, 10), accountId = "acct-icici"),
            tx("5", 900.0, "Uber", TransactionType.DEBIT, epochOn(2026, 11, 12), accountId = ""),
            tx("6", 600.0, "Netflix", TransactionType.DEBIT, epochOn(2026, 11, 14), accountId = "acct-icici"),
            tx("7", 300.0, "Pharmacy", TransactionType.DEBIT, epochOn(2026, 11, 15), accountId = "acct-hdfc"),
            tx("8", 50_000.0, "Salary", TransactionType.CREDIT, epochOn(2026, 11, 1), accountId = "acct-hdfc"),
            // Different currency and different month must be excluded
            tx("9", 999.0, "USD Host", TransactionType.DEBIT, epochOn(2026, 11, 16), currency = "USD"),
            tx("10", 5_000.0, "Dec Shop", TransactionType.DEBIT, epochOn(2026, 12, 1), accountId = "acct-hdfc")
        )

        val statement = CashFlowHeatmapMath.computeMonthlyStatement(
            monthKey = "2026-11",
            transactions = transactions,
            accounts = accounts,
            primaryCurrency = "INR",
            activeCurrency = "INR",
            zoneId = utc
        )

        assertEquals("November 2026", statement.fullLabel)
        assertEquals(17_100.0, statement.outflow)
        assertEquals(50_000.0, statement.inflow)
        assertEquals(32_900.0, statement.net)
        assertEquals(8, statement.count)

        // Top 5 outflow merchants ranked descending (Swiggy aggregated to 3,500; Pharmacy 300 omitted)
        assertEquals(
            listOf("Rent", "Swiggy", "Amazon", "Uber", "Netflix"),
            statement.topOutflowMerchants.map { it.merchant }
        )
        assertEquals(3_500.0, statement.topOutflowMerchants[1].amount)
        assertEquals(1f, statement.topOutflowMerchants[0].shareFraction)

        // By Account includes both owned accounts and Unassigned
        val accountMap = statement.byAccount.associateBy { it.label }
        assertEquals(10_300.0, accountMap["HDFC ••4821"]?.outflow)
        assertEquals(50_000.0, accountMap["HDFC ••4821"]?.inflow)
        assertEquals(5_900.0, accountMap["ICICI ••9012"]?.outflow)
        assertEquals(900.0, accountMap["Unassigned"]?.outflow)
        assertEquals(1, accountMap["Unassigned"]?.count)
    }

    @Test
    fun `compact formatters use INR Lakh and k scales and USD M and k scales`() {
        assertEquals("₹1.4L", CashFlowFormatters.formatAmount(140_000.0, "INR", compact = true))
        assertEquals("₹34.2k", CashFlowFormatters.formatAmount(34_200.0, "INR", compact = true))
        assertEquals("₹850", CashFlowFormatters.formatAmount(850.0, "INR", compact = true))
        assertEquals("$1.5M", CashFlowFormatters.formatAmount(1_500_000.0, "USD", compact = true))
        assertEquals("$2.4k", CashFlowFormatters.formatAmount(2_400.0, "USD", compact = true))
        assertEquals("−₹1,240", CashFlowFormatters.formatAmount(-1_240.0, "INR", signed = true))
        assertEquals("+₹50,000", CashFlowFormatters.formatAmount(50_000.0, "INR", signed = true))
    }

    private fun epochOn(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(10, 30).toInstant(utc).toEpochMilli()

    private fun tx(
        id: String,
        amount: Double,
        merchant: String,
        type: TransactionType,
        date: Long,
        accountId: String = "acct-1",
        accountLabel: String? = null,
        currency: String? = "INR"
    ) = Transaction(
        id = id,
        amount = amount,
        merchant = merchant,
        type = type,
        date = date,
        accountId = accountId,
        accountLabel = accountLabel,
        currencyCode = currency,
        rawMessage = "Synthetic SMS for $merchant",
        sender = "AX-SYNTH"
    )
}
