package com.pocketfinancer.ui.home

import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

enum class HeatmapMode(val label: String) {
    OUT("Out"),
    IN("In"),
    NET("Net")
}

data class HeatmapThresholds(
    val p28: Double,
    val p58: Double,
    val p84: Double
)

enum class HeatmapCellTone {
    EMPTY,
    OUTFLOW,
    INFLOW,
    BALANCED
}

data class HeatmapCellStyle(
    val tone: HeatmapCellTone,
    val level: Int,
    val balanced: Boolean = false
)

data class HeatmapDayBucket(
    val isoDate: String,
    val localDate: LocalDate,
    val outflow: Double,
    val inflow: Double,
    val count: Int,
    val transactions: List<Transaction>
) {
    val net: Double
        get() = inflow - outflow
}

data class HeatmapMonthBlock(
    val year: Int,
    val month: Int,
    val monthKey: String,
    val label: String,
    val fullLabel: String,
    val weeks: List<List<String?>>
)

data class MerchantOutflowRow(
    val merchant: String,
    val amount: Double,
    val shareFraction: Float
)

data class AccountSplitRow(
    val accountKey: String,
    val label: String,
    val count: Int,
    val outflow: Double,
    val inflow: Double
)

data class MonthlyStatementData(
    val monthKey: String,
    val fullLabel: String,
    val currencyCode: String,
    val outflow: Double,
    val inflow: Double,
    val net: Double,
    val count: Int,
    val topOutflowMerchants: List<MerchantOutflowRow>,
    val byAccount: List<AccountSplitRow>
)

data class TimelineJumpAction(
    val label: String,
    val enabled: Boolean,
    val targetIsoDate: String?
)

data class CashFlowHeatmapState(
    val primaryCurrency: String = "INR",
    val activeCurrency: String = "INR",
    val availableCurrencies: List<String> = listOf("INR"),
    val mode: HeatmapMode = HeatmapMode.OUT,
    val todayIso: String = LocalDate.now().toString(),
    val selectedDayIso: String? = null,
    val monthBlocks: List<HeatmapMonthBlock> = emptyList(),
    val dayBuckets: Map<String, HeatmapDayBucket> = emptyMap(),
    val outThresholds: HeatmapThresholds = HeatmapThresholds(1.0, 2.0, 3.0),
    val inThresholds: HeatmapThresholds = HeatmapThresholds(1.0, 2.0, 3.0),
    val netPosThresholds: HeatmapThresholds = HeatmapThresholds(1.0, 2.0, 3.0),
    val netNegThresholds: HeatmapThresholds = HeatmapThresholds(1.0, 2.0, 3.0),
    val contextLabel: String = "",
    val heroOutflow: Double = 0.0,
    val heroInflow: Double = 0.0,
    val activityTitle: String = "RECENT ACTIVITY",
    val activityEntries: List<Transaction> = emptyList(),
    val timelineJump: TimelineJumpAction = TimelineJumpAction(
        label = "Timeline",
        enabled = true,
        targetIsoDate = null
    )
) {
    val showCurrencyPicker: Boolean
        get() = availableCurrencies.size > 1

    val heroNet: Double
        get() = heroInflow - heroOutflow

    fun cellStyleFor(isoDate: String): HeatmapCellStyle =
        heatmapCellStyleFor(
            bucket = dayBuckets[isoDate],
            mode = mode,
            outThresholds = outThresholds,
            inThresholds = inThresholds,
            netPosThresholds = netPosThresholds,
            netNegThresholds = netNegThresholds
        )
}

object CashFlowHeatmapMath {
    private val MONTH_SHORT_FORMATTER = DateTimeFormatter.ofPattern("MMM", Locale.US)
    private val MONTH_FULL_FORMATTER = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
    private val DOW_SHORT_FORMATTER = DateTimeFormatter.ofPattern("EEE", Locale.US)
    private val DAY_TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

    /**
     * Exact P28 / P58 / P84 percentile thresholds over strictly positive daily values,
     * matching `direction-b-ux-prototype.html` and iOS `CashFlowHeatmapEngine`.
     */
    fun percentileThresholds(values: Collection<Double>): HeatmapThresholds {
        val sorted = values.filter { it > 0.0 }.sorted()
        if (sorted.isEmpty()) return HeatmapThresholds(1.0, 2.0, 3.0)
        fun q(p: Double): Double {
            val idx = minOf(sorted.lastIndex, floor(p * sorted.size).toInt())
            return sorted[idx]
        }
        return HeatmapThresholds(
            p28 = q(0.28),
            p58 = q(0.58),
            p84 = q(0.84)
        )
    }

