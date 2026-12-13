package com.pocketfinancer

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.setup.FakeSharedPreferences
import com.pocketfinancer.ui.home.CashFlowHeatmapMath
import com.pocketfinancer.ui.review.GroundedEditorDraft
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.review.GroundedEditorMode
import com.pocketfinancer.ui.review.GroundedField
import com.pocketfinancer.ui.smsprocessing.formatAlertProvenanceLabel
import com.pocketfinancer.ui.transactions.formatReceiptChannelLabel
import com.pocketfinancer.ui.transactions.parseManualAmountMinorUnits
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertPipelineV2VerificationTest {

    @Test
    fun `global mode defaults bankSmsEnabled by locale and preserves existing SMS on upgrade`() {
        val originalLocale = Locale.getDefault()
        mockkStatic(ContextCompat::class)
        try {
            val prefsStore = FakeSharedPreferences()
            val ctx = mockk<Context>()
            every { ctx.getSharedPreferences(any(), any()) } returns prefsStore.preferences
            every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED

            Locale.setDefault(Locale.US)
            assertFalse(AlertSourcePreferences(ctx).bankSmsEnabled.value)

            val inLocale = Locale.Builder().setLanguage("en").setRegion("IN").build()
            Locale.setDefault(inLocale)
            assertTrue(AlertSourcePreferences(ctx).bankSmsEnabled.value)

            // Upgrade with existing onboarding completed preserves SMS even outside India
            Locale.setDefault(Locale.US)
            prefsStore.values[AlertSourcePreferences.KEY_ONBOARDING_COMPLETED] = true
            assertTrue(AlertSourcePreferences(ctx).bankSmsEnabled.value)
        } finally {
            unmockkStatic(ContextCompat::class)
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `alert source preferences default app notifications on while SMS is off globally`() {
        val prefs = AlertSourcePreferences.createForTesting(
            preferences = FakeSharedPreferences().preferences,
            defaultBankSmsEnabled = false
        )
        assertFalse(prefs.bankSmsEnabled.value)
        assertTrue(prefs.appNotificationsEnabled.value)

        prefs.setBankSmsEnabled(true)
        assertTrue(prefs.bankSmsEnabled.value)

        prefs.resetForLocalErase()
        assertFalse(prefs.bankSmsEnabled.value)
        assertTrue(prefs.appNotificationsEnabled.value)
    }

    @Test
    fun `manual entry minor unit parsing validates 0-decimal and 2-decimal currencies`() {
        assertEquals(4250L, parseManualAmountMinorUnits("42.50", "USD"))
        assertEquals(1500L, parseManualAmountMinorUnits("1500", "JPY"))
        assertEquals(1234L, parseManualAmountMinorUnits("12,34", "EUR"))
        assertNull(parseManualAmountMinorUnits("0", "USD"))
        assertNull(parseManualAmountMinorUnits("-10.00", "USD"))
        assertNull(parseManualAmountMinorUnits("12.345", "USD"))
        assertNull(parseManualAmountMinorUnits("10.5", "JPY"))
    }

    @Test
    fun `counterparty copy and bracketed app token unwrapping work end to end`() {
        assertEquals("Counterparty", GroundedField.MERCHANT.label)

        val raw = "[Acme Pay]\nPaid Acme Coffee\nSent $12.50 from Checking"
        val tokens = GroundedEditorEngine.tokenize(raw)
        val seeded = GroundedEditorDraft(
            mode = GroundedEditorMode.REVIEW,
            sourceText = raw,
            sender = "com.demo.pay",
            receivedAtLabel = "Now",
            currencyCode = "USD",
            tokens = tokens
        )
        val appIndices = seeded.tokens.mapIndexedNotNull { idx, tok ->
            if (tok.text.startsWith("[") || tok.text.endsWith("]")) idx else null
        }
        assertTrue("Expected bracketed app token in $raw", appIndices.isNotEmpty())
        val withApp = seeded.copy(accountTokenIndices = appIndices)
        assertEquals("app:acme pay", withApp.resolvedAccountReference())
    }

    @Test
    fun `provenance labels distinguish notification, email, manual, and sms channels`() {
        assertEquals(
            "App Notification · Demo Pay",
            formatAlertProvenanceLabel("android_notification", "Demo Pay", "com.demo.pay")
        )
        assertEquals(
            "Email Alert · Demo Mail",
            formatAlertProvenanceLabel("email_notification", "Demo Mail", "alerts@example.com")
        )
        assertEquals(
            "Manual Entry",
            formatAlertProvenanceLabel("manual", null, "")
        )
        assertEquals(
            "DEMO-BANK",
            formatAlertProvenanceLabel("sms", null, "DEMO-BANK")
        )
        assertEquals(
            "App Notification · Demo Pay",
            formatReceiptChannelLabel("android_notification", "Demo Pay", "com.demo.pay")
        )
    }

    @Test
    fun `multi-currency heatmap exposes all distinct transaction currencies sorted around primary`() {
        val currencies = CashFlowHeatmapMath.availableCurrencies(
            primaryCurrency = "USD",
            transactions = listOf(
                Transaction(
                    id = "tx-1",
                    amount = 20.0,
                    merchant = "Acme Cafe",
                    date = 1_700_000_000_000L,
                    type = TransactionType.DEBIT,
                    accountId = "acct-1",
                    accountLabel = "Checking",
                    rawMessage = "Spent $20",
                    sender = "DEMO-BANK",
                    exactMinorUnits = 2000L,
                    currencyCode = "USD",
                    currencyScale = 2
                ),
                Transaction(
                    id = "tx-2",
                    amount = 1500.0,
                    merchant = "Tokyo Transit",
                    date = 1_700_000_100_000L,
                    type = TransactionType.DEBIT,
                    accountId = "acct-2",
                    accountLabel = "Travel Card",
                    rawMessage = "Charged JPY 1500",
                    sender = "DEMO-BANK",
                    exactMinorUnits = 1500L,
                    currencyCode = "JPY",
                    currencyScale = 0
                )
            )
        )
        assertEquals(listOf("USD", "JPY"), currencies)
    }
}
