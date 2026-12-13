package com.pocketfinancer.data.repository

import androidx.room.withTransaction
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.dao.AccountDao
import com.pocketfinancer.data.db.dao.SmsProcessingDao
import com.pocketfinancer.data.db.dao.TransactionDao
import com.pocketfinancer.data.db.dao.TransactionRevisionDao
import com.pocketfinancer.data.db.entity.TransactionEntity
import com.pocketfinancer.data.db.entity.TransactionLinkedSourceEntity
import com.pocketfinancer.data.db.entity.TransactionRevisionEntity
import com.pocketfinancer.data.db.entity.SmsUserFeedbackEventEntity
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.db.entity.AccountAliasEntity
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsPersistenceDecisionEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsProcessingTraceEventEntity
import com.pocketfinancer.data.db.entity.SmsReconstructedResultEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class SmsReviewAction(val wireValue: String) {
    CONFIRM("confirm"),
    CORRECT("correct"),
    REJECT("reject"),
    SAVE_DRAFT("save_draft"),
    RETRY("retry")
}

enum class SmsFieldGroundingClassification(val wireValue: String) {
    SELECTED_EXISTING_CANDIDATE("selected_existing_candidate"),
    CHANGED_INTERPRETATION_AMONG_CANDIDATES("changed_interpretation_among_candidates"),
    SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS("supplied_source_supported_candidate_miss"),
    SUPPLIED_MANUAL_UNGROUNDED_VALUE("supplied_manual_ungrounded_value")
}

data class SmsFieldCorrection(
    val field: String,
    val classification: SmsFieldGroundingClassification,
    val previousRevisionId: String?,
    val candidateId: String?,
    val evidenceJson: String?,
    val newValueJson: String
)

data class SmsReviewCommand(
    val actionId: String,
    val reviewCaseId: String,
    val expectedRevision: Long,
    val action: SmsReviewAction,
    val corrections: List<SmsFieldCorrection> = emptyList(),
    val retryConfiguration: String? = null
)

data class SmsReviewReceipt(
    val actionId: String,
    val reviewCaseId: String,
    val resultingRevision: Long,
    val replayed: Boolean
)

data class DuplicateWindowTransactionSummary(
    val transactionId: String,
    val merchant: String,
    val direction: String,
    val amountMinorUnits: Long?,
    val currencyCode: String?,
    val accountId: String,
    val accountLabel: String?,
    val occurredAtEpochMs: Long,
    val legacyAmount: Double = 0.0
)

data class SmsReviewInboxItem(
    val reviewCase: SmsReviewCaseEntity,
    val sender: String,
    val receiptTimestampEpochMs: Long,
    val direction: String? = null,
    val amountMinorUnits: Long? = null,
    val currency: String? = null,
    val counterparty: String? = null
)

data class SmsReviewDetails(
    val reviewCase: SmsReviewCaseEntity,
    val source: AdmittedSmsSourceEntity,
    val operation: SmsProcessingOperationEntity,
    val trace: List<SmsProcessingTraceEventEntity>,
    val reconstructedResult: SmsReconstructedResultEntity?,
    val persistenceDecision: SmsPersistenceDecisionEntity?,
    val feedback: List<SmsUserFeedbackEventEntity>,
    val accounts: List<AccountEntity>,
    val groundedProposal: SmsReviewProposal?,
    val draftProposal: SmsReviewProposal?,
    val draftCorrections: List<SmsFieldCorrection>,
    val retainedEvidence: SmsReviewRetainedEvidence?,
    val windowDuplicateMatchCount: Int = 0,
    val duplicateMatches: List<DuplicateWindowTransactionSummary> = emptyList(),
    val matchingAccountIds: List<String> = emptyList()
)

