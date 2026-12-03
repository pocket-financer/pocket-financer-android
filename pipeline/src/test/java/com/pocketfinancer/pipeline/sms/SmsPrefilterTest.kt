package com.pocketfinancer.pipeline.sms

import kotlin.test.Test
import kotlin.test.assertEquals
import org.json.JSONObject

class SmsPrefilterTest {
    @Test
    fun `matches every synced prefilter golden vector`() {
        val stream = javaClass.getResourceAsStream("/prefilter-vectors.json")
            ?: error("Missing test resource /prefilter-vectors.json")
        val root = JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        assertEquals(SmsPrefilter.POLICY_ID, root.getString("policy_id"))
        val vectors = root.getJSONArray("vectors")
        assertEquals(64, vectors.length())

        for (index in 0 until vectors.length()) {
            val vector = vectors.getJSONObject(index)
            val id = vector.getString("id")
            val body = vector.getString("body")
            val expectedDecision = vector.getString("decision")
            val expectedReason = vector.getString("reason")

            val actual = SmsPrefilter.evaluate(body)
            assertEquals(expectedDecision, actual.decision.wireValue, "decision mismatch for $id")
            assertEquals(expectedReason, actual.reason, "reason mismatch for $id")
            assertEquals(actual, SmsPrefilter.evaluate(body), "non-deterministic result for $id")
        }
    }

    @Test
    fun `future or conditional collect wording does not trigger completed guard`() {
        val onceApproved = SmsPrefilter.evaluate(
            "Merchant has requested Rs 500. Once approved, money will be debited from your A/c."
        )
        assertEquals(SmsPrefilter.Decision.EXCLUDE, onceApproved.decision)
        assertEquals("collect_or_mandate_request", onceApproved.reason)

        val onApproving = SmsPrefilter.evaluate(
            "Rs. 500 collect request. On approving the request, the sum is deducted."
        )
        assertEquals(SmsPrefilter.Decision.EXCLUDE, onApproving.decision)
        assertEquals("collect_or_mandate_request", onApproving.reason)
    }

    @Test
    fun `completed movement phrases pass even alongside otp wording`() {
        val withoutOtp = SmsPrefilter.evaluate(
            "INR 500.00 spent without OTP on HDFC Bank Card XX1234 at DEMO SHOP."
        )
        assertEquals(SmsPrefilter.Decision.PASS, withoutOtp.decision)
        assertEquals("eligible", withoutOtp.reason)
    }

    @Test
    fun `matches intelligence INT-04 parity rules for digit-adjacent currency gaming and unicode digits`() {
        listOf(
            "Rs500 at SYNTH STORE",
            "INR500 at SYNTH STORE",
            "CHF45.00 at ZURICH",
            "Sent Rs500 to Merchant. Your OTP is 123456.",
            "Txn Rs500 at SYNTH STORE. Your OTP is 123456.",
            "Payment of Rs500 successful. Your OTP is 123456.",
            "INR 500 debited on card XX1234 at DREAM11.",
            "Card XX1234 charged 250.00 USD at STORE.",
            "Paid INR 300.00 via UPI at CAFE.",
            "Purchased item for EUR 19.99 using Card XX4321.",
            "Verification code is required for login. Never share it with anyone for 1000 reasons. A/c XX1234 debited Rs 50.",
            "A/c XX1234 debited ₹५०० at SHOP.",
            "₹५०० debited from A/c at SHOP.",
            "INR\u00A0500.00 debited from A/c XX1234 at SHOP."
        ).forEach { body ->
            val actual = SmsPrefilter.evaluate(body)
            assertEquals(SmsPrefilter.Decision.PASS, actual.decision, "Expected pass for: $body (got ${actual.reason})")
        }

        listOf(
            "Play Dream11 today and win Rs 5000 bonus!",
            "Audit 2026 euro summary for 500 dollars.",
            "1000 users and 250 orders pending approval.",
            "Your OTP is ५५१२९०. Do not share it."
        ).forEach { body ->
            val actual = SmsPrefilter.evaluate(body)
            assertEquals(SmsPrefilter.Decision.EXCLUDE, actual.decision, "Expected exclude for: $body (got ${actual.reason})")
        }
    }
}
