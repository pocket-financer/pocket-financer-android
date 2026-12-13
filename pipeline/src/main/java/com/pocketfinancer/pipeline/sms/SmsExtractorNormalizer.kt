package com.pocketfinancer.pipeline.sms

import java.text.Normalizer
import java.util.Locale

object SmsExtractorNormalizer {
    private val LEADING_APP_HEADER = Regex("^\\[([^\\]\\r\\n]{1,64})\\](?:\\r?\\n|$)")
    private val WALLET_HEADER_TERMS = setOf(
        "google wallet",
        "samsung wallet",
        "apple wallet",
        "wallet tap"
    )
    private val WALLET_NON_DEBIT_CUE = Regex(
        "\\b(?:credit|credited|refund|refunded|reversed|reversal|cashback|received|deposited|declined|failed|rejected)\\b",
        RegexOption.IGNORE_CASE
    )
    private val DOLLAR_CURRENCIES = setOf("USD", "AUD", "CAD", "SGD", "HKD", "NZD", "MXN", "TWD")
    private val YEN_YUAN_CURRENCIES = setOf("JPY", "CNY")
    private val KRONA_CURRENCIES = setOf("SEK", "NOK", "DKK")

    private val MONEY_NUMBER = Regex(
        "(?<![\\w,])(?:" +
            "\\d{1,3}(?:\\.\\d{3})+,\\d{1,3}" +
            "|\\d{1,3}(?:[ \\u00a0\\u202f]\\d{3})+(?:[.,]\\d{1,3})?" +
            "|(?:\\d{1,3}(?:,\\d{2})+,\\d{3}|\\d{1,3}(?:,\\d{3})+)(?:\\.\\d+)?" +
            "|\\d+(?:[.,]\\d+)?" +
            ")(?![\\w,]|\\.\\d|,\\d)"
    )

    fun normalizeAmountField(
        amount: ExtractedAmount,
        primaryCurrency: String,
        enabledProfiles: List<String>
    ): NormalizedSmsMoney {
        if (
            primaryCurrency !in CurrencyProfileRegistry.scales ||
            enabledProfiles.isEmpty() ||
            enabledProfiles.any { it !in SUPPORTED_PROFILES } ||
            !Regex("^[A-Z]{3}$").matches(amount.currency) ||
            amount.currency !in CurrencyProfileRegistry.scales
        ) {
            fail("extractor_currency_invalid")
        }
        validateCurrencyGrounding(
            amount.evidence.text,
            amount.currency,
            primaryCurrency,
            enabledProfiles
        )
        if (!Regex("^(0|[1-9][0-9]*)(\\.[0-9]+)?$").matches(amount.value)) {
            fail("extractor_amount_invalid")
        }
        val declared = CurrencyProfileRegistry.parse(
            amount.value, amount.currency, "extractor_declared"
        ) ?: fail("extractor_amount_invalid")
        val evidenceNumber = moneyNumber(amount.evidence.text)
            ?: fail("extractor_amount_invalid")
        val grounded = CurrencyProfileRegistry.parse(
            evidenceNumber, amount.currency, "extractor_evidence"
        ) ?: fail("extractor_amount_invalid")
        if (declared.minorUnits != grounded.minorUnits) {
            fail("extractor_amount_value_disagreement")
        }
        return NormalizedSmsMoney(grounded.minorUnits, grounded.currency, grounded.scale)
    }

    fun normalizeDirectionField(direction: ExtractedDirection, source: String = ""): String {
        if (!directionGrounded(direction.value, direction.evidence.text, source)) {
            fail("extractor_direction_invalid")
        }
        return direction.value
    }

    fun normalizeAccountField(account: ExtractedAccount, source: String = ""): String {
        val normalized = normalizeGroundedAccount(account, source)
        if (normalized.isEmpty()) {
            fail("extractor_account_reference_invalid")
        }
        return normalized
    }

    fun normalizeCounterpartyField(counterparty: ExtractedCounterparty): String {
        val evidence = normalizeText(counterparty.evidence.text)
        if (
            evidence.isEmpty() ||
            evidence.codePointCount(0, evidence.length) > 256 ||
            normalizeText(counterparty.value) != evidence
        ) {
            fail("extractor_counterparty_invalid")
        }
        return evidence
    }

