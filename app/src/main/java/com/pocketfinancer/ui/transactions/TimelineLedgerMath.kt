package com.pocketfinancer.ui.transactions

import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.ui.home.CashFlowHeatmapMath
import com.pocketfinancer.ui.home.CashFlowHeatmapMath.resolvedCurrency
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TimelineDirectionFilter(val label: String) {
    ALL("All"),
    OUT("Out"),
    IN("In");

    companion object {
        fun fromLegacySegment(segment: String): TimelineDirectionFilter = when (segment.lowercase(Locale.ROOT)) {
            "debits", "out" -> OUT
            "credits", "in" -> IN
            else -> ALL
        }
    }
}

const val TIMELINE_ALL_ACCOUNTS_FILTER = "All"
const val TIMELINE_UNASSIGNED_ACCOUNT_FILTER = "__unassigned__"

data class TimelineDayCurrencyTotal(
    val currencyCode: String,
    val inflow: Double,
    val outflow: Double
)

data class TimelineDayGroup(
    val isoDate: String,
    val heading: String,
    val entries: List<Transaction>,
    val currencyTotals: List<TimelineDayCurrencyTotal>
)

object TimelineLedgerMath {
    private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun isUnassigned(
        transaction: Transaction,
        knownAccountIds: Set<String>
    ): Boolean {
        val id = transaction.accountId.trim()
        if (id.isEmpty() || id == "__UNKNOWN__") return true
        return knownAccountIds.isNotEmpty() && id !in knownAccountIds
    }

    fun hasUnassignedTransactions(
        transactions: List<Transaction>,
        accounts: List<Account>
    ): Boolean {
        val knownIds = accounts.map { it.id }.toSet()
        return transactions.any { isUnassigned(it, knownIds) }
    }

