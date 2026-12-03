package com.pocketfinancer.ui.common

import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

internal object CurrencyFormatter {

    fun normalizeCode(rawCode: String?, fallback: String = "INR"): String {
        val trimmed = rawCode?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return trimmed.ifEmpty { fallback.trim().uppercase(Locale.ROOT).ifEmpty { "INR" } }
    }

    fun scaleFor(currencyCode: String): Int {
        val normalized = normalizeCode(currencyCode)
        CurrencyScaleRegistry.scale(normalized)?.let { return it }
        return runCatching { Currency.getInstance(normalized).defaultFractionDigits.coerceAtLeast(0) }
            .getOrDefault(2)
    }

    fun symbolFor(currencyCode: String): String {
        val normalized = normalizeCode(currencyCode)
        return when (normalized) {
            "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            "JPY" -> "¥"
            else -> runCatching {
                val locale = Locale.getDefault()
                Currency.getInstance(normalized).getSymbol(locale)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: normalized
        }
    }

    fun formatAmount(
        amount: Double,
        currencyCode: String?,
        fallbackCurrency: String = "INR",
        showDecimals: Boolean = true
    ): String {
        val code = normalizeCode(currencyCode, fallbackCurrency)
        val scale = if (showDecimals) scaleFor(code) else 0
        return formatDecimal(BigDecimal.valueOf(amount), code, scale)
    }

    fun formatMinorUnits(
        minorUnits: Long,
        currencyCode: String?,
        fallbackCurrency: String = "INR",
        showDecimals: Boolean = true
    ): String {
        val code = normalizeCode(currencyCode, fallbackCurrency)
        val scale = scaleFor(code)
        val decimal = BigDecimal.valueOf(minorUnits).movePointLeft(scale)
        return formatDecimal(decimal, code, if (showDecimals) scale else 0)
    }

    fun formatTransactionAmount(
        transaction: Transaction,
        fallbackCurrency: String = "INR",
        signed: Boolean = true
    ): String {
        val code = normalizeCode(transaction.currencyCode, fallbackCurrency)
        val formatted = if (transaction.exactMinorUnits != null && !transaction.currencyCode.isNullOrBlank()) {
            formatMinorUnits(
                minorUnits = transaction.exactMinorUnits!!,
                currencyCode = code,
                fallbackCurrency = fallbackCurrency,
                showDecimals = true
            )
        } else {
            formatAmount(
                amount = transaction.amount,
                currencyCode = code,
                fallbackCurrency = fallbackCurrency,
                showDecimals = true
            )
        }
        if (!signed) return formatted
        val prefix = if (transaction.type == TransactionType.CREDIT) "+" else "−"
        return "$prefix$formatted"
    }

    private fun formatDecimal(
        value: BigDecimal,
        currencyCode: String,
        fractionDigits: Int
    ): String {
        val locale = if (currencyCode == "INR") {
            Locale.Builder().setLanguage("en").setRegion("IN").build()
        } else {
            Locale.getDefault()
        }
        return runCatching {
            val formatter = NumberFormat.getCurrencyInstance(locale)
            formatter.currency = Currency.getInstance(currencyCode)
            formatter.minimumFractionDigits = fractionDigits
            formatter.maximumFractionDigits = fractionDigits
            formatter.format(value)
        }.getOrElse {
            val symbol = symbolFor(currencyCode)
            val rounded = value.setScale(fractionDigits, java.math.RoundingMode.HALF_UP)
            "$symbol$rounded"
        }
    }
}
