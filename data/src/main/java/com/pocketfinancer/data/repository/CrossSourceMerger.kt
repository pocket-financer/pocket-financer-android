package com.pocketfinancer.data.repository

import com.pocketfinancer.data.model.SmsSourceIdentity
import java.util.Locale
import kotlin.math.abs

/**
 * Pure 4-signal cross-source deduplication & account-upgrade policy (`alert-pipeline/2`).
 *
 * Matches companion alerts across channels (e.g., `Google Wallet + Bank Push`,
 * `Google Pay + Bank SMS`, `Bank Push + Email`) using evidence strength rather
 * than a single rigid timer, while never silently merging same-source repeats.
 */
object CrossSourceMerger {
    const val SAME_SOURCE_DUPLICATE_WINDOW_MS = 300_000L          // 5 minutes
    const val CROSS_SOURCE_TIGHT_WINDOW_MS = 300_000L           // 5 minutes
    const val CROSS_SOURCE_AMBIGUOUS_WINDOW_MS = 21_600_000L    // 6 hours
    const val CROSS_SOURCE_EXTENDED_WINDOW_MS = 86_400_000L     // 24 hours
    const val CROSS_SOURCE_EMBEDDED_TIME_LAG_MS = 172_800_000L  // 48 hours
    const val CROSS_SOURCE_UTR_WINDOW_MS = 604_800_000L         // 7 days

    data class IncomingEvent(
        val sourceId: String,
        val sourceChannel: String,
        val sourceConnector: String,
        val sourceAppPackage: String?,
        val amountMinorUnits: Long,
        val currency: String,
        val direction: String,
        val counterparty: String?,
        val accountId: String,
        val accountKind: String,
        val occurredAtEpochMs: Long,
        val referenceIds: Set<String> = emptySet(),
        val embeddedTimestampsEpochMs: List<Long> = emptyList()
    )

    data class CandidateSourceSlot(
        val sourceChannel: String,
        val sourceConnector: String,
        val sourceAppPackage: String?,
        val referenceIds: Set<String> = emptySet()
    )

    data class CandidateTransaction(
        val transactionId: String,
        val amountMinorUnits: Long,
        val currency: String,
        val direction: String,
        val counterparty: String?,
        val accountId: String,
        val accountKind: String,
        val occurredAtEpochMs: Long,
        val isEdited: Boolean,
        val slots: List<CandidateSourceSlot>
    )

    sealed interface Decision {
        data object Distinct : Decision
        data class SameSourcePossibleDuplicate(val targetTransactionId: String) : Decision
        data class AutoMerge(
            val targetTransactionId: String,
            val linkReason: String,
            val upgradeAccount: Boolean,
            val enrichCounterparty: String?
        ) : Decision
        data class AmbiguousReview(
            val targetTransactionId: String,
            val reasonCode: String
        ) : Decision
    }

    fun evaluate(
        incoming: IncomingEvent,
        candidates: List<CandidateTransaction>
    ): Decision {
        val matchingAmountAndDir = candidates.filter {
            it.direction == incoming.direction &&
                it.amountMinorUnits == incoming.amountMinorUnits &&
                it.currency.equals(incoming.currency, ignoreCase = true)
        }
        if (matchingAmountAndDir.isEmpty()) return Decision.Distinct

        // Same-source duplicate check first: same connector (and same package for notifications)
        // within 5 minutes must ALWAYS route to Needs Review, never auto-merge or silently drop.
        val sameSourceDup = matchingAmountAndDir.firstOrNull { candidate ->
            abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs) <= SAME_SOURCE_DUPLICATE_WINDOW_MS &&
                candidate.slots.any { slot -> isSameSource(slot, incoming) }
        }
        if (sameSourceDup != null) {
            return Decision.SameSourcePossibleDuplicate(sameSourceDup.transactionId)
        }

        // Cross-source candidates: must have an open slot for the incoming channel/app.
        val crossSourceCandidates = matchingAmountAndDir.filter { candidate ->
            candidate.slots.none { slot -> isSameSource(slot, incoming) }
        }.sortedBy { abs(it.occurredAtEpochMs - incoming.occurredAtEpochMs) }

        val incomingNormRefs = incoming.referenceIds.map(::normalizeRef).filter { it.isNotEmpty() }.toSet()

