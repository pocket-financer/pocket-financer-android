package com.pocketfinancer.pipeline.sms

import java.util.regex.Pattern

/**
 * Pure, deterministic, strictly fail-open alert prefilter (`pocketfinancer.alert-prefilter/2`).
 *
 * Parity port of `pocketfinancer_sms/prefilter.py`: excludes unambiguously
 * non-transactional alerts (including Android 15/16 sensitive redactions and notification
 * group summaries) before local model execution while letting any uncertainty or
 * completed-movement cue pass through to the SLM.
 */
object SmsPrefilter {
    const val POLICY_ID = "pocketfinancer.alert-prefilter/2"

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

    private val LEADING_APP_HEADER = Pattern.compile("""^\[[^\]\r\n]{1,64}\][ \t]*\r?\n+""").toRegex()

    private val OS_SENSITIVE_REDACTED = unicodeRegex(
        """^(?:sensitive\s+(?:notification\s+)?content\s+hidden|notification\s+content\s+hidden|contents?\s+hidden)(?:\s*\(\p{Nd}+\s+(?:messages?|notifications?)\))?\.?$"""
    )

    private val NOTIFICATION_GROUP_SUMMARY = unicodeRegex(
        """^(?:you\s+have\s+)?\p{Nd}{1,4}\s+(?:new\s+|unread\s+)?(?:notifications?|messages?|alerts?|emails?|updates?)(?:\s+from\s+\p{Nd}+\s+(?:chats?|conversations?|senders?))?\.?$"""
    )

    private val FUTURE_OR_CONDITIONAL = unicodeRegex(
        """(?:\b(?:once\s+approved|on\s+approving\s+the\s+request)\b[^.!?\n]*|\b(?:will|shall|may|might|would|should|scheduled\s+to|set\s+to|about\s+to|going\s+to|yet\s+to|not(?:\s+been)?)\s+(?:be\s+)?(?:debited|credited|spent|deducted|withdrawn|deposited|transferred|refunded|reversed|charged|paid|purchased)\b)"""
    )

    private const val ISO_CODES =
        """aed|aud|brl|cad|chf|cny|czk|dkk|eur|gbp|hkd|huf|idr|ils|inr|jpy|krw|mxn|myr|nok|nzd|php|pln|ron|sar|sek|sgd|thb|try|twd|usd|vnd|zar"""

    private const val CURRENCY_MARKER =
        """(?:(?<![a-z])(?:rs\.?|${ISO_CODES})(?![a-z])|(?<![a-z])(?:s|a|au|c|ca|hk|nz|r|nt)?\$|(?<![a-z])(?:fr\.?|rm|kr)(?=\s*\p{Nd})|₹|€|£|¥|₪|₩|₱|฿|₺|₫|zł)"""

    private val CURRENCY_MARKER_RE = unicodeRegex(CURRENCY_MARKER)

    private val COMPLETED_GUARD = unicodeRegex(
        """(?:\b(?:debited|credited|spent|deducted|withdrawn|deposited|transferred|refunded|reversed|paid|charged|purchased|autopaid|auto-?debited|money\s+transfer|has\s+been\s+received|received\s+towards|without\s+otp)\b|\b(?:sent|txn)\s+${CURRENCY_MARKER}|\bpayment\s+of\s+${CURRENCY_MARKER}.*\b(?:successful|received|completed)\b|\btransaction\s+of\s+${CURRENCY_MARKER}.*\b(?:successful|completed)\b)"""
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
        """(?:\bhas\s+requested\s+(?:${CURRENCY_MARKER}|\bmoney\b)|\brequested\s+(?:${CURRENCY_MARKER}\s*[\p{Nd}.,]+|[\p{Nd}.,]+\s*${CURRENCY_MARKER})\s+from\s+you\b|\bpayment\s+request\s+(?:of|for)\s+${CURRENCY_MARKER}|\bonce\s+approved,?\s*(?:money|the\s+amount)\s+will\s+be\s+debited\b|\bon\s+approving\s+the\s+request\b|\bupi[- ]mandate\s+request\b|\bcollect\s+request\b)"""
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
        """(?:(?<![a-z])(?:rs\.?|${ISO_CODES})(?![a-z])|(?<![a-z])(?:rm|fr\.)(?=\s*\p{Nd})|(?<![a-z])kr(?=\s*\p{Nd})|\brupees?\b|₹|\$|€|£|¥|₪|₩|₱|฿|₺|₫|zł|\b(?:bank|a/c|acct|account|card|visa|mastercard|amex|discover|rupay|upi|vpa|neft|imps|rtgs|nach|sepa|ach|wire|wallet|paytm|phonepe|gpay|google\s*pay|apple\s*pay|samsung\s*(?:pay|wallet)|monzo|revolut|wise|venmo|zelle|cash\s*app|paypal|simpl|slice|onecard|cred|apay|amazon\s*pay|debited|credited|spent|paid|charged|purchase|purchased|deducted|withdrawn|deposited|transferred|received|refund|reversed|txn|transaction|payment|bill|emi|mandate|autopay|balance|salary|dividend|sip|redemption|payout|top[- ]?up)\b)"""
    )

    private fun payloadWithoutAppHeader(body: String): String =
        LEADING_APP_HEADER.replaceFirst(body.trim(), "").trim()

    fun evaluate(body: String): Result {
        if (body.isBlank()) return Result(Decision.EXCLUDE, "empty")

        val payload = payloadWithoutAppHeader(body)
        val payloadLines = payload.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val payloadHasCompleted = COMPLETED_GUARD.containsMatchIn(
            FUTURE_OR_CONDITIONAL.replace(payload, " ")
        )
        if (payloadLines.any { OS_SENSITIVE_REDACTED.matches(it) } && !payloadHasCompleted) {
            return Result(Decision.EXCLUDE, "os_sensitive_redacted")
        }

        if (!HAS_DIGIT.containsMatchIn(body)) return Result(Decision.EXCLUDE, "no_digits")

        val sanitized = FUTURE_OR_CONDITIONAL.replace(body, " ")
        val hasCompleted = COMPLETED_GUARD.containsMatchIn(sanitized)
        if (!hasCompleted && (
                NOTIFICATION_GROUP_SUMMARY.matches(payload) ||
                    (payloadLines.size >= 2 &&
                        NOTIFICATION_GROUP_SUMMARY.matches(payloadLines.last()) &&
                        !CURRENCY_MARKER_RE.containsMatchIn(payload))
                )
        ) {
            return Result(Decision.EXCLUDE, "notification_group_summary")
        }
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
        if (!FINANCIAL_CUE.containsMatchIn(body)) return Result(Decision.EXCLUDE, "no_financial_cue")
        return Result(Decision.PASS, "eligible")
    }
}
