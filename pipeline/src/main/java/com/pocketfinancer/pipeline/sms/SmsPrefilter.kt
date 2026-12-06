package com.pocketfinancer.pipeline.sms

import java.util.regex.Pattern

/**
 * Pure, deterministic, strictly fail-open SMS prefilter (`sms-prefilter/1`).
 *
 * Parity port of `pocketfinancer_sms/prefilter.py`: excludes unambiguously
 * non-transactional alerts before local model execution while letting any
 * uncertainty or completed-movement cue pass through to the SLM.
 */
object SmsPrefilter {
    const val POLICY_ID = "sms-prefilter/1"

    enum class Decision(val wireValue: String) {
        PASS("pass"),
        EXCLUDE("exclude")
    }

    data class Result(
        val decision: Decision,
        val reason: String
    ) {
        val passed: Boolean get() = decision == Decision.PASS
        val excluded: Boolean get() = decision == Decision.EXCLUDE
        val traceReasonCode: String get() = "prefilter_$reason"
    }

    // Android ART (ICU4C) throws IllegalArgumentException for Pattern.UNICODE_CHARACTER_CLASS.
    // Use UNICODE_CASE with explicit Unicode classes (\p{Nd}, \p{L}, \p{Z}) so JVM and ART match identically.
    private fun unicodeRegex(pattern: String): Regex =
        Pattern.compile(
            pattern.replace("""\s""", """[\s\p{Z}]"""),
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE or Pattern.DOTALL
        ).toRegex()

    private val HAS_DIGIT = Pattern.compile("""\p{Nd}""").toRegex()

    private val FUTURE_OR_CONDITIONAL = unicodeRegex(
        """(?:\b(?:once\s+approved|on\s+approving\s+the\s+request)\b[^.!?\n]*|\b(?:will|shall|may|might|would|should|scheduled\s+to|set\s+to|about\s+to|going\s+to|yet\s+to|not(?:\s+been)?)\s+(?:be\s+)?(?:debited|credited|spent|deducted|withdrawn|deposited|transferred|refunded|reversed|charged|paid|purchased)\b)"""
    )

    private const val CURRENCY_CODE_WORD = """(?<![a-z])(?:inr|usd|eur|gbp|aed|sgd|aud|cad|jpy|chf)(?![a-z])"""
    private const val RS_OR_INR = """(?:(?<![a-z])(?:rs\.?|inr)(?![a-z])|₹)"""

    private val COMPLETED_GUARD = unicodeRegex(
        """(?:\b(?:debited|credited|spent|deducted|withdrawn|deposited|transferred|refunded|reversed|paid|charged|purchased|autopaid|auto-?debited|money\s+transfer|has\s+been\s+received|received\s+towards|without\s+otp)\b|\b(?:sent|txn)\s+${RS_OR_INR}|\bpayment\s+of\s+${RS_OR_INR}.*\b(?:successful|received)\b|\btransaction\s+of\s+${RS_OR_INR}.*\bsuccessful\b)"""
    )

    private val GAMING_PROMO = unicodeRegex(
        """\b(?:rummy|my11circle|dream11|junglee\s*rummy|mpl\s*pro|winzo)\b"""
    )

    private val GAMING_SPAM_CUE = unicodeRegex(
        """\b(?:bonus|win(?:ning)?|download|play|free|claim|offer|prize|jackpot)\b"""
    )

    private val DEBIT_COMPLETED = unicodeRegex(
        """\b(?:debited|spent|deducted|withdrawn|paid|charged|purchased|autopaid|auto-?debited)\b"""
    )

    private val COLLECT_OR_MANDATE_REQUEST = unicodeRegex(
        """(?:\bhas\s+requested\s+(?:(?<![a-z])(?:rs\.?|inr)(?![a-z])|₹|\bmoney\b)|\bonce\s+approved,?\s*(?:money|the\s+amount)\s+will\s+be\s+debited\b|\bon\s+approving\s+the\s+request\b|\bupi[- ]mandate\s+request\b|\bcollect\s+request\b)"""
    )

    private const val OTP_SAME_SENTENCE_160 = """(?:\.(?!\s+[a-z])|[^.!?]){0,160}?"""
    private const val OTP_SAME_SENTENCE_80 = """(?:\.(?!\s+[a-z])|[^.!?]){0,80}?"""
    private const val OTP_KEYWORD =
        """\b(?:otp|one[- ]time[- ]password|verification\s+code|security\s+code|login\s+code|auth(?:entication)?\s+code)\b"""