    fun levelFor(value: Double, thresholds: HeatmapThresholds): Int = when {
        value <= 0.0 -> 0
        value <= thresholds.p28 -> 1
        value <= thresholds.p58 -> 2
        value <= thresholds.p84 -> 3
        else -> 4
    }

    fun Transaction.resolvedCurrency(primaryCurrency: String): String =
        currencyCode?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotBlank)
            ?: primaryCurrency.uppercase(Locale.ROOT)

    fun availableCurrencies(
        transactions: List<Transaction>,
        primaryCurrency: String
    ): List<String> {
        val normalizedPrimary = primaryCurrency.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val distinct = transactions
            .map { it.resolvedCurrency(normalizedPrimary) }
            .distinct()
        if (distinct.isEmpty()) return listOf(normalizedPrimary)
        return buildList {
            if (normalizedPrimary in distinct) add(normalizedPrimary)
            addAll(distinct.filterNot { it == normalizedPrimary }.sorted())
        }
    }

    fun isoDateForEpochMillis(
        epochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate().toString()

    fun monthKeyFor(yearMonth: YearMonth): String =
        String.format(Locale.US, "%04d-%02d", yearMonth.year, yearMonth.monthValue)

    fun formatCurrentMonthContext(today: LocalDate): String {
        val mon = today.format(MONTH_SHORT_FORMATTER).uppercase(Locale.US)
        return "$mon ${today.year} · THIS MONTH"
    }

    fun formatDayHeading(isoDate: String, today: LocalDate): String {
        val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return isoDate
        val dow = date.format(DOW_SHORT_FORMATTER).uppercase(Locale.US)
        val mon = date.format(MONTH_SHORT_FORMATTER).uppercase(Locale.US)
        val dayPadded = String.format(Locale.US, "%02d", date.dayOfMonth)
        return when (date) {
            today -> "TODAY · $dow $dayPadded $mon"
            today.minusDays(1) -> "YESTERDAY · $dow $dayPadded $mon"
            else -> "$dow $dayPadded $mon"
        }
    }

    fun formatShortDay(isoDate: String): String {
        val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return isoDate
        val mon = date.format(MONTH_SHORT_FORMATTER)
        return "${date.dayOfMonth} $mon"
    }

    fun formatActivityTimestamp(
        epochMillis: Long,
        today: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zoneId)
        return if (zdt.toLocalDate() == today) {
            zdt.format(DAY_TIME_FORMATTER)
        } else {
            zdt.format(DATE_TIME_FORMATTER)
        }
    }

    /**
     * Builds month blocks with clean vertical breaks: each month starts on its own
     * week column aligned to its real Mon(0)..Sun(6) weekday. Always covers at least
     * a trailing 12-week window ending at [today], expanding earlier to include all
     * loaded transactions in the active currency.
     */
    fun buildMonthBlocks(
        today: LocalDate,
        earliestTransactionDate: LocalDate? = null
    ): List<HeatmapMonthBlock> {
        val trailingFloor = today.minusWeeks(12)
        val startDate = if (earliestTransactionDate != null && earliestTransactionDate.isBefore(trailingFloor)) {
            earliestTransactionDate
        } else {
            trailingFloor
        }
        val startMonth = YearMonth.from(startDate)
        val endMonth = YearMonth.from(today)

        val months = mutableListOf<YearMonth>()
        var cursor = startMonth
        while (!cursor.isAfter(endMonth)) {
            months.add(cursor)
            cursor = cursor.plusMonths(1)
        }

        val crossesYearBoundary = months.first().year != months.last().year

        return months.mapIndexed { index, ym ->
            val lastDay = if (ym == endMonth) today.dayOfMonth else ym.lengthOfMonth()
            val firstDow = ym.atDay(1).dayOfWeek.value - 1 // Mon=0 .. Sun=6
            val weeks = mutableListOf<List<String?>>()
            var col = MutableList<String?>(7) { null }
            for (day in 1..lastDay) {
                val dow = (firstDow + day - 1) % 7
                if (day > 1 && dow == 0) {
                    weeks.add(col.toList())
                    col = MutableList(7) { null }
                }
                col[dow] = String.format(Locale.US, "%04d-%02d-%02d", ym.year, ym.monthValue, day)
            }
            weeks.add(col.toList())

            val baseShort = ym.atDay(1).format(MONTH_SHORT_FORMATTER).uppercase(Locale.US)
            val includeYearSuffix = ym.monthValue == 1 && (index > 0 || crossesYearBoundary)
            val label = if (includeYearSuffix) {
                "$baseShort '${String.format(Locale.US, "%02d", ym.year % 100)}"
            } else {
                baseShort
            }

            HeatmapMonthBlock(
                year = ym.year,
                month = ym.monthValue,
                monthKey = monthKeyFor(ym),
                label = label,
                fullLabel = ym.atDay(1).format(MONTH_FULL_FORMATTER),
                weeks = weeks
            )
        }
    }

    fun buildState(
        transactions: List<Transaction>,
        primaryCurrency: String,
        selectedCurrency: String?,
        mode: HeatmapMode,
        selectedDayIso: String?,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): CashFlowHeatmapState {
        val normalizedPrimary = primaryCurrency.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val currencies = availableCurrencies(transactions, normalizedPrimary)
        val activeCurrency = selectedCurrency
            ?.trim()
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it in currencies }
            ?: currencies.first()

        // Multi-currency isolation: never blend currencies without FX rates.
        val scoped = transactions
            .filter { it.resolvedCurrency(normalizedPrimary) == activeCurrency }
            .sortedByDescending { it.date }

        val grouped = linkedMapOf<String, MutableList<Transaction>>()
        var earliestDate: LocalDate? = null
        for (tx in scoped) {
            val localDate = Instant.ofEpochMilli(tx.date).atZone(zoneId).toLocalDate()
            if (localDate.isAfter(today)) continue
            if (earliestDate == null || localDate.isBefore(earliestDate)) {
                earliestDate = localDate
            }
            grouped.getOrPut(localDate.toString()) { mutableListOf() }.add(tx)
        }

        val dayBuckets = grouped.mapValues { (iso, txList) ->
            var outSum = 0.0
            var inSum = 0.0
            for (tx in txList) {
                if (tx.type == TransactionType.DEBIT) outSum += tx.amount else inSum += tx.amount
            }
            HeatmapDayBucket(
                isoDate = iso,
                localDate = LocalDate.parse(iso),
                outflow = outSum,
                inflow = inSum,
                count = txList.size,
                transactions = txList
            )
        }

        val outThresholds = percentileThresholds(dayBuckets.values.map { it.outflow })
        val inThresholds = percentileThresholds(dayBuckets.values.map { it.inflow })
        val netPosThresholds = percentileThresholds(
            dayBuckets.values.map { maxOf(0.0, it.inflow - it.outflow) }
        )
        val netNegThresholds = percentileThresholds(
            dayBuckets.values.map { maxOf(0.0, it.outflow - it.inflow) }
        )

        val monthBlocks = buildMonthBlocks(
            today = today,
            earliestTransactionDate = earliestDate
        )
        val validDates = monthBlocks
            .asSequence()
            .flatMap { it.weeks.asSequence() }
            .flatMap { it.asSequence() }
            .filterNotNull()
            .toSet()

        val effectiveSelectedDay = selectedDayIso?.takeIf { it in validDates }
        val currentMonthKey = monthKeyFor(YearMonth.from(today))

        var currentMonthOut = 0.0
        var currentMonthIn = 0.0
        for ((iso, bucket) in dayBuckets) {
            if (iso.startsWith(currentMonthKey)) {
                currentMonthOut += bucket.outflow
                currentMonthIn += bucket.inflow
            }
        }

        val selectedBucket = effectiveSelectedDay?.let { dayBuckets[it] }
        val heroOutflow = if (effectiveSelectedDay != null) {
            selectedBucket?.outflow ?: 0.0
        } else {
            currentMonthOut
        }
        val heroInflow = if (effectiveSelectedDay != null) {
            selectedBucket?.inflow ?: 0.0
        } else {
            currentMonthIn
        }

        val contextLabel = if (effectiveSelectedDay != null) {
            formatDayHeading(effectiveSelectedDay, today)
        } else {
            formatCurrentMonthContext(today)
        }

        val activityEntries = if (effectiveSelectedDay != null) {
            selectedBucket?.transactions ?: emptyList()
        } else {
            scoped.take(5)
        }

        val activityTitle = if (effectiveSelectedDay != null) {
            "ENTRIES · ${formatDayHeading(effectiveSelectedDay, today)}"
        } else {
            "RECENT ACTIVITY"
        }

        val jumpDisabled = effectiveSelectedDay != null && activityEntries.isEmpty()
        val jumpLabel = if (effectiveSelectedDay != null && !jumpDisabled) {
            "Timeline (${formatShortDay(effectiveSelectedDay)})"
        } else {
            "Timeline"
        }

        return CashFlowHeatmapState(
            primaryCurrency = normalizedPrimary,
            activeCurrency = activeCurrency,
            availableCurrencies = currencies,
            mode = mode,
            todayIso = today.toString(),
            selectedDayIso = effectiveSelectedDay,
            monthBlocks = monthBlocks,
            dayBuckets = dayBuckets,
            outThresholds = outThresholds,
            inThresholds = inThresholds,
            netPosThresholds = netPosThresholds,
            netNegThresholds = netNegThresholds,
            contextLabel = contextLabel,
            heroOutflow = heroOutflow,
            heroInflow = heroInflow,
            activityTitle = activityTitle,
            activityEntries = activityEntries,
            timelineJump = TimelineJumpAction(
                label = jumpLabel,
                enabled = !jumpDisabled,
                targetIsoDate = effectiveSelectedDay.takeIf { !jumpDisabled }
            )
        )
    }

    fun computeMonthlyStatement(
        monthKey: String,
        transactions: List<Transaction>,
        accounts: List<Account>,
        primaryCurrency: String,
        activeCurrency: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): MonthlyStatementData {
        val ym = runCatching { YearMonth.parse(monthKey) }.getOrElse { YearMonth.now() }
        val fullLabel = ym.atDay(1).format(MONTH_FULL_FORMATTER)
        val normalizedPrimary = primaryCurrency.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val normalizedActive = activeCurrency.trim().uppercase(Locale.ROOT).ifBlank { normalizedPrimary }

        val accountsById = accounts.associateBy { it.id }

        var outflow = 0.0
        var inflow = 0.0
        var count = 0
        val merchantTotals = linkedMapOf<String, Double>()
        val accountAccum = linkedMapOf<String, MutableAccountAccum>()

        // Seed owned accounts so zero-entry owned accounts still appear consistently if needed,
        // or show active ones first. Include all owned accounts + Unassigned only if present.
        accounts.forEach { acc ->
            accountAccum[acc.id] = MutableAccountAccum(
                label = formatAccountShortLabel(acc.name, acc.bank)
            )
        }

        for (tx in transactions) {
            if (tx.resolvedCurrency(normalizedPrimary) != normalizedActive) continue
            val txDate = Instant.ofEpochMilli(tx.date).atZone(zoneId).toLocalDate()
            if (monthKeyFor(YearMonth.from(txDate)) != monthKey) continue

            count += 1
            if (tx.type == TransactionType.DEBIT) {
                outflow += tx.amount
                val merchantName = tx.merchant.trim().ifBlank { "Unspecified counterparty" }
                merchantTotals[merchantName] = (merchantTotals[merchantName] ?: 0.0) + tx.amount
            } else {
                inflow += tx.amount
            }

            val knownAccount = accountsById[tx.accountId]
            val trimmedLabel = tx.accountLabel?.trim()?.takeIf(String::isNotBlank)
            val key = if (knownAccount != null) {
                knownAccount.id
            } else if (trimmedLabel != null) {
                "label:$trimmedLabel"
            } else {
                UNASSIGNED_ACCOUNT_KEY
            }
            val accum = accountAccum.getOrPut(key) {
                MutableAccountAccum(
                    label = knownAccount?.let { formatAccountShortLabel(it.name, it.bank) }
                        ?: trimmedLabel
                        ?: "Unassigned"
                )
            }
            accum.count += 1
            if (tx.type == TransactionType.DEBIT) {
                accum.outflow += tx.amount
            } else {
                accum.inflow += tx.amount
            }
        }

        val sortedMerchants = merchantTotals.entries
            .sortedByDescending { it.value }
            .take(5)
        val maxMerchant = sortedMerchants.firstOrNull()?.value?.coerceAtLeast(1.0) ?: 1.0
        val topOutflowMerchants = sortedMerchants.map { (name, amount) ->
            MerchantOutflowRow(
                merchant = name,
                amount = amount,
                shareFraction = (amount / maxMerchant).toFloat().coerceIn(0.08f, 1f)
            )
        }

        val byAccount = accountAccum.entries
            .map { (key, acc) ->
                AccountSplitRow(
                    accountKey = key,
                    label = acc.label,
                    count = acc.count,
                    outflow = acc.outflow,
                    inflow = acc.inflow
                )
            }
            .sortedWith(
                compareByDescending<AccountSplitRow> { it.count > 0 }
                    .thenByDescending { it.outflow + it.inflow }
                    .thenBy { it.label }
            )

        return MonthlyStatementData(
            monthKey = monthKey,
            fullLabel = fullLabel,
            currencyCode = normalizedActive,
            outflow = outflow,
            inflow = inflow,
            net = inflow - outflow,
            count = count,
            topOutflowMerchants = topOutflowMerchants,
            byAccount = byAccount
        )
    }

    private class MutableAccountAccum(
        val label: String,
        var count: Int = 0,
        var outflow: Double = 0.0,
        var inflow: Double = 0.0
    )

    private const val UNASSIGNED_ACCOUNT_KEY = "__unassigned__"

    internal fun formatAccountShortLabel(name: String, bank: String): String {
        val cleaned = name.trim()
        if (cleaned.isNotBlank()) return cleaned
        return bank.trim().ifBlank { "Unassigned" }
    }
}