    fun normalize(
        posted: SmsExtractorResult.Posted,
        primaryCurrency: String,
        enabledProfiles: List<String>,
        source: String = ""
    ): NormalizedSmsExtraction {
        if (
            primaryCurrency !in CurrencyProfileRegistry.scales ||
            enabledProfiles.isEmpty() ||
            enabledProfiles.any { it !in SUPPORTED_PROFILES } ||
            !Regex("^[A-Z]{3}$").matches(posted.amount.currency) ||
            posted.amount.currency !in CurrencyProfileRegistry.scales
        ) {
            fail("extractor_currency_invalid")
        }
        validateCurrencyGrounding(
            posted.amount.evidence.text,
            posted.amount.currency,
            primaryCurrency,
            enabledProfiles
        )
        if (!Regex("^(0|[1-9][0-9]*)(\\.[0-9]+)?$").matches(posted.amount.value)) {
            fail("extractor_amount_invalid")
        }
        val declared = CurrencyProfileRegistry.parse(
            posted.amount.value, posted.amount.currency, "extractor_declared"
        ) ?: fail("extractor_amount_invalid")
        val evidenceNumber = moneyNumber(posted.amount.evidence.text)
            ?: fail("extractor_amount_invalid")
        val grounded = CurrencyProfileRegistry.parse(
            evidenceNumber, posted.amount.currency, "extractor_evidence"
        ) ?: fail("extractor_amount_invalid")
        if (declared.minorUnits != grounded.minorUnits) fail("extractor_amount_value_disagreement")
        if (
            posted.direction.value !in setOf("debit", "credit") ||
            !directionGrounded(posted.direction.value, posted.direction.evidence.text, source)
        ) {
            fail("extractor_direction_invalid")
        }
        val normalizedAccount = posted.account?.let { account ->
            val ref = normalizeGroundedAccount(account, source)
            if (ref.isEmpty()) fail("extractor_account_reference_invalid")
            ref
        }
        val normalizedCounterparty = posted.counterparty?.let {
            val evidence = normalizeText(it.evidence.text)
            if (
                evidence.isEmpty() ||
                evidence.codePointCount(0, evidence.length) > 256 ||
                normalizeText(it.value) != evidence
            ) {
                fail("extractor_counterparty_invalid")
            }
            evidence
        }
        return NormalizedSmsExtraction(
            minorUnits = grounded.minorUnits,
            currency = grounded.currency,
            currencyScale = grounded.scale,
            direction = posted.direction.value,
            accountReference = normalizedAccount,
            accountEvidence = posted.account?.evidence,
            counterparty = normalizedCounterparty,
            amountEvidence = posted.amount.evidence,
            directionEvidence = posted.direction.evidence,
            counterpartyEvidence = posted.counterparty?.evidence
        )
    }

    private fun normalizeAppHeaderToken(value: String): String {
        val trimmed = Normalizer.normalize(value, Normalizer.Form.NFKC).trim()
        val unwrapped = if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return frozenCaseFold(unwrapped).replace(Regex("\\s+"), " ").trim()
    }

    private fun normalizeGroundedAccount(account: ExtractedAccount, source: String): String {
        val byDigitsOrVpa = normalizeAccountReference(account.evidence.text)
        if (byDigitsOrVpa.isNotEmpty() && normalizeAccountReference(account.reference) == byDigitsOrVpa) {
            return byDigitsOrVpa
        }
        if (source.isBlank()) return ""
        val headerMatch = LEADING_APP_HEADER.find(source) ?: return ""
        val headerAppEndScalar = source.codePointCount(0, headerMatch.groups[1]!!.range.last + 2)
        if (account.evidence.start < 0 || account.evidence.end > headerAppEndScalar) return ""
        val headerToken = normalizeAppHeaderToken(headerMatch.groupValues[1])
        val spanToken = normalizeAppHeaderToken(account.evidence.text)
        val valueToken = normalizeAppHeaderToken(account.reference)
        if (headerToken.isNotEmpty() && spanToken == headerToken && valueToken == headerToken) {
            return "app:$headerToken"
        }
        return ""
    }

    fun normalizeAccountReference(value: String): String {
        val normalized = normalizeText(value)
        val vpa = Regex("[a-z0-9][a-z0-9._-]{1,}@[a-z0-9][a-z0-9.-]+")
            .find(normalized)?.value
        if (vpa != null) return vpa
        val suffixes = Regex("(?:[xX*•-]{2,}\\s*)?[0-9]{3,8}").findAll(normalized)
            .map { it.value }.toList()
        if (suffixes.size != 1) return ""
        val digits = suffixes.single().filter { it.isDigit() }
        return digits.takeIf { it.length in 3..8 } ?: ""
    }

    fun normalizeText(value: String): String = frozenCaseFold(
        Normalizer.normalize(value, Normalizer.Form.NFKC).trim()
    ).replace(Regex("\\s+"), " ")