@Singleton
class SmsReviewRepository @Inject constructor(
    private val database: AppDatabase,
    private val dao: SmsProcessingDao,
    private val transactionDao: TransactionDao,
    private val revisionDao: TransactionRevisionDao,
    private val accountDao: AccountDao
) {
    suspend fun openCases(): List<SmsReviewCaseEntity> = dao.getOpenReviewCases()

    fun observeOpenCases(): Flow<List<SmsReviewCaseEntity>> = dao.observeOpenReviewCases()

    fun observeOpenCaseCount(): Flow<Int> = dao.observeOpenReviewCaseCount()

    fun observeOpenReviewCount(): Flow<Int> = dao.observeOpenReviewCaseCount()

    suspend fun activeOperations(): List<SmsProcessingOperationEntity> = dao.getActiveOperations()

    fun observeActiveOperations(): Flow<List<SmsProcessingOperationEntity>> =
        dao.observeActiveOperations()

    fun observeOpenInboxItems(): Flow<List<SmsReviewInboxItem>> =
        dao.observeOpenReviewCases().map { cases -> buildInboxItems(cases) }

    suspend fun openInboxItems(): List<SmsReviewInboxItem> =
        buildInboxItems(dao.getOpenReviewCases())

    suspend fun matchingAccountIds(accountReference: String): List<String> {
        val normalized = SmsReviewGrounding.normalizeAccount(accountReference)
        if (normalized.isBlank()) return emptyList()
        val aliasKey = aliasKeyFor(normalized)
        val aliasHash = SmsProcessingStore.sha256(aliasKey)
        val aliasMatchedIds = revisionDao.findConfirmedAliases(
            aliasHash,
            GroundedAccountResolver.MATCHING_SCOPE
        ).mapNotNull { accountDao.getById(it.accountId)?.id }
        val nameMatchedIds = accountDao.getAllOnce()
            .filter { SmsReviewGrounding.normalizeAccount(it.name) == normalized }
            .map { it.id }
        return (aliasMatchedIds + nameMatchedIds).distinct().sorted()
    }
    suspend fun details(reviewCaseId: String): SmsReviewDetails {
        val review = dao.getReviewCase(reviewCaseId)
            ?: throw SmsProcessingStoreException("Review case not found")
        val source = dao.getSource(review.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        val operation = dao.getOperation(review.currentOperationId)
            ?: throw SmsProcessingStoreException("Processing operation not found")
        val reconstructed = dao.getReconstructedResult(operation.id)
        val extension = dao.getReviewCaseV2Extension(review.id)
        val proposal = SmsReviewGrounding.proposal(
            reconstructed?.semanticResultJson,
            source.rawMessage
        )
        val draftCorrections = runCatching {
            SmsReviewGrounding.correctionsFromJson(review.draftJson)
        }.getOrDefault(emptyList())
        val draftProposal = proposal?.let { base ->
            runCatching {
                SmsReviewGrounding.applyCorrections(
                    base,
                    source.rawMessage,
                    draftCorrections.filter {
                        it.evidenceJson != null || it.field == "counterparty"
                    }
                )
            }.getOrNull()
        }
        val accounts = accountDao.getAllOnce()
        val retained = SmsReviewGrounding.retainedEvidence(
            extension,
            operation.configurationJson,
            source.rawMessage
        )
        val primaryCurrency = retained?.primaryCurrency
            ?: runCatching {
                JSONObject(operation.configurationJson)
                    .optJSONObject("currency_context")
                    ?.optString("primary_currency")
                    ?.takeIf(String::isNotBlank)
            }.getOrNull()
        val isDelayedDup = review.reasonCodesJson.contains("possible_delayed_duplicate")
        val duplicateMatches = if (proposal != null && isDelayedDup) {
            transactionDao.findCrossSourceCandidates(
                direction = proposal.direction,
                minorUnits = proposal.amountMinorUnits,
                currency = proposal.currency.uppercase(Locale.ROOT),
                occurredAtEpochMs = proposal.receiptTimestampEpochMs,
                windowMs = CrossSourceMerger.CROSS_SOURCE_AMBIGUOUS_WINDOW_MS,
                excludeSourceId = source.id
            ).map { tx ->
                DuplicateWindowTransactionSummary(
                    transactionId = tx.id,
                    merchant = tx.merchant,
                    direction = tx.type,
                    amountMinorUnits = tx.exactMinorUnits,
                    currencyCode = tx.currencyCode,
                    accountId = tx.accountId,
                    accountLabel = accounts.firstOrNull { it.id == tx.accountId }?.name,
                    occurredAtEpochMs = tx.date,
                    legacyAmount = tx.amount
                )
            }
        } else {
            proposal?.resolvedAccountId?.let { accountId ->
                matchingDuplicatesInWindow(
                    accountId = accountId,
                    direction = proposal.direction,
                    minorUnits = proposal.amountMinorUnits,
                    currency = proposal.currency,
                    occurredAtEpochMs = proposal.receiptTimestampEpochMs,
                    excludeSourceId = source.id,
                    excludeOperationId = operation.id,
                    accountsById = accounts.associateBy { it.id },
                    primaryCurrency = primaryCurrency
                )
            }.orEmpty()
        }
        val accountRef = proposal?.accountReference
            ?: retained?.slmFields?.get("account")?.sourceSpan?.text
            ?: retained?.analyzerSuggestions?.firstOrNull { it.kind == "account" }?.sourceSpan?.text
        val matchingAccounts = accountRef?.let { matchingAccountIds(it) }.orEmpty()
        return SmsReviewDetails(
            reviewCase = review,
            source = source,
            operation = operation,
            trace = dao.getTrace(operation.id),
            reconstructedResult = reconstructed,
            persistenceDecision = dao.getPersistenceDecision(operation.id),
            feedback = dao.getFeedbackHistory(review.id),
            accounts = accounts,
            groundedProposal = proposal,
            draftProposal = draftProposal,
            draftCorrections = draftCorrections,
            retainedEvidence = retained,
            windowDuplicateMatchCount = duplicateMatches.size,
            duplicateMatches = duplicateMatches,
            matchingAccountIds = matchingAccounts
        )
    }

    suspend fun countPossibleDuplicatesInWindow(
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long,
        excludeSourceId: String? = null,
        excludeOperationId: String? = null,
        windowMs: Long = DUPLICATE_WINDOW_MS
    ): Int = matchingDuplicatesInWindow(
        accountId = accountId,
        direction = direction,
        minorUnits = minorUnits,
        currency = currency,
        occurredAtEpochMs = occurredAtEpochMs,
        excludeSourceId = excludeSourceId,
        excludeOperationId = excludeOperationId,
        windowMs = windowMs
    ).size

    suspend fun matchingDuplicatesInWindow(
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long,
        excludeSourceId: String? = null,
        excludeOperationId: String? = null,
        windowMs: Long = DUPLICATE_WINDOW_MS,
        primaryCurrency: String? = null
    ): List<DuplicateWindowTransactionSummary> = matchingDuplicatesInWindow(
        accountId = accountId,
        direction = direction,
        minorUnits = minorUnits,
        currency = currency,
        occurredAtEpochMs = occurredAtEpochMs,
        excludeSourceId = excludeSourceId,
        excludeOperationId = excludeOperationId,
        windowMs = windowMs,
        accountsById = accountDao.getAllOnce().associateBy { it.id },
        primaryCurrency = primaryCurrency
    )

    private suspend fun matchingDuplicatesInWindow(
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long,
        excludeSourceId: String?,
        excludeOperationId: String?,
        windowMs: Long = DUPLICATE_WINDOW_MS,
        accountsById: Map<String, AccountEntity>,
        primaryCurrency: String? = null
    ): List<DuplicateWindowTransactionSummary> {
        val normalizedCurrency = currency.uppercase(Locale.ROOT)
        val scale = CurrencyScaleRegistry.scale(normalizedCurrency) ?: return emptyList()
        val includeLegacy = if (
            primaryCurrency == null || normalizedCurrency.equals(primaryCurrency, ignoreCase = true)
        ) 1 else 0
        var scaleFactor = 1.0
        repeat(scale) { scaleFactor *= 10.0 }
        return transactionDao.findMatchingTransactionsInWindow(
            accountId = accountId,
            direction = direction,
            minorUnits = minorUnits,
            currency = normalizedCurrency,
            occurredAtEpochMs = occurredAtEpochMs,
            windowMs = windowMs,
            excludeSourceId = excludeSourceId,
            excludeOperationId = excludeOperationId,
            includeLegacyNullCurrency = includeLegacy,
            scaleFactor = scaleFactor
        ).map { tx ->
            DuplicateWindowTransactionSummary(
                transactionId = tx.id,
                merchant = tx.merchant,
                direction = tx.type,
                amountMinorUnits = tx.exactMinorUnits,
                currencyCode = tx.currencyCode,
                accountId = tx.accountId,
                accountLabel = accountsById[tx.accountId]?.name,
                occurredAtEpochMs = tx.date,
                legacyAmount = tx.amount
            )
        }
    }

    suspend fun resolve(command: SmsReviewCommand, now: Long): SmsReviewReceipt =
        database.withTransaction {
        require(UUID.fromString(command.actionId).toString() == command.actionId.lowercase())
        dao.getFeedbackByAction(command.actionId)?.let { event ->
            check(event.reviewCaseId == command.reviewCaseId) {
                "Feedback action belongs to another review"
            }
            return@withTransaction SmsReviewReceipt(
                event.actionId,
                requireNotNull(event.reviewCaseId),
                event.resultingReviewRevision,
                replayed = true
            )
        }
        val review = dao.getReviewCase(command.reviewCaseId)
            ?: throw SmsProcessingStoreException("Review case not found")
        check(review.revision == command.expectedRevision) { "Review revision conflict" }
        validate(command)
        val resultingRevision = command.expectedRevision + 1
        val previousHash = dao.getLatestFeedback(command.reviewCaseId)?.eventHash
        val correctionsJson = correctionsJson(command.corrections)
        val transactionRevisionId = if (command.action == SmsReviewAction.CORRECT) {
            projectReview(review.currentOperationId, command, now)
        } else {
            if (command.action == SmsReviewAction.CONFIRM) {
                throw IllegalArgumentException("Automatic-policy review requires an explicit confirmed projection")
            }
            null
        }
        val eventHash = SmsProcessingStore.sha256(
            canonicalFeedback(
                command = command,
                operationId = review.currentOperationId,
                resultingRevision = resultingRevision,
                correctionsJson = correctionsJson,
                previousHash = previousHash
            )
        )
        val event = SmsUserFeedbackEventEntity(
            actionId = command.actionId,
            reviewCaseId = command.reviewCaseId,
            operationId = review.currentOperationId,
            transactionId = transactionRevisionId?.let { revisionId ->
                revisionDao.getById(revisionId)?.transactionId
            },
            transactionRevisionId = transactionRevisionId,
            expectedReviewRevision = command.expectedRevision,
            resultingReviewRevision = resultingRevision,
            action = command.action.wireValue,
            actorClass = "user",
            actorIdHash = SmsProcessingStore.sha256("local-owner"),
            correctionsJson = correctionsJson,
            retryConfiguration = command.retryConfiguration,
            canonicalLabelId = null,
            canonicalLabelRevision = null,
            previousEventHash = previousHash,
            eventHash = eventHash,
            createdAt = now
        )
        val state = when (command.action) {
            SmsReviewAction.CONFIRM -> "confirmed"
            SmsReviewAction.CORRECT -> "corrected"
            SmsReviewAction.REJECT -> "rejected"
            SmsReviewAction.SAVE_DRAFT -> "draft"
            SmsReviewAction.RETRY -> "waiting_retry"
        }
        val draft = if (
            command.action == SmsReviewAction.SAVE_DRAFT ||
            command.action == SmsReviewAction.CORRECT
        ) {
            correctionsJson
        } else {
            null
        }
        check(dao.insertFeedbackAndAdvanceReview(event, state, draft, now))
        if (command.action == SmsReviewAction.REJECT) {
            eraseRejectedSourceEvidence(review.sourceId, now)
        }
        SmsReviewReceipt(
            command.actionId,
            command.reviewCaseId,
            resultingRevision,
            replayed = false
        )
    }

    private suspend fun eraseRejectedSourceEvidence(sourceId: String, now: Long) {
        val source = dao.getSource(sourceId)
        if (source != null && transactionDao.getAllBySource(sourceId).isEmpty()) {
            val bodyDigest = (source.tombstoneMetadataJson
                ?: source.sourceAlternateFingerprint?.takeIf { it.startsWith("{") })
                ?.takeIf { source.rawMessage.isEmpty() }
                ?.let { raw -> runCatching { JSONObject(raw).optString("body_sha256") }.getOrNull() }
                ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                ?: SmsProcessingStore.sha256(source.rawMessage)
            val tombstoneMetadata = JSONObject()
                .put("body_sha256", bodyDigest)
                .put("reason", "review_rejected")
                .put("tombstoned_at_epoch_ms", now)
                .toString()
            check(
                dao.tombstoneSource(
                    sourceId = sourceId,
                    expectedDeletionEpoch = source.deletionEpoch,
                    retentionState = SmsProcessingStore.RETENTION_TOMBSTONED_REJECTED,
                    tombstoneMetadata = tombstoneMetadata
                ) == 1
            ) { "SMS source deletion epoch changed before review reject erasure" }
        }
        dao.scrubAnalysesForSource(sourceId)
        dao.scrubSelectorAttemptsForSource(sourceId)
        dao.scrubReconstructedResultsForSource(sourceId)
        dao.scrubReviewExtensionsForSource(sourceId)
        dao.scrubReviewDraftsForSource(sourceId)
    }

    private suspend fun buildInboxItems(
        cases: List<SmsReviewCaseEntity>
    ): List<SmsReviewInboxItem> = cases.map { review ->
        val source = dao.getSource(review.sourceId)
        val operation = dao.getOperation(review.currentOperationId)
        val reconstructed = dao.getReconstructedResult(review.currentOperationId)
        val extension = dao.getReviewCaseV2Extension(review.id)
        val config = operation?.configurationJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val receiptTime = config?.optJSONObject("received_timestamp")
            ?.opt("epoch_ms")?.exactLongOrNull()
            ?: source?.sourceTimestamp
            ?: review.updatedAt
        val semantic = reconstructed?.semanticResultJson
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.optJSONObject("semantic_result")
        var direction = semantic?.optNullableString("direction")
        var amountMinorUnits = semantic?.optJSONObject("money")?.opt("minor_units")?.exactLongOrNull()
        var currency = semantic?.optJSONObject("money")?.optNullableString("currency")
        var counterparty = semantic?.optNullableString("counterparty")
        if (semantic == null && extension != null) {
            val fields = runCatching { JSONArray(extension.fieldEvidenceJson) }.getOrNull()
            if (fields != null) {
                repeat(fields.length()) { idx ->
                    val item = fields.optJSONObject(idx) ?: return@repeat
                    if (item.optString("origin") != "slm") return@repeat
                    if (item.optString("validation_state") != "valid") return@repeat
                    when (item.optString("field")) {
                        "amount" -> {
                            val v = item.optJSONObject("normalized_value")
                            if (amountMinorUnits == null) {
                                amountMinorUnits = v?.opt("minor_units")?.exactLongOrNull()
                            }
                            if (currency == null) {
                                currency = v?.optNullableString("currency")
                            }
                        }
                        "direction" -> if (direction == null) {
                            direction = item.optNullableString("normalized_value")
                        }
                        "counterparty" -> if (counterparty == null) {
                            counterparty = item.optNullableString("normalized_value")
                        }
                    }
                }
            }
        }
        SmsReviewInboxItem(
            reviewCase = review,
            sender = source?.sender.orEmpty(),
            receiptTimestampEpochMs = receiptTime,
            direction = direction,
            amountMinorUnits = amountMinorUnits,
            currency = currency,
            counterparty = counterparty
        )
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf(String::isNotBlank)

    private fun aliasKeyFor(normalizedAccountReference: String): String = when {
        normalizedAccountReference.startsWith("app:") -> normalizedAccountReference
        '@' in normalizedAccountReference -> "vpa:$normalizedAccountReference"
        else -> "suffix:$normalizedAccountReference"
    }

    private suspend fun projectReview(
        operationId: String,
        command: SmsReviewCommand,
        now: Long
    ): String {
        val operation = dao.getOperation(operationId)
            ?: throw SmsProcessingStoreException("Processing operation not found")
        val source = dao.getSource(operation.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        require(command.action == SmsReviewAction.CORRECT) {
            "Automatic-policy review requires an explicit confirmed projection"
        }
        val configuration = JSONObject(operation.configurationJson)
        check(configuration.optString("config_hash") == operation.configurationHash) {
            "Stored configuration hash changed"
        }
        val payload = JSONObject(operation.configurationJson).apply { remove("config_hash") }
        check(SmsProcessingStore.sha256(canonicalJson(payload)) == operation.configurationHash) {
            "Stored configuration payload changed"
        }
        val releaseId = configuration.getJSONObject("contract_release").optString("release_id")
        val contract = configuration.optString("contract")
        check(
            operation.contractReleaseId in SmsProcessingStore.SUPPORTED_RELEASE_IDS &&
                releaseId == operation.contractReleaseId &&
                contract == operation.contractReleaseId
        )
        check(configuration.getJSONObject("persistence_policy").optString("rollout_mode") == "automatic")
        check(configuration.optString("source_ref_hash") == SmsProcessingStore.sha256(source.id)) {
            "Stored source reference changed"
        }
        dao.getReconstructedResult(operation.id)?.semanticResultJson?.let { resultJson ->
            val result = JSONObject(resultJson)
            val duplicate = result.optJSONObject("duplicate_assessment")
            check(duplicate?.optString("status") != "already_persisted") {
                "This source event was already saved"
            }
        }
        check(
            dao.countPersistedSourceEvents(
                operation.id,
                source.id,
                operation.stableEventId
            ) == 0
        ) { "This SMS event already has a transaction" }

        val allowed = setOf("amount", "direction", "account", "counterparty", "account_id")
        require(command.corrections.all { it.field in allowed })
        val corrections = command.corrections.associateBy { it.field }
        require(corrections.size == command.corrections.size)

        val amountCorrection = requireNotNull(corrections["amount"]) {
            "A grounded amount is required"
        }
        val amountSpan = requireReviewSpan(amountCorrection, source.rawMessage)
        val amountValue = JSONObject(amountCorrection.newValueJson)
        val currency = amountValue.getString("currency").uppercase(Locale.ROOT)
        val minorUnits = amountValue.get("minor_units").exactLongOrNull()
            ?: throw IllegalArgumentException("Amount must use exact minor units")
        require(SmsReviewGrounding.minorUnits(amountSpan.text, currency) == minorUnits)

        val directionCorrection = requireNotNull(corrections["direction"]) {
            "A debit or credit direction is required"
        }
        val direction = decodeScalar(directionCorrection.newValueJson) as? String
            ?: throw IllegalArgumentException("Direction must be text")
        require(direction in setOf("debit", "credit"))
        val directionSpan = directionCorrection.evidenceJson?.let {
            requireReviewSpan(directionCorrection, source.rawMessage)
        }
        if (directionSpan == null) {
            require(
                directionCorrection.classification ==
                    SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
            ) { "Direction without source wording must be an explicit owner choice" }
        } else {
            require(SmsReviewGrounding.directionGrounded(direction, directionSpan.text))
        }

        val accountCorrection = corrections["account"]
        val selectedAccountCorrection = corrections["account_id"]
        val account = if (accountCorrection != null) {
            val accountSpan = requireReviewSpan(accountCorrection, source.rawMessage)
            val accountReference = JSONObject(accountCorrection.newValueJson).getString("reference")
            val normalizedAccountReference = SmsReviewGrounding.normalizeAccount(accountSpan.text)
                .ifBlank {
                    accountReference.trim().takeIf {
                        source.sourceChannel != "sms" &&
                            !source.sourceAppDisplayName.isNullOrBlank() &&
                            accountSpan.text.trim().removePrefix("[").removeSuffix("]").trim()
                                .equals(source.sourceAppDisplayName.trim(), ignoreCase = true)
                    } ?: ""
                }
            require(normalizedAccountReference.isNotBlank())
            resolveOrCreateAccount(
                selectedAccountCorrection = selectedAccountCorrection,
                accountReference = normalizedAccountReference,
                source = source,
                now = now
            )
        } else {
            val explicitId = selectedAccountCorrection?.let { corr ->
                require(corr.evidenceJson == null)
                require(
                    corr.classification ==
                        SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
                )
                if (corr.newValueJson == "null") null else decodeScalar(corr.newValueJson) as? String
            }
            if (explicitId != null) {
                accountDao.getById(explicitId)
                    ?: throw IllegalArgumentException("Selected account does not exist")
            } else if (source.sourceChannel != "sms" && !source.sourceAppDisplayName.isNullOrBlank()) {
                val appKey = (source.sourceAppPackage?.takeIf { it.isNotBlank() }
                    ?: source.sourceAppDisplayName!!).lowercase(Locale.ROOT)
                resolveOrCreateAccount(
                    selectedAccountCorrection = null,
                    accountReference = "app:$appKey",
                    source = source,
                    now = now
                )
            } else {
                throw IllegalArgumentException("An account reference selected from the alert is required")
            }
        }

        val counterparty = corrections["counterparty"]?.let { correction ->
            if (correction.newValueJson == "null") {
                require(correction.evidenceJson == null)
                null
            } else {
                val span = requireReviewSpan(correction, source.rawMessage)
                val value = decodeScalar(correction.newValueJson) as? String
                    ?: throw IllegalArgumentException("Counterparty must be text")
                val normalized = SmsReviewGrounding.normalizeText(span.text)
                require(normalized.isNotBlank())
                require(normalized == SmsReviewGrounding.normalizeText(value))
                normalized
            }
        }
        val receipt = configuration.getJSONObject("received_timestamp")
        check(receipt.optBoolean("read_only"))
        val occurredAt = receipt.get("epoch_ms").exactLongOrNull()
            ?: throw IllegalStateException("Stored receipt time is invalid")
        val receiptProvenance = receipt.getString("provenance")
        val scale = CurrencyScaleRegistry.scale(currency)
            ?: throw IllegalArgumentException("Unsupported transaction currency")
        require(minorUnits > 0)

        val transactionId = UUID.nameUUIDFromBytes(
            "${source.id}|${operation.stableEventId}".toByteArray(Charsets.UTF_8)
        ).toString()
        val revisionId = UUID.randomUUID().toString()
        val merchant = counterparty ?: "Unspecified counterparty"
        val transaction = TransactionEntity(
            id = transactionId,
            amount = BigDecimal.valueOf(minorUnits).movePointLeft(scale).toDouble(),
            merchant = merchant,
            date = occurredAt,
            type = direction,
            accountId = account.id,
            rawMessage = source.rawMessage,
            sender = source.sender,
            isEdited = true,
            createdAt = now,
            updatedAt = now,
            slmModelName = configuration.getJSONObject("extractor")
                .optString("model_identifier", "direct-sms-extractor"),
            sourceConnector = source.sourceConnector,
            sourceProviderMessageId = source.sourceProviderMessageId,
            sourceMessageId = source.sourceMessageId,
            sourceFingerprint = source.sourceFingerprint,
            sourceAlternateFingerprint = source.sourceAlternateFingerprint,
            sourceId = source.id,
            sourceEventId = operation.stableEventId,
            exactMinorUnits = minorUnits,
            currencyCode = currency,
            currencyScale = scale,
            currencyProvenance = "review_source_span",
            timestampProvenance = "${receiptProvenance}_read_only",
            currentRevisionId = revisionId,
            projectionState = "current",
            legacyPrecisionStatus = "exact_minor_units"
        )
        check(transactionDao.insert(transaction) != -1L) { "Transaction projection conflict" }
        revisionDao.insertRevision(
            TransactionRevisionEntity(
                id = revisionId,
                transactionId = transactionId,
                sourceId = source.id,
                stableEventId = operation.stableEventId,
                revision = 0,
                previousRevisionId = null,
                operationId = operation.id,
                feedbackActionId = command.actionId,
                exactMinorUnits = minorUnits,
                currencyCode = currency,
                currencyScale = scale,
                direction = direction,
                merchant = merchant,
                accountId = account.id,
                occurredAt = occurredAt,
                provenance = "user_confirmed_automatic_review",
                isCurrentProjection = true,
                createdAt = now
            )
        )
        database.transactionLinkedSourceDao().insertIgnore(
            TransactionLinkedSourceEntity(
                id = UUID.randomUUID().toString(),
                transactionId = transactionId,
                sourceId = source.id,
                operationId = operation.id,
                stableEventId = operation.stableEventId,
                sourceChannel = source.sourceChannel,
                sourceConnector = source.sourceConnector,
                sourceMessageId = source.sourceMessageId,
                sourceProviderMessageId = source.sourceProviderMessageId,
                sourceFingerprint = source.sourceFingerprint,
                sourceAlternateFingerprint = source.sourceAlternateFingerprint,
                sourceAppPackage = source.sourceAppPackage,
                sourceAppDisplayName = source.sourceAppDisplayName,
                sourceTitle = source.sourceTitle,
                sender = source.sender,
                rawMessage = source.rawMessage,
                occurredAt = occurredAt,
                linkedAt = now,
                linkReason = "primary"
            )
        )
        return revisionId
    }

    /**
     * 1-tap Signal 4b resolution (`Same Transaction (Merge)`): attaches this
     * review case's source evidence to [targetTransactionId] without creating a
     * duplicate ledger row, upgrading a generic `payment_app` account if the
     * review case carries a higher-precedence bank/card account and the target
     * transaction has not been manually edited.
     */
    suspend fun mergeReviewCaseIntoTransaction(
        reviewCaseId: String,
        targetTransactionId: String,
        actionId: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis()
    ): SmsReviewReceipt = database.withTransaction {
        require(UUID.fromString(actionId).toString() == actionId.lowercase())
        dao.getFeedbackByAction(actionId)?.let { event ->
            check(event.reviewCaseId == reviewCaseId) {
                "Feedback action belongs to another review"
            }
            return@withTransaction SmsReviewReceipt(
                event.actionId,
                requireNotNull(event.reviewCaseId),
                event.resultingReviewRevision,
                replayed = true
            )
        }
        val review = dao.getReviewCase(reviewCaseId)
            ?: throw SmsProcessingStoreException("Review case not found")
        val source = dao.getSource(review.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        val operation = dao.getOperation(review.currentOperationId)
            ?: throw SmsProcessingStoreException("Processing operation not found")
        val targetTx = transactionDao.getById(targetTransactionId)
            ?: throw SmsProcessingStoreException("Target transaction not found")

        val linkedDao = database.transactionLinkedSourceDao()
        if (linkedDao.getForTransaction(targetTx.id).isEmpty()) {
            val primarySourceId = targetTx.sourceId ?: "primary_${targetTx.id}"
            val primaryAdmitted = targetTx.sourceId?.let { dao.getSource(it) }
            val primaryOpId = revisionDao.getCurrent(targetTx.id)?.operationId
            linkedDao.insertIgnore(
                TransactionLinkedSourceEntity(
                    id = UUID.randomUUID().toString(),
                    transactionId = targetTx.id,
                    sourceId = primarySourceId,
                    operationId = primaryOpId,
                    stableEventId = targetTx.sourceEventId ?: targetTx.id,
                    sourceChannel = primaryAdmitted?.sourceChannel ?: "sms",
                    sourceConnector = targetTx.sourceConnector,
                    sourceMessageId = targetTx.sourceMessageId,
                    sourceProviderMessageId = targetTx.sourceProviderMessageId,
                    sourceFingerprint = targetTx.sourceFingerprint,
                    sourceAlternateFingerprint = targetTx.sourceAlternateFingerprint,
                    sourceAppPackage = primaryAdmitted?.sourceAppPackage,
                    sourceAppDisplayName = primaryAdmitted?.sourceAppDisplayName,
                    sourceTitle = primaryAdmitted?.sourceTitle,
                    sender = targetTx.sender,
                    rawMessage = targetTx.rawMessage,
                    occurredAt = targetTx.date,
                    linkedAt = targetTx.createdAt,
                    linkReason = "primary"
                )
            )
        }

        val config = runCatching { JSONObject(operation.configurationJson) }.getOrNull()
        val occurredAt = config?.optJSONObject("received_timestamp")?.opt("epoch_ms")?.exactLongOrNull()
            ?: source.sourceTimestamp ?: source.admittedAt

        linkedDao.insertIgnore(
            TransactionLinkedSourceEntity(
                id = UUID.randomUUID().toString(),
                transactionId = targetTx.id,
                sourceId = source.id,
                operationId = operation.id,
                stableEventId = operation.stableEventId,
                sourceChannel = source.sourceChannel,
                sourceConnector = source.sourceConnector,
                sourceMessageId = source.sourceMessageId,
                sourceProviderMessageId = source.sourceProviderMessageId,
                sourceFingerprint = source.sourceFingerprint,
                sourceAlternateFingerprint = source.sourceAlternateFingerprint,
                sourceAppPackage = source.sourceAppPackage,
                sourceAppDisplayName = source.sourceAppDisplayName,
                sourceTitle = source.sourceTitle,
                sender = source.sender,
                rawMessage = source.rawMessage,
                occurredAt = occurredAt,
                linkedAt = now,
                linkReason = "user_merged"
            )
        )

        // Upgrade generic payment_app account if target is unedited and proposal has a specific account
        val proposal = SmsReviewGrounding.proposal(
            dao.getReconstructedResult(operation.id)?.semanticResultJson,
            source.rawMessage
        )
        if (!targetTx.isEdited && proposal?.resolvedAccountId != null) {
            val targetAcc = accountDao.getById(targetTx.accountId)
            val incomingAcc = accountDao.getById(proposal.resolvedAccountId)
            if (targetAcc != null && incomingAcc != null &&
                GroundedAccountResolver.accountKindRank(incomingAcc.accountKind) >
                GroundedAccountResolver.accountKindRank(targetAcc.accountKind)
            ) {
                val history = revisionDao.getHistory(targetTx.id)
                val currentRev = history.singleOrNull { it.isCurrentProjection }
                val nextRevNum = (history.maxOfOrNull { it.revision } ?: -1) + 1
                val newRevId = UUID.randomUUID().toString()
                revisionDao.clearCurrentProjection(targetTx.id)
                revisionDao.insertRevision(
                    TransactionRevisionEntity(
                        id = newRevId,
                        transactionId = targetTx.id,
                        sourceId = source.id,
                        stableEventId = operation.stableEventId,
                        revision = nextRevNum,
                        previousRevisionId = currentRev?.id ?: targetTx.currentRevisionId,
                        operationId = operation.id,
                        feedbackActionId = actionId,
                        exactMinorUnits = targetTx.exactMinorUnits,
                        currencyCode = targetTx.currencyCode,
                        currencyScale = targetTx.currencyScale,
                        direction = targetTx.type,
                        merchant = targetTx.merchant,
                        accountId = incomingAcc.id,
                        occurredAt = targetTx.date,
                        provenance = "user_merged_account_upgrade",
                        isCurrentProjection = true,
                        createdAt = now
                    )
                )
                transactionDao.update(
                    targetTx.copy(
                        accountId = incomingAcc.id,
                        currentRevisionId = newRevId,
                        updatedAt = now
                    )
                )
            }
        }

        val resultingRevision = review.revision + 1
        val previousHash = dao.getLatestFeedback(reviewCaseId)?.eventHash
        val correctionsJson = "[{\"field\":\"merged_into_transaction_id\",\"new_value\":${JSONObject.quote(targetTx.id)}}]"
        val eventHash = SmsProcessingStore.sha256(
            "{\"action\":\"confirm\",\"action_id\":${JSONObject.quote(actionId)},\"review_case_id\":${JSONObject.quote(reviewCaseId)},\"target_transaction_id\":${JSONObject.quote(targetTx.id)}}"
        )
        val event = SmsUserFeedbackEventEntity(
            actionId = actionId,
            reviewCaseId = reviewCaseId,
            operationId = operation.id,
            transactionId = targetTx.id,
            transactionRevisionId = targetTx.currentRevisionId,
            expectedReviewRevision = review.revision,
            resultingReviewRevision = resultingRevision,
            action = SmsReviewAction.CONFIRM.wireValue,
            actorClass = "user",
            actorIdHash = SmsProcessingStore.sha256("local-owner"),
            correctionsJson = correctionsJson,
            retryConfiguration = null,
            canonicalLabelId = null,
            canonicalLabelRevision = null,
            previousEventHash = previousHash,
            eventHash = eventHash,
            createdAt = now
        )
        check(dao.insertFeedbackAndAdvanceReview(event, "confirmed", null, now))
        SmsReviewReceipt(
            actionId = actionId,
            reviewCaseId = reviewCaseId,
            resultingRevision = resultingRevision,
            replayed = false
        )
    }

    /** Resolves the SMS-selected account or creates and confirms one in this transaction. */
    private suspend fun resolveOrCreateAccount(
        selectedAccountCorrection: SmsFieldCorrection?,
        accountReference: String,
        source: AdmittedSmsSourceEntity,
        now: Long
    ): AccountEntity {
        val normalizedAlias = aliasKeyFor(accountReference)
        val aliasHash = SmsProcessingStore.sha256(normalizedAlias)
        val selectedAccountId = selectedAccountCorrection?.let { correction ->
            require(correction.evidenceJson == null)
            require(
                correction.classification ==
                    SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
            ) { "Account selection must be an explicit owner choice" }
            if (correction.newValueJson == "null") {
                null
            } else {
                decodeScalar(correction.newValueJson) as? String
                    ?: throw IllegalArgumentException("Selected account must be text")
            }
        }
        selectedAccountId?.let { accountId ->
            val chosen = accountDao.getById(accountId)
                ?: throw IllegalArgumentException("Selected account does not exist")
            if (!revisionDao.hasConfirmedAlias(
                    chosen.id,
                    aliasHash,
                    GroundedAccountResolver.MATCHING_SCOPE
                )
            ) {
                revisionDao.insertAccountAlias(
                    AccountAliasEntity(
                        id = UUID.randomUUID().toString(),
                        accountId = chosen.id,
                        normalizedAliasHash = aliasHash,
                        aliasKind = if ('@' in accountReference) "vpa" else "suffix",
                        matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                        confirmedByUser = true,
                        createdAt = now
                    )
                )
            }
            return chosen
        }

        val aliasMatches = revisionDao.findConfirmedAliases(
            aliasHash,
            GroundedAccountResolver.MATCHING_SCOPE
        ).mapNotNull { accountDao.getById(it.accountId) }.distinctBy { it.id }
        check(aliasMatches.size <= 1) { "Account reference is ambiguous" }
        aliasMatches.singleOrNull()?.let { return it }

        // Accounts created before aliases existed can still be safely reused when
        // the selected SMS reference matches exactly and only one account does.
        val nameMatches = accountDao.getAllOnce().filter {
            SmsReviewGrounding.normalizeAccount(it.name) == accountReference
        }
        check(nameMatches.size <= 1) { "Account reference is ambiguous" }
        nameMatches.singleOrNull()?.let { existing ->
            revisionDao.insertAccountAlias(
                AccountAliasEntity(
                    id = UUID.randomUUID().toString(),
                    accountId = existing.id,
                    normalizedAliasHash = aliasHash,
                    aliasKind = if ('@' in accountReference) "vpa" else "suffix",
                    matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                    confirmedByUser = true,
                    createdAt = now
                )
            )
            return existing
        }

        val display = when {
            accountReference.startsWith("app:") -> source.sourceAppDisplayName?.takeIf { it.isNotBlank() }
                ?: accountReference.removePrefix("app:")
            '@' in accountReference -> "UPI · $accountReference"
            else -> "Account ••${accountReference.takeLast(4)}"
        }
        val kind = when {
            accountReference.startsWith("app:") -> GroundedAccountResolver.ACCOUNT_KIND_PAYMENT_APP
            '@' in accountReference -> GroundedAccountResolver.ACCOUNT_KIND_VPA
            else -> GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT
        }
        val created = AccountEntity(
            id = UUID.randomUUID().toString(),
            name = display,
            bank = source.sourceAppDisplayName?.takeIf { it.isNotBlank() }
                ?: source.sender.ifBlank { "Unknown Account" },
            type = "sms-review",
            createdAt = now,
            updatedAt = now,
            accountKind = kind
        )
        accountDao.insert(created)
        revisionDao.insertAccountAlias(
            AccountAliasEntity(
                id = UUID.randomUUID().toString(),
                accountId = created.id,
                normalizedAliasHash = aliasHash,
                aliasKind = if ('@' in accountReference) "vpa" else "suffix",
                matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                confirmedByUser = true,
                createdAt = now
            )
        )
        return created
    }
    private fun requireReviewSpan(
        correction: SmsFieldCorrection,
        source: String
    ): SmsReviewSourceSpan {
        val evidence = JSONObject(requireNotNull(correction.evidenceJson))
        val span = SmsReviewGrounding.span(
            source,
            evidence.getInt("start_scalar"),
            evidence.getInt("end_scalar")
        )
        require(span.text == evidence.getString("text"))
        return span
    }

    private fun Any.exactLongOrNull(): Long? = when (this) {
        is Long -> this
        is Int -> toLong()
        else -> null
    }

    private fun decodeScalar(json: String): Any {
        val value = JSONTokener(json).nextValue()
        require(value !is JSONObject && value !is org.json.JSONArray && value != JSONObject.NULL)
        return value
    }

    private fun canonicalJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(
            prefix = "{", postfix = "}", separator = ","
        ) { key -> "${JSONObject.quote(key)}:${canonicalJson(value.get(key))}" }
        is org.json.JSONArray -> (0 until value.length()).joinToString(
            prefix = "[", postfix = "]", separator = ","
        ) { canonicalJson(value.get(it)) }
        is String -> JSONObject.quote(value)
        is Boolean, is Int, is Long -> value.toString()
        else -> error("Unsupported canonical JSON value")
    }

    private fun validate(command: SmsReviewCommand) {
        require(command.expectedRevision >= 0)
        require(command.corrections.map { it.field }.distinct().size == command.corrections.size) {
            "Duplicate correction fields are not permitted"
        }
        when (command.action) {
            SmsReviewAction.CORRECT -> {
                require(command.corrections.isNotEmpty())
                require(command.retryConfiguration == null)
            }
            SmsReviewAction.SAVE_DRAFT -> require(command.retryConfiguration == null)
            SmsReviewAction.RETRY -> {
                require(command.corrections.isEmpty())
                require(command.retryConfiguration in setOf("original", "current"))
            }
            SmsReviewAction.CONFIRM,
            SmsReviewAction.REJECT -> {
                require(command.corrections.isEmpty())
                require(command.retryConfiguration == null)
            }
        }
    }

    private fun correctionsJson(corrections: List<SmsFieldCorrection>): String =
        corrections.joinToString(prefix = "[", postfix = "]", separator = ",") { correction ->
            "{" +
                "\"candidate_id\":${correction.candidateId?.let(JSONObject::quote) ?: "null"}," +
                "\"classification\":${JSONObject.quote(correction.classification.wireValue)}," +
                "\"evidence\":${correction.evidenceJson ?: "null"}," +
                "\"field\":${JSONObject.quote(correction.field)}," +
                "\"new_value\":${correction.newValueJson}," +
                "\"previous_revision_id\":" +
                "${correction.previousRevisionId?.let(JSONObject::quote) ?: "null"}}"
        }

    private fun canonicalFeedback(
        command: SmsReviewCommand,
        operationId: String,
        resultingRevision: Long,
        correctionsJson: String,
        previousHash: String?
    ): String = "{" +
        "\"action\":${JSONObject.quote(command.action.wireValue)}," +
        "\"action_id\":${JSONObject.quote(command.actionId)}," +
        "\"corrections\":$correctionsJson," +
        "\"expected_revision\":${command.expectedRevision}," +
        "\"operation_id\":${JSONObject.quote(operationId)}," +
        "\"previous_event_hash\":${previousHash?.let(JSONObject::quote) ?: "null"}," +
        "\"resulting_revision\":$resultingRevision," +
        "\"retry_configuration\":" +
        "${command.retryConfiguration?.let(JSONObject::quote) ?: "null"}," +
        "\"review_case_id\":${JSONObject.quote(command.reviewCaseId)}}"

    companion object {
        const val DUPLICATE_WINDOW_MS = SmsProcessingStore.DUPLICATE_WINDOW_MS
    }
}