    private const val OTP_DIGITS = """(?<![\p{L}\p{Nd}_])\p{Nd}{4,8}(?![\p{L}\p{Nd}_])"""

    private val OTP_VERIFICATION = unicodeRegex(
        """(?:${OTP_KEYWORD}${OTP_SAME_SENTENCE_160}(?:\b(?:is|for)\b|:)${OTP_SAME_SENTENCE_80}${OTP_DIGITS}|${OTP_KEYWORD}${OTP_SAME_SENTENCE_80}${OTP_DIGITS}${OTP_SAME_SENTENCE_80}(?:\b(?:is|for)\b|:)|${OTP_DIGITS}\s+is\s+(?:(?:your|the)\s+)?(?:otp|one[- ]time[- ]password|verification\s+code|security\s+code|secret\s+code|pin|mpin)\b|\botp\s*(?:is|:|-)\s*${OTP_DIGITS}|\buse\s+(?:otp\s*)?\p{Nd}{4,8}\s+(?:as|to)\b)"""
    )

    private val TELECOM_NOTICE = unicodeRegex(
        """(?:\bdaily\s+data\s+quota\s+used\b|\bhigh[- ]speed\s+data\b|\bplan\s+has\s+expired\b|प्लॅन\s+(?:समाप्त|लवकरच)|कॉलरट्यून्स|\bvi\s+super\s+hour\b|\bvi\s+exclusive\b|\bbinge\s+all\s+night\b|\bcaller\s*tune\b|\bmissed\s+call\s+alert\b|\brecharge\s+(?:now|today|with\s+rs|your\s+(?:jio|vi|airtel))\b|\bunlimited\s+pack\b.*\bexpir)"""
    )

    private val BROKERAGE_EOD_REPORT = unicodeRegex(
        """(?:\breported\s+your\s+fund\s+bal(?:ance)?\b|\byour\s+traded\s+value\s+for\b.*national\s+stock\s+exchange|\btotal\s+amount\s+payable\s+to\s+you\s+at\s+the\s+end\s+of\s+date\b)"""
    )

    private val FINANCIAL_CUE = unicodeRegex(
        """(?:(?<![a-z])rs\.?(?![a-z])|${CURRENCY_CODE_WORD}|\brupees?\b|₹|\$|€|£|¥|\b(?:bank|a/c|acct|account|card|upi|vpa|neft|imps|rtgs|wallet|paytm|phonepe|gpay|simpl|slice|onecard|cred|apay|amazon\s*pay|debited|credited|spent|paid|charged|purchase|purchased|deducted|withdrawn|deposited|transferred|received|refund|reversed|txn|transaction|payment|bill|emi|mandate|autopay|balance|salary|dividend|sip|redemption|payout)\b)"""
    )

    fun evaluate(body: String): Result {
        if (body.isBlank()) return Result(Decision.EXCLUDE, "empty")
        if (!HAS_DIGIT.containsMatchIn(body)) return Result(Decision.EXCLUDE, "no_digits")

        val sanitized = FUTURE_OR_CONDITIONAL.replace(body, " ")
        val hasCompleted = COMPLETED_GUARD.containsMatchIn(sanitized)
        if (
            GAMING_PROMO.containsMatchIn(body) &&
            (!hasCompleted || (GAMING_SPAM_CUE.containsMatchIn(body) && !DEBIT_COMPLETED.containsMatchIn(sanitized)))
        ) {
            return Result(Decision.EXCLUDE, "gaming_promo")
        }
        if (!hasCompleted && COLLECT_OR_MANDATE_REQUEST.containsMatchIn(body)) {
            return Result(Decision.EXCLUDE, "collect_or_mandate_request")
        }
        if (!hasCompleted && OTP_VERIFICATION.containsMatchIn(body)) {
            return Result(Decision.EXCLUDE, "otp_verification")
        }
        if (!hasCompleted && TELECOM_NOTICE.containsMatchIn(body)) {
            return Result(Decision.EXCLUDE, "telecom_notice")
        }
        if (BROKERAGE_EOD_REPORT.containsMatchIn(body)) {
            return Result(Decision.EXCLUDE, "brokerage_eod_report")
        }
        if (!FINANCIAL_CUE.containsMatchIn(body)) {
            return Result(Decision.EXCLUDE, "no_financial_cue")
        }
        return Result(Decision.PASS, "eligible")
    }
}