internal fun heatmapCellStyleFor(
    bucket: HeatmapDayBucket?,
    mode: HeatmapMode,
    outThresholds: HeatmapThresholds,
    inThresholds: HeatmapThresholds,
    netPosThresholds: HeatmapThresholds,
    netNegThresholds: HeatmapThresholds
): HeatmapCellStyle {
    if (bucket == null || bucket.count == 0) {
        return HeatmapCellStyle(tone = HeatmapCellTone.EMPTY, level = 0, balanced = false)
    }
    return when (mode) {
        HeatmapMode.OUT -> {
            val lvl = CashFlowHeatmapMath.levelFor(bucket.outflow, outThresholds)
            if (lvl == 0) {
                HeatmapCellStyle(HeatmapCellTone.EMPTY, 0)
            } else {
                HeatmapCellStyle(HeatmapCellTone.OUTFLOW, lvl)
            }
        }

        HeatmapMode.IN -> {
            val lvl = CashFlowHeatmapMath.levelFor(bucket.inflow, inThresholds)
            if (lvl == 0) {
                HeatmapCellStyle(HeatmapCellTone.EMPTY, 0)
            } else {
                HeatmapCellStyle(HeatmapCellTone.INFLOW, lvl)
            }
        }

        HeatmapMode.NET -> {
            val net = bucket.inflow - bucket.outflow
            when {
                abs(net) < 1e-6 -> HeatmapCellStyle(
                    tone = HeatmapCellTone.BALANCED,
                    level = 0,
                    balanced = true
                )
                net > 0.0 -> HeatmapCellStyle(
                    tone = HeatmapCellTone.INFLOW,
                    level = CashFlowHeatmapMath.levelFor(net, netPosThresholds)
                )
                else -> HeatmapCellStyle(
                    tone = HeatmapCellTone.OUTFLOW,
                    level = CashFlowHeatmapMath.levelFor(-net, netNegThresholds)
                )
            }
        }
    }
}

