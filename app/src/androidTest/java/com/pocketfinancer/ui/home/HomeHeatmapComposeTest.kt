package com.pocketfinancer.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.ui.theme.AppearanceMode
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import com.pocketfinancer.ui.transactions.DayHeaderRow
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeHeatmapComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate.of(2026, 12, 5)
    private val utc = ZoneOffset.UTC

    private fun sampleTransactions(): List<Transaction> = listOf(
        Transaction(
            id = "tx-1",
            amount = 1_240.0,
            merchant = "Blue Tokai Coffee",
            type = TransactionType.DEBIT,
            date = LocalDate.of(2026, 12, 4).atTime(10, 15).toInstant(utc).toEpochMilli(),
            accountId = "acct-hdfc",
            accountLabel = "HDFC ••4821",
            currencyCode = "INR",
            rawMessage = "Rs 1240 spent at Blue Tokai",
            sender = "VM-HDFCBK"
        ),
        Transaction(
            id = "tx-2",
            amount = 50_000.0,
            merchant = "Acme Payroll",
            type = TransactionType.CREDIT,
            date = LocalDate.of(2026, 12, 2).atTime(9, 0).toInstant(utc).toEpochMilli(),
            accountId = "acct-hdfc",
            accountLabel = "HDFC ••4821",
            currencyCode = "INR",
            rawMessage = "INR 50000 credited",
            sender = "VM-HDFCBK"
        )
    )

    @Test
    fun modeSwitch_daySelection_reset_and_timelineJumpEnablement_workInLightAndDark() {
        val txs = sampleTransactions()
        var mode by mutableStateOf(HeatmapMode.OUT)
        var selectedDay by mutableStateOf<String?>(null)
        var jumpedDay by mutableStateOf<String?>(null)
        var openedMonth by mutableStateOf<String?>(null)
        var appearance by mutableStateOf(AppearanceMode.LIGHT)

        composeRule.setContent {
            val state = CashFlowHeatmapMath.buildState(
                transactions = txs,
                primaryCurrency = "INR",
                selectedCurrency = "INR",
                mode = mode,
                selectedDayIso = selectedDay,
                today = today,
                zoneId = utc
            )
            PocketFinancerTheme(appearanceMode = appearance) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    CashFlowHeatmapCard(
                        state = state,
                        onSelectMode = { mode = it },
                        onSelectCurrency = {},
                        onDayClick = { iso ->
                            selectedDay = if (selectedDay == iso) null else iso
                        },
                        onResetDay = { selectedDay = null },
                        onMonthClick = { openedMonth = it }
                    )
                    HomeActivitySection(
                        heatmapState = state,
                        onJumpToTimeline = { jumpedDay = state.timelineJump.targetIsoDate },
                        onTransactionClick = {}
                    )
                }
            }
        }

        // Default OUT mode shows current month outflow
        composeRule.onNodeWithTag("heatmap-context-label").assertTextContains("DEC 2026 · THIS MONTH")
        composeRule.onNodeWithTag("heatmap-hero-amount").assertTextContains("−₹1,240")

        // Switch to IN mode
        composeRule.onNodeWithTag("heatmap-mode-in").performClick()
        composeRule.onNodeWithTag("heatmap-hero-amount").assertTextContains("+₹50,000")

        // Switch to NET mode
        composeRule.onNodeWithTag("heatmap-mode-net").performClick()
        composeRule.onNodeWithTag("heatmap-hero-amount").assertTextContains("+₹48,760")

        // Switch back to OUT and tap populated day (2026-12-04)
        composeRule.onNodeWithTag("heatmap-mode-out").performClick()
        composeRule.onNodeWithTag("heatmap-day-2026-12-04").performScrollTo().performClick()
        composeRule.onNodeWithTag("heatmap-reset-day").assertIsDisplayed()
        composeRule.onNodeWithTag("home-activity-row-tx-1").assertIsDisplayed()
        composeRule.onNodeWithTag("home-timeline-jump-button")
            .assertIsEnabled()
            .performClick()
        assertEquals("2026-12-04", jumpedDay)

        // Tap an empty day (2026-12-03): empty copy shown and Timeline jump disabled
        composeRule.onNodeWithTag("heatmap-day-2026-12-03").performScrollTo().performClick()
        composeRule.onNodeWithTag("home-activity-empty")
            .assertTextContains("No verified entries on this day")
        composeRule.onNodeWithTag("home-timeline-jump-button").assertIsNotEnabled()

        // Tap Reset clears selection back to current month
        composeRule.onNodeWithTag("heatmap-reset-day").performClick()
        composeRule.onNodeWithTag("heatmap-context-label").assertTextContains("DEC 2026 · THIS MONTH")

        // Tap DEC month header opens monthly statement callback
        composeRule.onNodeWithTag("heatmap-month-2026-12").performScrollTo().performClick()
        assertEquals("2026-12", openedMonth)

        // Switch to Carbon Dark and verify card renders cleanly
        composeRule.runOnUiThread { appearance = AppearanceMode.DARK }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cash-flow-heatmap-card").assertIsDisplayed()
    }

    @Test
    fun monthlyStatementContent_needsReviewStrip_and_jumpedDayHeader_renderCleanly() {
        val accounts = listOf(Account("acct-hdfc", "HDFC ••4821", "HDFC", "bank"))
        val statement = CashFlowHeatmapMath.computeMonthlyStatement(
            monthKey = "2026-12",
            transactions = sampleTransactions(),
            accounts = accounts,
            primaryCurrency = "INR",
            activeCurrency = "INR",
            zoneId = utc
        )
        var reviewClicked = false
        var closed = false

        composeRule.setContent {
            PocketFinancerTheme(appearanceMode = AppearanceMode.DARK) {
                Column(modifier = Modifier.fillMaxSize()) {
                    HomeNeedsReviewStrip(
                        openReviewCount = 2,
                        onClick = { reviewClicked = true }
                    )
                    DayHeaderRow(
                        dateText = "Fri, 4 Dec",
                        debitTotal = 1_240.0,
                        creditTotal = 0.0,
                        isoDate = "2026-12-04",
                        isHighlighted = true
                    )
                    MonthlyStatementContent(
                        statement = statement,
                        onClose = { closed = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        composeRule.onNodeWithTag("home-needs-review-strip").assertIsDisplayed().performClick()
        assertTrue(reviewClicked)

        composeRule.onNodeWithTag("timeline-day-header-2026-12-04").assertIsDisplayed()
        composeRule.onNodeWithText("· JUMPED").assertIsDisplayed()

        composeRule.onNodeWithTag("monthly-statement-sheet").assertIsDisplayed()
        composeRule.onNodeWithText("December 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Blue Tokai Coffee").assertIsDisplayed()
        composeRule.onNodeWithText("HDFC ••4821").assertIsDisplayed()
        composeRule.onNodeWithTag("monthly-statement-close").performClick()
        assertTrue(closed)
    }
}