        // Pass 1: Signal 1 (UTR / Ref ID match up to 7 days)
        if (incomingNormRefs.isNotEmpty()) {
            for (candidate in crossSourceCandidates) {
                if (abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs) > CROSS_SOURCE_UTR_WINDOW_MS) {
                    continue
                }
                val candidateRefs = candidate.slots
                    .flatMap { it.referenceIds }
                    .map(::normalizeRef)
                    .filter { it.isNotEmpty() }
                    .toSet()
                if (candidateRefs.isNotEmpty()) {
                    if (incomingNormRefs.intersect(candidateRefs).isNotEmpty()) {
                        return autoMergeDecision(incoming, candidate, "signal_1_utr")
                    }
                    // Both carry reference IDs and they are disjoint -> definitely distinct.
                }
            }
        }

        // Remaining signals exclude candidates whose reference IDs explicitly conflict.
        val nonConflictingCandidates = crossSourceCandidates.filter { candidate ->
            val candidateRefs = candidate.slots
                .flatMap { it.referenceIds }
                .map(::normalizeRef)
                .filter { it.isNotEmpty() }
                .toSet()
            incomingNormRefs.isEmpty() || candidateRefs.isEmpty() ||
                incomingNormRefs.intersect(candidateRefs).isNotEmpty()
        }

        // Pass 2: Signal 2 (Embedded timestamp inside delayed SMS/Email within ±5 min up to 48h)
        if (incoming.embeddedTimestampsEpochMs.isNotEmpty()) {
            for (candidate in nonConflictingCandidates) {
                val deliveryGap = abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs)
                if (deliveryGap > CROSS_SOURCE_EMBEDDED_TIME_LAG_MS) continue
                val embeddedMatch = incoming.embeddedTimestampsEpochMs.any { embeddedMs ->
                    abs(embeddedMs - candidate.occurredAtEpochMs) <= CROSS_SOURCE_TIGHT_WINDOW_MS
                }
                if (embeddedMatch) {
                    return autoMergeDecision(incoming, candidate, "signal_2_embedded_time")
                }
            }
        }

        // Pass 3: Signal 3 (<= 5 min tight window + compatible account)
        for (candidate in nonConflictingCandidates) {
            val gap = abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs)
            if (gap <= CROSS_SOURCE_TIGHT_WINDOW_MS && accountsCompatible(incoming, candidate)) {
                return autoMergeDecision(incoming, candidate, "signal_3_tight_window")
            }
        }

        // Pass 4a: 5 min - 24h & Counterparty tokens match & compatible account -> Auto-merge
        for (candidate in nonConflictingCandidates) {
            val gap = abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs)
            if (gap in (CROSS_SOURCE_TIGHT_WINDOW_MS + 1)..CROSS_SOURCE_EXTENDED_WINDOW_MS &&
                accountsCompatible(incoming, candidate) &&
                counterpartiesMatch(incoming.counterparty, candidate.counterparty)
            ) {
                return autoMergeDecision(incoming, candidate, "signal_4a_counterparty_match")
            }
        }

        // Pass 4b: 5 min - 6h & compatible account & counterparty differs/missing -> Needs Review
        for (candidate in nonConflictingCandidates) {
            val gap = abs(candidate.occurredAtEpochMs - incoming.occurredAtEpochMs)
            if (gap in (CROSS_SOURCE_TIGHT_WINDOW_MS + 1)..CROSS_SOURCE_AMBIGUOUS_WINDOW_MS &&
                accountsCompatible(incoming, candidate)
            ) {
                return Decision.AmbiguousReview(
                    targetTransactionId = candidate.transactionId,
                    reasonCode = "possible_delayed_duplicate"
                )
            }
        }

        return Decision.Distinct
    }

    private fun autoMergeDecision(
        incoming: IncomingEvent,
        candidate: CandidateTransaction,
        linkReason: String
    ): Decision.AutoMerge {
        val upgradeAccount = !candidate.isEdited &&
            GroundedAccountResolver.accountKindRank(incoming.accountKind) >
            GroundedAccountResolver.accountKindRank(candidate.accountKind)
        val enrichCounterparty = if (
            !candidate.isEdited &&
            (candidate.counterparty.isNullOrBlank() ||
                candidate.counterparty.equals("Unspecified counterparty", ignoreCase = true)) &&
            !incoming.counterparty.isNullOrBlank()
        ) {
            incoming.counterparty.trim()
        } else {
            null
        }
        return Decision.AutoMerge(
            targetTransactionId = candidate.transactionId,
            linkReason = linkReason,
            upgradeAccount = upgradeAccount,
            enrichCounterparty = enrichCounterparty
        )
    }

    private fun isSameSource(slot: CandidateSourceSlot, incoming: IncomingEvent): Boolean {
        if (slot.sourceConnector != incoming.sourceConnector) return false
        return if (incoming.sourceConnector == SmsSourceIdentity.ANDROID_NOTIFICATION_CONNECTOR ||
            incoming.sourceConnector == SmsSourceIdentity.EMAIL_NOTIFICATION_CONNECTOR
        ) {
            val slotPkg = slot.sourceAppPackage?.trim()?.lowercase(Locale.ROOT)
            val incPkg = incoming.sourceAppPackage?.trim()?.lowercase(Locale.ROOT)
            !slotPkg.isNullOrEmpty() && slotPkg == incPkg
        } else {
            slot.sourceChannel == incoming.sourceChannel
        }
    }

    internal fun accountsCompatible(
        incoming: IncomingEvent,
        candidate: CandidateTransaction
    ): Boolean {
        if (incoming.accountId == candidate.accountId) return true
        val incRank = GroundedAccountResolver.accountKindRank(incoming.accountKind)
        val candRank = GroundedAccountResolver.accountKindRank(candidate.accountKind)
        // Two distinct specific instruments (vpa/card/bank_account, rank >= 3) are incompatible;
        // payment_app (rank 1) and wallet_pass (rank 2) hubs remain compatible with each other and with specific instruments.
        return !(incRank >= 3 && candRank >= 3)
    }

    internal fun counterpartiesMatch(first: String?, second: String?): Boolean {
        val tokensA = meaningfulTokens(first)
        val tokensB = meaningfulTokens(second)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        return tokensA.intersect(tokensB).isNotEmpty()
    }

    private fun meaningfulTokens(value: String?): Set<String> = value
        ?.lowercase(Locale.ROOT)
        ?.split(Regex("[^a-z0-9]+"))
        ?.filter { it.length >= 3 && it !in STOP_WORDS }
        ?.toSet()
        ?: emptySet()

    private fun normalizeRef(ref: String): String =
        ref.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private val STOP_WORDS = setOf(
        "the", "and", "for", "inc", "ltd", "pvt", "llc", "upi", "pay", "payment",
        "payments", "india", "store", "mart", "online", "bank", "unspecified", "counterparty"
    )
}
