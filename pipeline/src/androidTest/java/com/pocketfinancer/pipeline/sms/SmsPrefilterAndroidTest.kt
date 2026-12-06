package com.pocketfinancer.pipeline.sms

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies [SmsPrefilter] initializes and matches identically on Android ART (ICU4C),
 * guarding against JVM-only regex flags such as `Pattern.UNICODE_CHARACTER_CLASS`.
 */
@RunWith(AndroidJUnit4::class)
class SmsPrefilterAndroidTest {
    @Test
    fun evaluatesExclusionsOnAndroidArt() {
        val cases = listOf(
            "" to "empty",
            "   \t\r\n  " to "empty",
            "Welcome to Bank UPI registration. Keep your PIN confidential." to "no_digits",
            "\u20ac Bank alert: no digits present in notice." to "no_digits",
            "Amount Received - Rs. 5000 in Rummy on 01-Jan-26 to A/c XX1234. Download Now." to "gaming_promo",
            "Win up to Rs 1,00,000 bonus in Dream11 fantasy league today!" to "gaming_promo",
            "Rs.2500 bonus credited to your My11Circle wallet for weekend match." to "gaming_promo",
            "Play Dream11 today and win Rs 5000 bonus!" to "gaming_promo",
            "SYNTHPAY has requested Rs. 450.00 from you on UPI. Approve to pay." to "collect_or_mandate_request",
            "Merchant requested INR 899. Once approved, money will be debited from A/c XX1122." to "collect_or_mandate_request",
            "Vendor requested Rs 299. On approving the request, the sum is deducted." to "collect_or_mandate_request",
            "Bank: You have received a UPI-Mandate request from Synth Co for Rs 1500.00. Login to approve." to "collect_or_mandate_request",
            "Your OTP is 849201. Do not share it with anyone." to "otp_verification",
            "Your OTP is ५५१२९०. Do not share it." to "otp_verification",
            "Your verification code: 123456. Valid for 5 minutes." to "otp_verification",
            "602918 is One-Time Password for INR 999.00 transaction\nat Synth Store using Card XX0011.\nDo not disclose." to "otp_verification",
            "80% Daily Data quota used as on 12-Nov-26 10:15. Number: 9000000001. Plan: 2 GB." to "telecom_notice",
            "आपला नंबर 9000000001 चा प्लॅन समाप्त झाला आहे. Rs. 299 ने रिचार्ज करा." to "telecom_notice",
            "आपली आवडती कॉलरट्यून्स सेट करा Rs. 49 मध्ये." to "telecom_notice",
            "SYNTH BROKER LTD on 10-Nov-26 reported your Fund bal Rs. 12500.50 & Securities bal 0." to "brokerage_eod_report",
            "Your parcel AWB 8819201 is out for delivery today. Share pin 4912 with courier." to "no_financial_cue",
            "Audit 2026 euro summary for 500 dollars." to "no_financial_cue",
            "1000 users and 250 orders pending approval." to "no_financial_cue"
        )

        assertEquals("sms-prefilter/1", SmsPrefilter.POLICY_ID)
        for ((body, expectedReason) in cases) {
            val actual = SmsPrefilter.evaluate(body)
            assertEquals("Expected exclude for: $body", SmsPrefilter.Decision.EXCLUDE, actual.decision)
            assertEquals("Reason mismatch for: $body", expectedReason, actual.reason)
        }
    }

    @Test
    fun evaluatesPassesAndInt04ParityCasesOnAndroidArt() {
        val passes = listOf(
            "INR 1,250.00 debited from A/c XX1234 at SYNTH STORE on 10-Nov-26.",
            "Rs. 4,500.00 credited to HDFC Bank A/c XX9012 by VPA friend@synthupi.",
            "Rs.650.00 without OTP/PIN Demo Bank Card x6719 At SYNTH MERCHANT On 10-11-26.",
            "INR 500.00 debited from account XX1234. Report unauthorized OTP 123456 immediately.",
            "Sent ₹ 500 to Merchant. Your OTP is 123456.",
            "Txn ₹ 185.50 at SYNTH STORE.",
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
            "€19.50 charged on Card XX4321 at SYNTH EURO SHOP; £0 fee.",
            "JPY 1200 spent on Card XX1122 at SYNTH TOKYO.",
            "Verification code is required for login. Never share it with anyone for 1000 reasons. A/c XX1234 debited Rs 50.",
            "A/c XX1234 debited ₹५०० at SHOP.",
            "₹५०० debited from A/c at SHOP.",
            "INR\u00A0500.00 debited from A/c XX1234 at SHOP."
        )

        for (body in passes) {
            val actual = SmsPrefilter.evaluate(body)
            assertEquals(
                "Expected pass for: $body (got ${actual.reason})",
                SmsPrefilter.Decision.PASS,
                actual.decision
            )
            assertEquals("eligible", actual.reason)
        }
    }
}
