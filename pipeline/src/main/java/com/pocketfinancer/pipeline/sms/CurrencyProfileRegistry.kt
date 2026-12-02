package com.pocketfinancer.pipeline.sms

object CurrencyProfileRegistry {
    val scales = mapOf(
        "AED" to 2, "AUD" to 2, "CAD" to 2, "CHF" to 2, "EUR" to 2,
        "GBP" to 2, "INR" to 2, "JPY" to 0, "SGD" to 2, "USD" to 2
    )

    val currentCodes = setOf(
        "AED", "AFN", "ALL", "AMD", "AOA", "ARS", "AUD", "AWG", "AZN", "BAM",
        "BBD", "BDT", "BHD", "BIF", "BMD", "BND", "BOB", "BOV", "BRL", "BSD",
        "BTN", "BWP", "BYN", "BZD", "CAD", "CDF", "CHE", "CHF", "CHW", "CLF",
        "CLP", "CNY", "COP", "COU", "CRC", "CUP", "CVE", "CZK", "DJF", "DKK",
        "DOP", "DZD", "EGP", "ERN", "ETB", "EUR", "FJD", "FKP", "GBP", "GEL",
        "GHS", "GIP", "GMD", "GNF", "GTQ", "GYD", "HKD", "HNL", "HTG", "HUF",
        "IDR", "ILS", "INR", "IQD", "IRR", "ISK", "JMD", "JOD", "JPY", "KES",
        "KGS", "KHR", "KMF", "KPW", "KRW", "KWD", "KYD", "KZT", "LAK", "LBP",
        "LKR", "LRD", "LSL", "LYD", "MAD", "MDL", "MGA", "MKD", "MMK", "MNT",
        "MOP", "MRU", "MUR", "MVR", "MWK", "MXN", "MXV", "MYR", "MZN", "NAD",
        "NGN", "NIO", "NOK", "NPR", "NZD", "OMR", "PAB", "PEN", "PGK", "PHP",
        "PKR", "PLN", "PYG", "QAR", "RON", "RSD", "RUB", "RWF", "SAR", "SBD",
        "SCR", "SDG", "SEK", "SGD", "SHP", "SLE", "SOS", "SRD", "SSP", "STN",
        "SVC", "SYP", "SZL", "THB", "TJS", "TMT", "TND", "TOP", "TRY", "TTD",
        "TWD", "TZS", "UAH", "UGX", "USD", "USN", "UYI", "UYU", "UYW", "UZS",
        "VED", "VES", "VND", "VUV", "WST", "XAD", "XAF", "XAG", "XAU", "XBA",
        "XBB", "XBC", "XBD", "XCD", "XCG", "XDR", "XOF", "XPD", "XPF", "XPT",
        "XSU", "XTS", "XUA", "XXX", "YER", "ZAR", "ZMW", "ZWG"
    )

    data class ParsedMoney(
        val minorUnits: Long,
        val currency: String,
        val scale: Int,
        val provenance: String
    )

    fun parse(number: String, currency: String, provenance: String): ParsedMoney? {
        val code = currency.uppercase()
        val scale = scales[code] ?: return null
        val pieces = number.replace(",", "").split('.')
        if (pieces.size > 2 || pieces.first().isEmpty()) return null
        val whole = pieces.first().toLongOrNull() ?: return null
        val fraction = pieces.getOrElse(1) { "" }
        if (whole < 0 || fraction.length > scale || fraction.any { !it.isDigit() }) return null
        val multiplier = repeat(scale, 1L) { value -> Math.multiplyExact(value, 10L) } ?: return null
        val padded = fraction.padEnd(scale, '0')
        val fractional = padded.ifEmpty { "0" }.toLongOrNull() ?: return null
        val amount = runCatching { Math.addExact(Math.multiplyExact(whole, multiplier), fractional) }
            .getOrNull() ?: return null
        if (amount <= 0) return null
        return ParsedMoney(amount, code, scale, provenance)
    }

    private fun repeat(count: Int, initial: Long, transform: (Long) -> Long): Long? =
        runCatching {
            var value = initial
            for (index in 0 until count) {
                value = transform(value)
            }
            value
        }.getOrNull()
}