object CashFlowFormatters {
    private val INDIAN_LOCALE = Locale.Builder().setLanguage("en").setRegion("IN").build()

    fun symbolFor(currencyCode: String): String = when (currencyCode.uppercase(Locale.ROOT)) {
        "INR" -> "₹"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        "JPY" -> "¥"
        "AUD" -> "A$"
        "CAD" -> "C$"
        "SGD" -> "S$"
        "CHF" -> "CHF "
        "AED" -> "AED "
        else -> "${currencyCode.uppercase(Locale.ROOT)} "
    }

    fun formatAmount(
        amount: Double,
        currencyCode: String,
        signed: Boolean = false,
        compact: Boolean = false
    ): String {
        val code = currencyCode.uppercase(Locale.ROOT)
        val symbol = symbolFor(code)
        val magnitude = abs(amount)
        val sign = when {
            amount < -1e-6 -> "−"
            signed && amount > 1e-6 -> "+"
            else -> ""
        }

        if (compact) {
            if (code == "INR") {
                if (magnitude >= 100_000.0) {
                    return String.format(Locale.US, "%s%s%.1fL", sign, symbol, magnitude / 100_000.0)
                }
                if (magnitude >= 1_000.0) {
                    return String.format(Locale.US, "%s%s%.1fk", sign, symbol, magnitude / 1_000.0)
                }
            } else {
                if (magnitude >= 1_000_000.0) {
                    return String.format(Locale.US, "%s%s%.1fM", sign, symbol, magnitude / 1_000_000.0)
                }
                if (magnitude >= 1_000.0) {
                    return String.format(Locale.US, "%s%s%.1fk", sign, symbol, magnitude / 1_000.0)
                }
            }
        }

        val locale = if (code == "INR") INDIAN_LOCALE else Locale.US
        val formatter = NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 0
            minimumFractionDigits = 0
        }
        return "$sign$symbol${formatter.format(magnitude.roundToLong())}"
    }
}
