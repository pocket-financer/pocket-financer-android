package com.pocketfinancer.ui.review

import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.ui.common.CurrencyFormatter
import java.util.Locale
import org.json.JSONArray

internal fun parseReviewReasonCodes(reasonCodesJson: String): List<String> =
    runCatching {
        val array = JSONArray(reasonCodesJson)
        buildList {
            for (index in 0 until array.length()) {
                val value = array.optString(index).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }.getOrElse {
        reasonCodesJson
            .removePrefix("[")
            .removeSuffix("]")
            .replace("\"", "")
            .split(',')
            .map(String::trim)
            .filter(String::isNotBlank)
    }

internal fun humanReadableReviewReason(code: String): String = when (code.trim().lowercase(Locale.ROOT)) {
    "possible_duplicate", "duplicate_possible" -> "Possible duplicate within 5 minutes"
    "duplicate_already_persisted", "already_persisted" -> "Already saved in ledger"
    "account_ambiguous" -> "Multiple local accounts matched"
    "account_unresolved", "account_unmatched" -> "Account needs selection"
    "operation_interrupted" -> "Processing interrupted before completion"
    "selector_timeout", "extraction_timeout" -> "On-device extraction timed out"
    "selector_invalid", "invalid_json", "validation_failed" -> "Extracted details failed verification"
    "selector_abstained", "abstained" -> "Details could not be extracted automatically"
    "amount_invalid", "amount_missing" -> "Amount needs confirmation"
    "direction_missing", "direction_ambiguous" -> "Debit or credit needs confirmation"
    "currency_ungrounded", "unsupported_currency" -> "Currency needs confirmation"
    else -> code.trim()
        .replace('_', ' ')
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
}

internal fun reviewReasonSummary(reasonCodesJson: String): String {
    val reasons = parseReviewReasonCodes(reasonCodesJson)
    if (reasons.isEmpty()) return "Verify extracted details"
    return reasons.distinct().take(2).joinToString(" · ", transform = ::humanReadableReviewReason)
}

internal fun formatInboxItemAmount(
    item: SmsReviewInboxItem,
    fallbackCurrency: String = "INR"
): String? {
    val minorUnits = item.amountMinorUnits ?: return null
    val currency = item.currency?.takeIf { it.isNotBlank() } ?: fallbackCurrency
    val formatted = CurrencyFormatter.formatMinorUnits(
        minorUnits = minorUnits,
        currencyCode = currency,
        fallbackCurrency = fallbackCurrency
    )
    return when (item.direction?.lowercase(Locale.ROOT)) {
        "credit" -> "+$formatted"
        "debit" -> "−$formatted"
        else -> formatted
    }
}