    private fun frozenCaseFold(value: String): String {
        val result = StringBuilder()
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            var mapped = String(Character.toChars(codePoint)).lowercase(Locale.ROOT)
            if (mapped == "ß") mapped = "ss"
            if (mapped == "ς") mapped = "σ"
            result.append(mapped)
            index += Character.charCount(codePoint)
        }
        return result.toString()
    }

    private fun moneyNumber(text: String): String? {
        val numbers = MONEY_NUMBER
            .findAll(Normalizer.normalize(text, Normalizer.Form.NFKC)).map { it.value }.toList()
        return numbers.singleOrNull()
    }

    private fun directionGrounded(direction: String, text: String, source: String = ""): Boolean {
        val normalized = normalizeText(text)
        val strippedBrackets = normalized.trim('[', ']').trim()
        if (
            direction == "debit" &&
            strippedBrackets in WALLET_HEADER_TERMS &&
            !WALLET_NON_DEBIT_CUE.containsMatchIn(source)
        ) {
            return true
        }
        val terms = when (direction) {
            "debit" -> listOf(
                "debit", "debited", "deducted", "withdrawn", "spent", "paid", "charge", "charged",
                "sent", "txn", "transaction", "payment", "transfer", "transferred",
                "purchase", "purchased", "autopaid", "without otp", "dr", "used"
            )
            "credit" -> listOf(
                "credit", "credited", "deposited", "deposit", "received",
                "refunded", "refund", "reversed", "reversal", "cr", "cashback", "adjusted"
            )
            else -> return false
        }
        return terms.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(normalized) }
    }

    private fun markerPresent(normalized: String, marker: String): Boolean {
        val folded = marker.lowercase(Locale.ROOT)
        if (!folded.any { it.isLetter() }) return folded in normalized
        return Regex("(?<![a-z0-9_])${Regex.escape(folded)}(?![a-z0-9_])").containsMatchIn(normalized)
    }

    private fun validateCurrencyGrounding(
        evidence: String,
        currency: String,
        primaryCurrency: String,
        enabledProfiles: List<String>
    ) {
        val normalized = Normalizer.normalize(evidence, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
        val realCodes = Regex("\\b[A-Za-z]{3}\\b")
            .findAll(normalized)
            .map { it.value.uppercase(Locale.ROOT) }
            .filter { it in CurrencyProfileRegistry.currentCodes }
            .toSet()
        if (realCodes.isNotEmpty() && realCodes != setOf(currency)) {
            fail("extractor_currency_invalid")
        }
        val markerCurrencies = enabledProfiles
            .flatMap { PROFILE_MARKERS.getValue(it).entries }
            .filter { (_, matcher) -> matcher(normalized) }
            .map { it.key }
            .toSet()
        if (markerCurrencies.isNotEmpty() && markerCurrencies != setOf(currency)) {
            fail("extractor_currency_invalid")
        }
        if (realCodes.isEmpty() && markerCurrencies.isEmpty()) {
            if ("$" in normalized) {
                val allowed = if (primaryCurrency in DOLLAR_CURRENCIES) setOf(primaryCurrency) else setOf("USD")
                if (currency !in allowed) fail("extractor_currency_invalid")
                return
            }
            if ("¥" in normalized) {
                val allowed = if (primaryCurrency in YEN_YUAN_CURRENCIES) setOf(primaryCurrency) else setOf("JPY")
                if (currency !in allowed) fail("extractor_currency_invalid")
                return
            }
            if (Regex("(?<![a-z0-9_])kr(?![a-z0-9_])").containsMatchIn(normalized)) {
                if (primaryCurrency !in KRONA_CURRENCIES || currency != primaryCurrency) {
                    fail("extractor_currency_invalid")
                }
                return
            }
            if (currency != primaryCurrency) {
                fail("extractor_currency_invalid")
            }
        }
    }

    private fun fail(reason: String): Nothing = throw SmsExtractorValidationException(reason)

    private val SUPPORTED_PROFILES = setOf("core-en", "india")
    private val INDIA_WORD_MARKER = Regex("(?<![a-z])(?:rs\\.?|inr)(?![a-z])")
    private val PROFILE_MARKERS: Map<String, Map<String, (String) -> Boolean>> = mapOf(
        "core-en" to mapOf(
            "AUD" to { text -> markerPresent(text, "a$") || markerPresent(text, "au$") },
            "BRL" to { text -> markerPresent(text, "r$") },
            "CAD" to { text -> markerPresent(text, "c$") || markerPresent(text, "ca$") },
            "CHF" to { text -> markerPresent(text, "fr.") },
            "EUR" to { text -> "€" in text },
            "GBP" to { text -> "£" in text },
            "HKD" to { text -> markerPresent(text, "hk$") },
            "ILS" to { text -> "₪" in text },
            "INR" to { text -> "₹" in text },
            "KRW" to { text -> "₩" in text },
            "MYR" to { text -> markerPresent(text, "rm") },
            "NZD" to { text -> markerPresent(text, "nz$") },
            "PHP" to { text -> "₱" in text },
            "PLN" to { text -> markerPresent(text, "zł") },
            "SGD" to { text -> markerPresent(text, "s$") },
            "THB" to { text -> "฿" in text },
            "TRY" to { text -> "₺" in text },
            "TWD" to { text -> markerPresent(text, "nt$") },
            "VND" to { text -> "₫" in text }
        ),
        "india" to mapOf(
            "INR" to { text -> "₹" in text || INDIA_WORD_MARKER.containsMatchIn(text) }
        )
    )
}