    /**
     * Filters transactions by direction, account (or Unassigned), and search query,
     * then locks strict Monotonic Newest-First ordering:
     * - Days ordered newest-first (`TODAY` -> `YESTERDAY` -> older)
     * - Entries within each day ordered newest-first (`18:42` -> `08:51`)
     * Daily inflow/outflow totals are grouped per currency and never blended.
     */
    fun filterAndGroup(
        transactions: List<Transaction>,
        directionFilter: TimelineDirectionFilter,
        selectedAccountFilter: String,
        searchQuery: String,
        accounts: List<Account>,
        primaryCurrency: String,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<TimelineDayGroup> {
        val normalizedPrimary = primaryCurrency.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val accountsById = accounts.associateBy { it.id }
        val knownIds = accountsById.keys
        val query = searchQuery.trim()

        val filtered = transactions.asSequence()
            .filter { tx ->
                when (directionFilter) {
                    TimelineDirectionFilter.ALL -> true
                    TimelineDirectionFilter.OUT -> tx.type == TransactionType.DEBIT
                    TimelineDirectionFilter.IN -> tx.type == TransactionType.CREDIT
                }
            }
            .filter { tx ->
                when (selectedAccountFilter) {
                    TIMELINE_ALL_ACCOUNTS_FILTER -> true
                    TIMELINE_UNASSIGNED_ACCOUNT_FILTER -> isUnassigned(tx, knownIds)
                    else -> tx.accountId == selectedAccountFilter
                }
            }
            .filter { tx ->
                if (query.isEmpty()) {
                    true
                } else {
                    val accountName = accountsById[tx.accountId]?.name
                    val formattedAccount = accountDisplayLabel(tx, accountsById)
                    tx.merchant.contains(query, ignoreCase = true) ||
                        tx.amount.toString().contains(query, ignoreCase = true) ||
                        (tx.accountLabel?.contains(query, ignoreCase = true) == true) ||
                        (accountName?.contains(query, ignoreCase = true) == true) ||
                        formattedAccount.contains(query, ignoreCase = true)
                }
            }
            // Monotonic newest-first across both days and intra-day entries
            .sortedWith(
                compareByDescending<Transaction> { it.date }
                    .thenBy { it.id }
            )
            .toList()

        val grouped = linkedMapOf<String, MutableList<Transaction>>()
        for (tx in filtered) {
            val iso = CashFlowHeatmapMath.isoDateForEpochMillis(tx.date, zoneId)
            grouped.getOrPut(iso) { mutableListOf() }.add(tx)
        }

        return grouped.entries.map { (isoDate, dayEntries) ->
            val totalsByCurrency = linkedMapOf<String, Pair<Double, Double>>()
            for (tx in dayEntries) {
                val code = tx.resolvedCurrency(normalizedPrimary)
                val (prevIn, prevOut) = totalsByCurrency[code] ?: (0.0 to 0.0)
                totalsByCurrency[code] = if (tx.type == TransactionType.CREDIT) {
                    (prevIn + tx.amount) to prevOut
                } else {
                    prevIn to (prevOut + tx.amount)
                }
            }
            val orderedTotals = totalsByCurrency.entries
                .sortedWith(
                    compareBy<Map.Entry<String, Pair<Double, Double>>> { it.key != normalizedPrimary }
                        .thenBy { it.key }
                )
                .map { (code, pair) ->
                    TimelineDayCurrencyTotal(
                        currencyCode = code,
                        inflow = pair.first,
                        outflow = pair.second
                    )
                }

            TimelineDayGroup(
                isoDate = isoDate,
                heading = CashFlowHeatmapMath.formatDayHeading(isoDate, today),
                entries = dayEntries,
                currencyTotals = orderedTotals
            )
        }
    }

    fun formatEntryTime(
        epochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String = Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(TIME_FORMATTER)

    fun formatAccountChipLabel(account: Account): String {
        val rawBank = account.bank.trim()
        val bank = if (
            rawBank.isBlank() ||
            rawBank.equals("Unknown Bank", ignoreCase = true) ||
            rawBank.equals("Unknown", ignoreCase = true)
        ) {
            ""
        } else {
            shortBankName(rawBank)
        }
        val digits = extractLast4Digits(account.name)
        return when {
            bank.isNotEmpty() && digits.isNotEmpty() -> "$bank ··$digits"
            digits.isNotEmpty() -> "A/c ··$digits"
            bank.isNotEmpty() -> bank
            account.name.isNotBlank() -> account.name.trim()
            else -> "Unassigned"
        }
    }

    fun accountDisplayLabel(
        transaction: Transaction,
        accountsById: Map<String, Account>
    ): String {
        accountsById[transaction.accountId]?.let { return formatAccountChipLabel(it) }
        val raw = transaction.accountLabel?.trim()
        if (raw.isNullOrEmpty() || raw == "__UNKNOWN__") return "Unassigned"
        val digits = extractLast4Digits(raw)
        val cleaned = raw
            .replace(Regex("A/c|Card|Account", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[Xx*]+\\d*"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val bank = shortBankName(cleaned)
        return when {
            bank.isNotEmpty() && digits.isNotEmpty() -> "$bank ··$digits"
            digits.isNotEmpty() -> "A/c ··$digits"
            bank.isNotEmpty() -> bank
            else -> "Unassigned"
        }
    }

    internal fun extractLast4Digits(text: String): String {
        val runs = Regex("\\d+").findAll(text).toList()
        val longRun = runs.lastOrNull { it.value.length >= 3 } ?: runs.lastOrNull()
        return longRun?.value?.takeLast(4).orEmpty()
    }

    private fun shortBankName(raw: String): String {
        if (raw.isBlank()) return ""
        return when {
            raw.contains("State Bank of India", ignoreCase = true) ||
                raw.contains("SBI", ignoreCase = true) -> "SBI"
            raw.contains("HDFC", ignoreCase = true) -> "HDFC"
            raw.contains("ICICI", ignoreCase = true) -> "ICICI"
            raw.contains("Axis", ignoreCase = true) -> "Axis"
            raw.contains("Kotak", ignoreCase = true) -> "Kotak"
            raw.contains("Standard Chartered", ignoreCase = true) -> "SCB"
            raw.contains("Federal", ignoreCase = true) -> "Federal"
            raw.contains("Paytm", ignoreCase = true) -> "Paytm"
            raw.contains("PhonePe", ignoreCase = true) -> "PhonePe"
            else -> raw.split(" ").firstOrNull().orEmpty().take(10)
        }
    }
}
