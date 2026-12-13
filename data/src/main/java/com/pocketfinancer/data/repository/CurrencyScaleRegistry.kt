package com.pocketfinancer.data.repository

object CurrencyScaleRegistry {
    val scales: Map<String, Int> = mapOf(
        "AED" to 2,
        "AUD" to 2,
        "BRL" to 2,
        "CAD" to 2,
        "CHF" to 2,
        "CNY" to 2,
        "CZK" to 2,
        "DKK" to 2,
        "EUR" to 2,
        "GBP" to 2,
        "HKD" to 2,
        "HUF" to 2,
        "IDR" to 2,
        "ILS" to 2,
        "INR" to 2,
        "JPY" to 0,
        "KRW" to 0,
        "MXN" to 2,
        "MYR" to 2,
        "NOK" to 2,
        "NZD" to 2,
        "PHP" to 2,
        "PLN" to 2,
        "RON" to 2,
        "SAR" to 2,
        "SEK" to 2,
        "SGD" to 2,
        "THB" to 2,
        "TRY" to 2,
        "TWD" to 2,
        "USD" to 2,
        "VND" to 0,
        "ZAR" to 2
    )

    val supportedCodes: List<String> = scales.keys.sorted()

    fun scale(currency: String): Int? = scales[currency.uppercase()]
}
