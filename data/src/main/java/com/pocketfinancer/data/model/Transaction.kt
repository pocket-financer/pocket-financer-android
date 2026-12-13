package com.pocketfinancer.data.model

data class TransactionLinkedSource(
    val id: String,
    val transactionId: String,
    val sourceId: String,
    val sourceChannel: String,
    val sourceAppPackage: String? = null,
    val sourceAppDisplayName: String? = null,
    val sourceTitle: String? = null,
    val sender: String,
    val rawMessage: String,
    val occurredAt: Long,
    val linkedAt: Long,
    val linkReason: String
)

/**
 * Domain model — decoupled from Room entity.
 */
data class Transaction(
    val id: String,
    val amount: Double,
    val merchant: String,
    val date: Long,
    val type: TransactionType,
    val accountId: String,
    val accountLabel: String?,
    val rawMessage: String,
    val sender: String,
    val isEdited: Boolean = false,
    val slmPromptEvalMs: Long? = null,
    val slmEvalMs: Long? = null,
    val slmNumTokens: Int? = null,
    val slmModelName: String? = null,
    val sourceIdentity: SmsSourceIdentity? = null,
    val exactMinorUnits: Long? = null,
    val currencyCode: String? = null,
    val currencyScale: Int? = null,
    val currentRevisionId: String? = null,
    val legacyPrecisionStatus: String = "legacy_double_original_precision_unknown",
    val sourceChannel: String = "sms",
    val linkedSources: List<TransactionLinkedSource> = emptyList()
)

enum class TransactionType {
    DEBIT, CREDIT;

    companion object {
        fun fromString(s: String): TransactionType =
            if (s.equals("credit", ignoreCase = true)) CREDIT else DEBIT
    }
}
