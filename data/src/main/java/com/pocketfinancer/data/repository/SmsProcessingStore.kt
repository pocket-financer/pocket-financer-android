package com.pocketfinancer.data.repository

import androidx.room.withTransaction
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.dao.SmsProcessingDao
import com.pocketfinancer.data.db.entity.AdmittedSmsSourceEntity
import com.pocketfinancer.data.db.entity.SmsPersistenceDecisionEntity
import com.pocketfinancer.data.db.entity.SmsProcessingAnalysisEntity
import com.pocketfinancer.data.db.entity.SmsProcessingOperationEntity
import com.pocketfinancer.data.db.entity.SmsProcessingTraceEventEntity
import com.pocketfinancer.data.db.entity.SmsReconstructedResultEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.db.entity.SmsReviewCaseV2ExtensionEntity
import com.pocketfinancer.data.db.entity.SmsSelectorAttemptEntity
import com.pocketfinancer.data.db.entity.TransactionEntity
import com.pocketfinancer.data.db.entity.TransactionLinkedSourceEntity
import com.pocketfinancer.data.db.entity.TransactionRevisionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SmsOperationClaim(
    val operationId: String,
    val ownerToken: String,
    val ownerGeneration: Long,
    val expiresAt: Long
)

data class SmsTraceReceipt(
    val eventId: String,
    val sequence: Long,
    val eventHash: String
)

data class SmsStopReceipt(
    val operationId: String,
    val reviewCaseId: String?,
    val state: String,
    val committed: Boolean
)

data class SmsSourceEvidence(
    val sourceId: String,
    val admissionReceiptId: String,
    val sender: String,
    val body: String,
    val sourceFingerprint: String,
    val sourceTimestamp: Long?,
    val admittedAt: Long,
    val deletionEpoch: Long,
    val sourceChannel: String = "sms",
    val sourceConnector: String = "android_sms",
    val sourceAppPackage: String? = null,
    val sourceAppDisplayName: String? = null
)

data class SmsReviewRetryContext(
    val reviewCaseId: String,
    val source: AdmittedSmsSourceEntity,
    val operation: SmsProcessingOperationEntity
)

data class SmsDuplicateMatchCounts(
    val persistedSourceEvents: Int,
    val matchingSourceEvents: Int,
    val matchingTransactionFingerprints: Int,
    val windowDuplicateMatches: Int = 0
)

data class SmsReviewV2Evidence(
    val furthestStage: String,
    val analyzerSuggestionsJson: String,
    val fieldEvidenceJson: String
)

data class SmsAutomaticTransactionInput(
    val amountMinorUnits: Long,
    val currency: String,
    val direction: String,
    val counterparty: String?,
    val accountId: String,
    val occurredAtEpochMs: Long,
    val timestampProvenance: String,
    val modelIdentifier: String,
    val processingResultJson: String,
    val transactionFingerprint: String,
    val checksJson: String,
    val accountResolutionJson: String,
    val primaryCurrency: String? = null
)

data class SmsAutomaticPersistenceReceipt(
    val transactionId: String,
    val revisionId: String
)

open class SmsAutomaticPersistenceConflict(message: String) : IllegalStateException(message)

class SmsAutomaticDuplicateWindowConflict(message: String) : SmsAutomaticPersistenceConflict(message)

class SmsProcessingStoreException(message: String) : IllegalStateException(message)

class SmsAdmissionBusyException : IllegalStateException("This source already has active processing")

sealed interface SmsProcessingAdmission {
    data class Claimed(
        val source: AdmittedSmsSourceEntity,
        val operation: SmsProcessingOperationEntity,
        val claim: SmsOperationClaim
    ) : SmsProcessingAdmission

    data class Existing(
        val operation: SmsProcessingOperationEntity,
        val reviewCaseId: String?,
        val reviewState: String? = null
    ) : SmsProcessingAdmission

    data class Saved(val transactionIds: List<String>) : SmsProcessingAdmission
    data class Busy(val operationId: String) : SmsProcessingAdmission
    data object Conflict : SmsProcessingAdmission
    data object AwaitingConfiguration : SmsProcessingAdmission
}

@Singleton
class SmsProcessingStore @Inject constructor(
    private val database: AppDatabase,
    private val dao: SmsProcessingDao
) {
    suspend fun admitSource(source: AdmittedSmsSourceEntity): Boolean {
        require(source.id.isNotBlank())
        require(source.rawMessage.toByteArray(Charsets.UTF_8).size <= 16_384)
        require(source.sender.toByteArray(Charsets.UTF_8).size <= 512)
        val inserted = dao.insertSource(source) != -1L
        val stored = dao.getSource(source.id)
            ?: throw SmsProcessingStoreException("Admitted SMS source disappeared")
        check(
            stored.sourceConnector == source.sourceConnector &&
                stored.sourceMessageId == source.sourceMessageId &&
                sameSourceEvidence(stored, source)
        ) { "Admitted SMS source identity conflict" }
        return inserted
    }

    /**
     * Lookup, immutable evidence check, snapshot creation and first claim share
     * one Room transaction. The callback runs only for a genuinely new source
     * operation; it must not run inference or acquire a runtime lease.
     */
    suspend fun admitForProcessing(
        source: AdmittedSmsSourceEntity,
        createOperation: suspend (AdmittedSmsSourceEntity) -> String?
    ): SmsProcessingAdmission = database.withTransaction {
        val (storedSource, earlyResult) = checkOrAdmitSourceLocked(source)
        if (earlyResult != null) return@withTransaction earlyResult
        val admitted = checkNotNull(storedSource)
        val operationId = createOperation(admitted)
            ?: return@withTransaction SmsProcessingAdmission.AwaitingConfiguration
        val operation = dao.getOperation(operationId) ?: error("Processing snapshot was not persisted")
        check(operation.sourceId == admitted.id && operation.parentOperationId == null)
        val claim = claim(operationId, System.currentTimeMillis())
        SmsProcessingAdmission.Claimed(admitted, operation, claim)
    }

    /**
     * Admits the source in a short Room transaction, executes [prepareOutsideTransaction]
     * without holding a SQLite write lock (for model SHA-256 / asset verification),
     * then re-validates source state and creates/claims the operation atomically.
     */
    suspend fun <T> admitForProcessingPrepared(
        source: AdmittedSmsSourceEntity,
        prepareOutsideTransaction: suspend (AdmittedSmsSourceEntity) -> T?,
        createOperation: suspend (AdmittedSmsSourceEntity, T) -> String
    ): SmsProcessingAdmission {
        val (storedSource, earlyResult) = database.withTransaction {
            checkOrAdmitSourceLocked(source)
        }
        if (earlyResult != null) return earlyResult
        val admitted = checkNotNull(storedSource)
        val prepared = prepareOutsideTransaction(admitted)
            ?: return SmsProcessingAdmission.AwaitingConfiguration
        return database.withTransaction {
            val (recheckedSource, concurrentOutcome) = checkOrAdmitSourceLocked(source)
            if (concurrentOutcome != null) return@withTransaction concurrentOutcome
            val ownedSource = checkNotNull(recheckedSource)
            val operationId = createOperation(ownedSource, prepared)
            val operation = dao.getOperation(operationId) ?: error("Processing snapshot was not persisted")
            check(operation.sourceId == ownedSource.id && operation.parentOperationId == null)
            val claim = claim(operationId, System.currentTimeMillis())
            SmsProcessingAdmission.Claimed(ownedSource, operation, claim)
        }
    }

    private suspend fun checkOrAdmitSourceLocked(
        source: AdmittedSmsSourceEntity
    ): Pair<AdmittedSmsSourceEntity?, SmsProcessingAdmission?> {
        val existingSource = findMatchingAdmittedSource(source)
        if (existingSource != null && !sameSourceEvidence(existingSource, source)) {
            return null to SmsProcessingAdmission.Conflict
        }
        val activeOperation = existingSource?.let { dao.getUnsettledOperationForSource(it.id) }
        val saved = if (activeOperation == null) {
            dao.getTransactionsForSourceIdentity(source.sourceConnector, source.sourceMessageId)
        } else emptyList()
        // A rejected legacy-ledger delivery must not establish source evidence.
        if (saved.any { !sameLedgerSourceEvidence(it, source) }) {
            return null to SmsProcessingAdmission.Conflict
        }
        val storedSource = existingSource ?: run {
            admitSource(source)
            dao.getSource(source.id) ?: error("Admitted SMS source disappeared")
        }
        if (saved.isNotEmpty()) {
            return null to SmsProcessingAdmission.Saved(saved.map { it.id })
        }
        val existingOperation = activeOperation ?: dao.getLatestOperationForSource(storedSource.id)
        if (existingOperation != null) {
            val now = System.currentTimeMillis()
            if (existingOperation.settledAt == null && existingOperation.state != "interrupted") {
                if (existingOperation.ownerToken != null &&
                    (existingOperation.claimExpiresAt ?: Long.MIN_VALUE) > now
                ) {
                    return null to SmsProcessingAdmission.Busy(existingOperation.id)
                }
                // Old ready snapshots are not executable here. Recover visibly
                // instead of silently capturing today's settings on replay.
                retainUnownedForReview(existingOperation.id, "operation_interrupted", now)
            }
            val review = dao.getReviewCaseForOperation(existingOperation.id)
            return null to SmsProcessingAdmission.Existing(
                dao.getOperation(existingOperation.id) ?: error("Processing operation disappeared"),
                review?.id,
                review?.state
            )
        }
        return storedSource to null
    }

    private suspend fun findMatchingAdmittedSource(
        source: AdmittedSmsSourceEntity
    ): AdmittedSmsSourceEntity? {
        dao.getSourceByIdentity(source.sourceConnector, source.sourceMessageId)?.let { return it }
        if (source.sourceProviderMessageId != null) {
            return dao.findSourceByIdentityOrFingerprint(
                connector = source.sourceConnector,
                messageId = source.sourceMessageId,
                providerMessageId = source.sourceProviderMessageId,
                fingerprint = source.sourceFingerprint,
                alternateFingerprint = source.sourceAlternateFingerprint
            )?.takeIf { it.sourceProviderMessageId == null }
        }
        return null
    }

    /**
     * Read-only discovery at the same source boundary as [admitForProcessing].
     * An uncertain/conflicting match must reach normal admission, never be
     * suppressed or promote a content fingerprint into connector identity.
     */
    suspend fun verifiedSavedSourceTransactionIds(
        source: AdmittedSmsSourceEntity
    ): List<String> = database.withTransaction {
        if (source.sourceProviderMessageId == null) return@withTransaction emptyList()
        val stored = dao.getSourceByIdentity(source.sourceConnector, source.sourceMessageId)
        if (stored != null && (!sameSourceEvidence(stored, source) ||
                dao.getUnsettledOperationForSource(stored.id) != null)
        ) return@withTransaction emptyList()
        val saved = dao.getTransactionsForSourceIdentity(source.sourceConnector, source.sourceMessageId)
        if (saved.any { !sameLedgerSourceEvidence(it, source) }) return@withTransaction emptyList()
        saved.map { it.id }
    }

    /**
     * Read-only discovery disposition checking saved transactions, verified
     * body-free tombstones (including broadcast->provider tombstones), and open
     * review cases so historical scans do not re-queue rejected or open items.
     */
    suspend fun discoverySourceDisposition(
        source: AdmittedSmsSourceEntity
    ): String = database.withTransaction {
        if (source.sourceProviderMessageId == null) return@withTransaction DISPOSITION_PROCESS
        val stored = findMatchingAdmittedSource(source)
        if (stored != null && !sameSourceEvidence(stored, source)) {
            return@withTransaction DISPOSITION_PROCESS
        }
        val saved = dao.getTransactionsForSourceIdentity(source.sourceConnector, source.sourceMessageId)
            .ifEmpty {
                database.transactionDao().findBySource(
                    connector = source.sourceConnector,
                    messageId = source.sourceMessageId,
                    providerMessageId = source.sourceProviderMessageId,
                    fingerprint = source.sourceFingerprint,
                    alternateFingerprint = source.sourceAlternateFingerprint
                )?.let(::listOf).orEmpty()
            }
        if (saved.isNotEmpty()) {
            if (saved.any { !sameLedgerSourceEvidence(it, source) }) {
                return@withTransaction DISPOSITION_PROCESS
            }
            if (stored != null && dao.getUnsettledOperationForSource(stored.id) != null) {
                return@withTransaction DISPOSITION_PROCESS
            }
            return@withTransaction DISPOSITION_ALREADY_SAVED
        }
        val linkedMatch = database.transactionLinkedSourceDao().findBySourceIdentity(
            connector = source.sourceConnector,
            messageId = source.sourceMessageId,
            providerMessageId = source.sourceProviderMessageId,
            fingerprint = source.sourceFingerprint,
            alternateFingerprint = source.sourceAlternateFingerprint
        )
        if (linkedMatch != null) {
            return@withTransaction DISPOSITION_ALREADY_SAVED
        }
        if (stored == null) return@withTransaction DISPOSITION_PROCESS
        if (stored.retentionState in TOMBSTONE_RETENTION_STATES) {
            return@withTransaction DISPOSITION_TOMBSTONED
        }
        val latestOp = dao.getLatestOperationForSource(stored.id) ?: return@withTransaction DISPOSITION_PROCESS
        if (latestOp.state == "discarded") return@withTransaction DISPOSITION_TOMBSTONED
        val reviewState = dao.getReviewCaseForOperation(latestOp.id)?.state
        if (reviewState in setOf("open", "draft", "waiting_retry")) {
            return@withTransaction DISPOSITION_OPEN_REVIEW
        }
        if (reviewState == "rejected") {
            return@withTransaction DISPOSITION_TOMBSTONED
        }
        DISPOSITION_PROCESS
    }

    private fun sameSourceEvidence(
        stored: AdmittedSmsSourceEntity,
        incoming: AdmittedSmsSourceEntity
    ): Boolean {
        val bodyAndSenderMatch = stored.retentionState in TOMBSTONE_RETENTION_STATES ||
            (stored.rawMessage == incoming.rawMessage && stored.sender == incoming.sender)
        if (!bodyAndSenderMatch || stored.messageType != incoming.messageType) {
            return false
        }
        if (stored.sourceProviderMessageId == incoming.sourceProviderMessageId) {
            return stored.sourceFingerprint == incoming.sourceFingerprint &&
                stored.sourceTimestamp == incoming.sourceTimestamp
        }
        // Broadcast (providerless) -> ContentProvider convergence matches via fingerprint/alternate.
        return stored.sourceProviderMessageId == null &&
            incoming.sourceProviderMessageId != null &&
            sameFingerprintEvidence(stored, incoming)
    }

    private fun sameFingerprintEvidence(
        stored: AdmittedSmsSourceEntity,
        incoming: AdmittedSmsSourceEntity
    ): Boolean = stored.sourceFingerprint == incoming.sourceFingerprint ||
        stored.sourceFingerprint == incoming.sourceAlternateFingerprint ||
        (stored.sourceAlternateFingerprint != null &&
            (stored.sourceAlternateFingerprint == incoming.sourceFingerprint ||
                stored.sourceAlternateFingerprint == incoming.sourceAlternateFingerprint))

    private fun sameLedgerSourceEvidence(
        stored: TransactionEntity,
        incoming: AdmittedSmsSourceEntity
    ): Boolean = stored.rawMessage == incoming.rawMessage && stored.sender == incoming.sender &&
        // Fingerprints retain source time/type even when the owner edits date.
        // The alternate is the existing sent/received timestamp compatibility alias.
        (stored.sourceFingerprint == incoming.sourceFingerprint ||
            stored.sourceFingerprint == incoming.sourceAlternateFingerprint ||
            (stored.sourceAlternateFingerprint != null &&
                (stored.sourceAlternateFingerprint == incoming.sourceFingerprint ||
                    stored.sourceAlternateFingerprint == incoming.sourceAlternateFingerprint)))

    suspend fun sourceEvidence(sourceId: String): SmsSourceEvidence {
        val source = dao.getSource(sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        return SmsSourceEvidence(
            source.id,
            source.admissionReceiptId,
            source.sender,
            source.rawMessage,
            source.sourceFingerprint,
            source.sourceTimestamp,
            source.admittedAt,
            source.deletionEpoch,
            source.sourceChannel,
            source.sourceConnector,
            source.sourceAppPackage,
            source.sourceAppDisplayName
        )
    }

    suspend fun settledReceipt(operationId: String): Pair<String, String?>? {
        val operation = dao.getOperation(operationId) ?: return null
        return operation.settledAt?.let { operation.state to operation.settlementReceiptJson }
    }

    suspend fun reviewCaseIdForOperation(operationId: String): String? =
        dao.getReviewCaseForOperation(operationId)?.id

    suspend fun reviewV2Extension(reviewCaseId: String): SmsReviewCaseV2ExtensionEntity? =
        dao.getReviewCaseV2Extension(reviewCaseId)

    suspend fun retryContext(reviewCaseId: String): SmsReviewRetryContext = database.withTransaction {
        val review = dao.getReviewCase(reviewCaseId)
            ?: throw SmsProcessingStoreException("Review case not found")
        val source = dao.getSource(review.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        val operation = dao.getOperation(review.currentOperationId)
            ?: throw SmsProcessingStoreException("Processing operation not found")
        if (dao.getUnsettledOperationForSource(source.id) != null) throw SmsAdmissionBusyException()
        SmsReviewRetryContext(review.id, source, operation)
    }

    /**
     * Converts abandoned operation snapshots into visible review cases. The
     * generation-aware fence cannot steal a refreshed or newly claimed owner.
     */
    suspend fun recoverExpiredOperations(now: Long = System.currentTimeMillis()): Int =
        database.withTransaction {
            val staleBefore = now - CLAIM_LEASE_MS
            dao.getRecoverableOperations(staleBefore, now).count { operation ->
                if (
                    dao.fenceRecoverable(
                        operation.id,
                        operation.ownerGeneration,
                        staleBefore,
                        now
                    ) != 1
                ) {
                    false
                } else {
                    retainInterruptedOperation(
                        operation,
                        "operation_interrupted",
                        now
                    )
                    true
                }
            }
        }

    suspend fun createOperation(operation: SmsProcessingOperationEntity) {
        require(UUID.fromString(operation.id).toString() == operation.id.lowercase())
        require(UUID.fromString(operation.stableEventId).toString() == operation.stableEventId.lowercase())
        require(operation.configurationHash.matches(SHA256_REGEX))
        database.withTransaction {
            check(dao.getSource(operation.sourceId) != null) { "Admitted SMS source is missing" }
            dao.getOperation(operation.id)?.let { existing ->
                check(
                    existing.sourceId == operation.sourceId &&
                        existing.configurationHash == operation.configurationHash
                ) { "Operation identity was reused with different immutable input" }
                return@withTransaction
            }
            if (operation.trigger == "retry") {
                val parent = operation.parentOperationId?.let { dao.getOperation(it) }
                    ?: error("An extraction retry requires its preserved parent")
                check(parent.sourceId == operation.sourceId && parent.stableEventId == operation.stableEventId)
                if (dao.getUnsettledOperationForSource(operation.sourceId) != null) {
                    throw SmsAdmissionBusyException()
                }
                if (dao.getLatestOperationForSource(operation.sourceId)?.id != parent.id) {
                    throw SmsProcessingStoreException("The source outcome changed before extraction retry")
                }
            }
            dao.insertOperation(operation)
        }
    }

    suspend fun createRetryOperationAndClaim(operation: SmsProcessingOperationEntity): SmsOperationClaim =
        database.withTransaction {
            require(operation.trigger == "retry")
            createOperation(operation)
            claim(operation.id, System.currentTimeMillis())
        }

    suspend fun claim(operationId: String, now: Long): SmsOperationClaim {
        val ownerToken = UUID.randomUUID().toString()
        val expiresAt = now + CLAIM_LEASE_MS
        check(dao.claim(operationId, ownerToken, now, expiresAt) == 1) {
            "SMS operation is already owned"
        }
        val operation = dao.getOperation(operationId)
            ?: throw SmsProcessingStoreException("Claimed operation disappeared")
        return SmsOperationClaim(
            operationId = operationId,
            ownerToken = ownerToken,
            ownerGeneration = operation.ownerGeneration,
            expiresAt = expiresAt
        )
    }

    suspend fun heartbeat(claim: SmsOperationClaim, now: Long): SmsOperationClaim {
        val expiresAt = now + CLAIM_LEASE_MS
        check(
            dao.heartbeat(
                claim.operationId,
                claim.ownerToken,
                claim.ownerGeneration,
                now,
                expiresAt
            ) == 1
        ) { "SMS operation ownership was lost" }
        return claim.copy(expiresAt = expiresAt)
    }

    suspend fun transition(
        claim: SmsOperationClaim,
        expectedState: String,
        nextState: String,
        now: Long
    ) {
        check(
            dao.transition(
                operationId = claim.operationId,
                ownerToken = claim.ownerToken,
                ownerGeneration = claim.ownerGeneration,
                expectedState = expectedState,
                nextState = nextState,
                now = now
            ) == 1
        ) { "SMS operation transition lost ownership or state" }
    }

    suspend fun appendTrace(
        claim: SmsOperationClaim,
        stage: String,
        status: String,
        reasonCodes: List<String> = emptyList(),
        detailJson: String? = null,
        now: Long
    ): SmsTraceReceipt = database.withTransaction {
        require(stage in TRACE_STAGES)
        require(status in TRACE_STATUSES)
        require(reasonCodes.size == reasonCodes.distinct().size)
        requireOwned(claim, now)
        val existing = dao.getTrace(claim.operationId)
        val sequence = existing.size.toLong()
        check(existing.withIndex().all { (index, event) -> event.sequence == index.toLong() }) {
            "SMS trace sequence is corrupt"
        }
        val previousHash = existing.lastOrNull()?.eventHash
        val eventId = UUID.randomUUID().toString()
        val payload = canonicalTracePayload(
            sequence = sequence,
            eventId = eventId,
            occurredAt = now,
            stage = stage,
            status = status,
            reasonCodes = reasonCodes,
            detailJson = detailJson,
            previousHash = previousHash
        )
        val eventHash = sha256(payload)
        dao.insertTraceEvent(
            SmsProcessingTraceEventEntity(
                id = eventId,
                operationId = claim.operationId,
                sequence = sequence,
                occurredAt = now,
                stage = stage,
                status = status,
                reasonCodesJson = jsonArray(reasonCodes),
                detailJson = detailJson,
                previousEventHash = previousHash,
                eventHash = eventHash
            )
        )
        SmsTraceReceipt(eventId, sequence, eventHash)
    }

    suspend fun recordAnalysis(
        claim: SmsOperationClaim,
        analysisId: String,
        contractVersion: String,
        sourceHash: String,
        configurationHash: String,
        canonicalJson: String,
        now: Long
    ) = database.withTransaction {
        requireOwned(claim, now)
        if (dao.getAnalysis(claim.operationId) == null) {
            dao.insertAnalysis(
                SmsProcessingAnalysisEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = claim.operationId,
                    analysisId = analysisId,
                    contractVersion = contractVersion,
                    sourceHash = sourceHash,
                    configurationHash = configurationHash,
                    canonicalJson = canonicalJson,
                    createdAt = now
                )
            )
        }
    }

    suspend fun recordSelectorAttempt(
        claim: SmsOperationClaim,
        runtimeProfileJson: String,
        requestJson: String,
        rawOutput: String?,
        completion: String,
        validatedSelectionJson: String?,
        safeErrorCode: String?,
        startedAt: Long,
        completedAt: Long
    ) = database.withTransaction {
        requireOwned(claim, completedAt)
        val existing = dao.getLatestSelectorAttempt(claim.operationId)
        check(existing == null) { "Only one selector attempt is permitted per operation" }
        dao.insertSelectorAttempt(
            SmsSelectorAttemptEntity(
                id = UUID.randomUUID().toString(),
                operationId = claim.operationId,
                attemptIndex = 0,
                runtimeProfileJson = runtimeProfileJson,
                requestJson = requestJson,
                rawOutput = rawOutput,
                outputByteCount = rawOutput?.toByteArray(Charsets.UTF_8)?.size,
                completion = completion,
                validatedSelectionJson = validatedSelectionJson,
                safeErrorCode = safeErrorCode,
                startedAt = startedAt,
                completedAt = completedAt
            )
        )
    }

    suspend fun recordReconstruction(
        claim: SmsOperationClaim,
        semanticResultJson: String,
        now: Long,
        contractVersion: String = "pocketfinancer.processing-result/3",
        recognitionDecision: String = "posted",
        transactionFingerprint: String? = null
    ) = database.withTransaction {
        requireOwned(claim, now)
        if (dao.getReconstructedResult(claim.operationId) == null) {
            dao.insertReconstructedResult(
                SmsReconstructedResultEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = claim.operationId,
                    contractVersion = contractVersion,
                    recognitionDecision = recognitionDecision,
                    semanticResultJson = semanticResultJson,
                    transactionFingerprint = transactionFingerprint,
                    createdAt = now
                )
            )
        }
    }

    suspend fun duplicateMatchCounts(
        operationId: String,
        sourceId: String,
        stableEventId: String,
        transactionFingerprint: String,
        accountId: String? = null,
        direction: String? = null,
        minorUnits: Long? = null,
        currency: String? = null,
        occurredAtEpochMs: Long? = null,
        duplicateWindowMs: Long = DUPLICATE_WINDOW_MS,
        primaryCurrency: String? = null
    ): SmsDuplicateMatchCounts {
        val windowMatches = if (
            accountId != null &&
            direction != null &&
            minorUnits != null &&
            currency != null &&
            occurredAtEpochMs != null
        ) {
            val normalizedCurrency = currency.uppercase()
            val scale = CurrencyScaleRegistry.scale(normalizedCurrency) ?: 2
            val includeLegacy = if (
                primaryCurrency == null || normalizedCurrency.equals(primaryCurrency, ignoreCase = true)
            ) 1 else 0
            database.transactionDao().findMatchingTransactionsInWindow(
                accountId = accountId,
                direction = direction,
                minorUnits = minorUnits,
                currency = normalizedCurrency,
                occurredAtEpochMs = occurredAtEpochMs,
                windowMs = duplicateWindowMs,
                excludeSourceId = sourceId,
                excludeOperationId = operationId,
                includeLegacyNullCurrency = includeLegacy,
                scaleFactor = scaleFactor(scale)
            ).size
        } else {
            0
        }
        return SmsDuplicateMatchCounts(
            persistedSourceEvents = dao.countPersistedSourceEvents(
                operationId, sourceId, stableEventId
            ),
            matchingSourceEvents = dao.countMatchingSourceEvents(
                operationId, sourceId, stableEventId
            ),
            matchingTransactionFingerprints = dao.countMatchingTransactionFingerprints(
                operationId, sourceId, stableEventId, transactionFingerprint
            ),
            windowDuplicateMatches = windowMatches
        )
    }

    private fun scaleFactor(scale: Int): Double {
        var factor = 1.0
        repeat(scale) { factor *= 10.0 }
        return factor
    }

    suspend fun recordGateDecision(
        claim: SmsOperationClaim,
        result: String,
        primaryReason: String,
        checksJson: String,
        accountResolutionJson: String,
        rolloutMode: String,
        now: Long
    ) = database.withTransaction {
        requireOwned(claim, now)
        if (dao.getPersistenceDecision(claim.operationId) == null) {
            dao.insertPersistenceDecision(
                SmsPersistenceDecisionEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = claim.operationId,
                    result = result,
                    primaryReason = primaryReason,
                    checksJson = checksJson,
                    accountResolutionJson = accountResolutionJson,
                    rolloutMode = rolloutMode,
                    createdAt = now
                )
            )
        }
    }

    /**
     * Writes the ledger projection, immutable revision, processing evidence,
     * gate decision, and operation settlement in one Room transaction. The
     * optional hook is a test-only fault boundary and executes before commit.
     */
    suspend fun persistEligibleTransaction(
        claim: SmsOperationClaim,
        input: SmsAutomaticTransactionInput,
        now: Long,
        beforeSettlement: suspend () -> Unit = {}
    ): SmsAutomaticPersistenceReceipt = database.withTransaction {
        val operation = requireOwned(claim, now)
        val source = dao.getSource(operation.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        require(input.amountMinorUnits > 0)
        val currency = input.currency.uppercase()
        val scale = CurrencyScaleRegistry.scale(currency)
            ?: throw SmsProcessingStoreException("Unsupported transaction currency")
        require(input.direction in setOf("debit", "credit"))
        require(input.occurredAtEpochMs >= 0L)
        require(input.transactionFingerprint.matches(SHA256_REGEX))
        check(database.accountDao().getById(input.accountId) != null) {
            "Resolved account disappeared before persistence"
        }
        if (database.transactionDao().getBySourceEvent(source.id, operation.stableEventId) != null) {
            throw SmsAutomaticPersistenceConflict("Source event already owns a transaction")
        }
        val includeLegacy = if (
            input.primaryCurrency == null || currency.equals(input.primaryCurrency, ignoreCase = true)
        ) 1 else 0
        if (
            database.transactionDao().findMatchingTransactionsInWindow(
                accountId = input.accountId,
                direction = input.direction,
                minorUnits = input.amountMinorUnits,
                currency = currency,
                occurredAtEpochMs = input.occurredAtEpochMs,
                windowMs = DUPLICATE_WINDOW_MS,
                excludeSourceId = source.id,
                excludeOperationId = operation.id,
                includeLegacyNullCurrency = includeLegacy,
                scaleFactor = scaleFactor(scale)
            ).isNotEmpty()
        ) {
            throw SmsAutomaticDuplicateWindowConflict(
                "Matching transaction found within duplicate window"
            )
        }

        val transactionId = UUID.nameUUIDFromBytes(
            "${source.id}|${operation.stableEventId}".toByteArray(Charsets.UTF_8)
        ).toString()
        val revisionId = UUID.nameUUIDFromBytes(
            "${operation.id}|automatic-revision-0".toByteArray(Charsets.UTF_8)
        ).toString()
        val transaction = TransactionEntity(
            id = transactionId,
            amount = BigDecimal.valueOf(input.amountMinorUnits)
                .movePointLeft(scale).toDouble(),
            merchant = input.counterparty ?: "Unspecified counterparty",
            date = input.occurredAtEpochMs,
            type = input.direction,
            accountId = input.accountId,
            rawMessage = source.rawMessage,
            sender = source.sender,
            isEdited = false,
            createdAt = now,
            updatedAt = now,
            slmModelName = input.modelIdentifier,
            sourceConnector = source.sourceConnector,
            sourceProviderMessageId = source.sourceProviderMessageId,
            sourceMessageId = source.sourceMessageId,
            sourceFingerprint = source.sourceFingerprint,
            sourceAlternateFingerprint = source.sourceAlternateFingerprint,
            sourceId = source.id,
            sourceEventId = operation.stableEventId,
            exactMinorUnits = input.amountMinorUnits,
            currencyCode = currency,
            currencyScale = scale,
            currencyProvenance = "extractor_source_span",
            timestampProvenance = "${input.timestampProvenance}_read_only",
            currentRevisionId = revisionId,
            projectionState = "current",
            legacyPrecisionStatus = "exact_minor_units"
        )
        if (database.transactionDao().insert(transaction) == -1L) {
            throw SmsAutomaticPersistenceConflict("Transaction projection conflict")
        }
        database.transactionRevisionDao().insertRevision(
            TransactionRevisionEntity(
                id = revisionId,
                transactionId = transactionId,
                sourceId = source.id,
                stableEventId = operation.stableEventId,
                revision = 0,
                previousRevisionId = null,
                operationId = operation.id,
                feedbackActionId = null,
                exactMinorUnits = input.amountMinorUnits,
                currencyCode = currency,
                currencyScale = scale,
                direction = input.direction,
                merchant = transaction.merchant,
                accountId = input.accountId,
                occurredAt = input.occurredAtEpochMs,
                provenance = "automatic_grounded_extractor",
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
                occurredAt = input.occurredAtEpochMs,
                linkedAt = now,
                linkReason = "primary"
            )
        )
        check(dao.getReconstructedResult(operation.id) == null) {
            "Processing result was already recorded before automatic persistence"
        }
        dao.insertReconstructedResult(
            SmsReconstructedResultEntity(
                id = UUID.randomUUID().toString(),
                operationId = operation.id,
                contractVersion = "pocketfinancer.processing-result/3",
                recognitionDecision = "posted",
                semanticResultJson = input.processingResultJson,
                transactionFingerprint = input.transactionFingerprint,
                createdAt = now
            )
        )
        check(dao.getPersistenceDecision(operation.id) == null) {
            "Persistence gate was already recorded before automatic persistence"
        }
        dao.insertPersistenceDecision(
            SmsPersistenceDecisionEntity(
                id = UUID.randomUUID().toString(),
                operationId = operation.id,
                result = "eligible",
                primaryReason = "persistence_all_gates_passed",
                checksJson = input.checksJson,
                accountResolutionJson = input.accountResolutionJson,
                rolloutMode = "automatic",
                createdAt = now
            )
        )
        dao.closeOpenReviewCasesForSource(
            sourceId = operation.sourceId,
            operationId = operation.id,
            newState = "resolved_automatic",
            now = now
        )
        beforeSettlement()
        val receiptJson = "{" +
            "\"revision_id\":${JSONObject.quote(revisionId)}," +
            "\"transaction_ids\":[${JSONObject.quote(transactionId)}]}"
        check(
            dao.settlePersisted(
                operation.id,
                claim.ownerToken,
                claim.ownerGeneration,
                receiptJson,
                now
            ) == 1
        ) { "SMS operation lost ownership before transaction settlement" }
        SmsAutomaticPersistenceReceipt(transactionId, revisionId)
    }

    /**
     * Evaluates the 4-signal cross-source deduplication policy for an incoming valid
     * posted extraction before deciding whether to merge, route to review, or persist
     * as a distinct transaction.
     */
    suspend fun evaluateCrossSourceMerge(
        sourceId: String,
        amountMinorUnits: Long,
        currency: String,
        direction: String,
        counterparty: String?,
        accountId: String,
        occurredAtEpochMs: Long,
        referenceIds: Set<String> = emptySet(),
        embeddedTimestampsEpochMs: List<Long> = emptyList()
    ): CrossSourceMerger.Decision {
        val source = dao.getSource(sourceId) ?: return CrossSourceMerger.Decision.Distinct
        val incomingAccount = database.accountDao().getById(accountId)
        val incomingEvent = CrossSourceMerger.IncomingEvent(
            sourceId = source.id,
            sourceChannel = source.sourceChannel,
            sourceConnector = source.sourceConnector,
            sourceAppPackage = source.sourceAppPackage,
            amountMinorUnits = amountMinorUnits,
            currency = currency.uppercase(),
            direction = direction,
            counterparty = counterparty,
            accountId = accountId,
            accountKind = incomingAccount?.accountKind ?: GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT,
            occurredAtEpochMs = occurredAtEpochMs,
            referenceIds = referenceIds,
            embeddedTimestampsEpochMs = embeddedTimestampsEpochMs
        )
        val rawCandidates = database.transactionDao().findCrossSourceCandidates(
            direction = direction,
            minorUnits = amountMinorUnits,
            currency = currency.uppercase(),
            occurredAtEpochMs = occurredAtEpochMs,
            windowMs = CrossSourceMerger.CROSS_SOURCE_UTR_WINDOW_MS,
            excludeSourceId = source.id
        )
        if (rawCandidates.isEmpty()) return CrossSourceMerger.Decision.Distinct

        val linkedDao = database.transactionLinkedSourceDao()
        val accountsById = database.accountDao().getAllOnce().associateBy { it.id }
        val candidates = rawCandidates.map { tx ->
            val linked = linkedDao.getForTransaction(tx.id)
            val slots = if (linked.isNotEmpty()) {
                linked.map { link ->
                    val refs = link.operationId?.let { opId ->
                        extractAnalysisReferenceIds(dao.getAnalysis(opId)?.canonicalJson)
                    }.orEmpty().ifEmpty { extractFallbackReferenceIds(link.rawMessage) }
                    CrossSourceMerger.CandidateSourceSlot(
                        sourceChannel = link.sourceChannel,
                        sourceConnector = link.sourceConnector,
                        sourceAppPackage = link.sourceAppPackage,
                        referenceIds = refs
                    )
                }
            } else {
                val txSource = tx.sourceId?.let { dao.getSource(it) }
                val opId = database.transactionRevisionDao().getCurrent(tx.id)?.operationId
                val refs = opId?.let { extractAnalysisReferenceIds(dao.getAnalysis(it)?.canonicalJson) }
                    .orEmpty()
                    .ifEmpty { extractFallbackReferenceIds(tx.rawMessage) }
                listOf(
                    CrossSourceMerger.CandidateSourceSlot(
                        sourceChannel = txSource?.sourceChannel ?: "sms",
                        sourceConnector = tx.sourceConnector,
                        sourceAppPackage = txSource?.sourceAppPackage,
                        referenceIds = refs
                    )
                )
            }
            CrossSourceMerger.CandidateTransaction(
                transactionId = tx.id,
                amountMinorUnits = tx.exactMinorUnits ?: 0L,
                currency = tx.currencyCode ?: currency.uppercase(),
                direction = tx.type,
                counterparty = tx.merchant,
                accountId = tx.accountId,
                accountKind = accountsById[tx.accountId]?.accountKind
                    ?: GroundedAccountResolver.ACCOUNT_KIND_BANK_ACCOUNT,
                occurredAtEpochMs = tx.date,
                isEdited = tx.isEdited,
                slots = slots
            )
        }
        return CrossSourceMerger.evaluate(incomingEvent, candidates)
    }

    /**
     * Atomically attaches a companion source to an existing [targetTransactionId],
     * upgrading `payment_app` -> `bank_account|card|vpa` or enriching missing
     * counterparty ONLY when the target transaction has not been human-edited.
     */
    suspend fun mergeIntoExistingTransaction(
        claim: SmsOperationClaim,
        targetTransactionId: String,
        linkReason: String,
        input: SmsAutomaticTransactionInput,
        upgradeAccount: Boolean,
        enrichCounterparty: String?,
        now: Long
    ): SmsAutomaticPersistenceReceipt = database.withTransaction {
        val operation = requireOwned(claim, now)
        val source = dao.getSource(operation.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        val targetTx = database.transactionDao().getById(targetTransactionId)
            ?: throw SmsProcessingStoreException("Target transaction for cross-source merge disappeared")
        val linkedDao = database.transactionLinkedSourceDao()

        // Ensure primary evidence row exists before attaching companion evidence.
        if (linkedDao.getForTransaction(targetTx.id).isEmpty()) {
            val primarySourceId = targetTx.sourceId ?: "primary_${targetTx.id}"
            val primaryAdmitted = targetTx.sourceId?.let { dao.getSource(it) }
            val primaryOpId = database.transactionRevisionDao().getCurrent(targetTx.id)?.operationId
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
                occurredAt = input.occurredAtEpochMs,
                linkedAt = now,
                linkReason = linkReason
            )
        )

        var activeRevisionId = targetTx.currentRevisionId ?: UUID.randomUUID().toString()
        // Respect human-edited field lock: never overwrite merchant or account if isEdited == true.
        if (!targetTx.isEdited && (upgradeAccount || !enrichCounterparty.isNullOrBlank())) {
            val newAccountId = if (upgradeAccount) input.accountId else targetTx.accountId
            val newMerchant = if (!enrichCounterparty.isNullOrBlank()) enrichCounterparty else targetTx.merchant
            if (newAccountId != targetTx.accountId || newMerchant != targetTx.merchant) {
                val revisionDao = database.transactionRevisionDao()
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
                        feedbackActionId = null,
                        exactMinorUnits = targetTx.exactMinorUnits,
                        currencyCode = targetTx.currencyCode,
                        currencyScale = targetTx.currencyScale,
                        direction = targetTx.type,
                        merchant = newMerchant,
                        accountId = newAccountId,
                        occurredAt = targetTx.date,
                        provenance = "cross_source_enrichment_$linkReason",
                        isCurrentProjection = true,
                        createdAt = now
                    )
                )
                database.transactionDao().update(
                    targetTx.copy(
                        accountId = newAccountId,
                        merchant = newMerchant,
                        currentRevisionId = newRevId,
                        updatedAt = now
                    )
                )
                activeRevisionId = newRevId
            }
        }

        if (dao.getReconstructedResult(operation.id) == null) {
            dao.insertReconstructedResult(
                SmsReconstructedResultEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operation.id,
                    contractVersion = "pocketfinancer.processing-result/3",
                    recognitionDecision = "posted",
                    semanticResultJson = input.processingResultJson,
                    transactionFingerprint = input.transactionFingerprint,
                    createdAt = now
                )
            )
        }
        if (dao.getPersistenceDecision(operation.id) == null) {
            dao.insertPersistenceDecision(
                SmsPersistenceDecisionEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operation.id,
                    result = "merged",
                    primaryReason = linkReason,
                    checksJson = input.checksJson,
                    accountResolutionJson = input.accountResolutionJson,
                    rolloutMode = "automatic",
                    createdAt = now
                )
            )
        }
        dao.closeOpenReviewCasesForSource(
            sourceId = operation.sourceId,
            operationId = operation.id,
            newState = "resolved_automatic",
            now = now
        )
        val receiptJson = "{" +
            "\"merged_into_transaction_id\":${JSONObject.quote(targetTx.id)}," +
            "\"link_reason\":${JSONObject.quote(linkReason)}," +
            "\"revision_id\":${JSONObject.quote(activeRevisionId)}," +
            "\"transaction_ids\":[${JSONObject.quote(targetTx.id)}]}"
        check(
            dao.settlePersisted(
                operation.id,
                claim.ownerToken,
                claim.ownerGeneration,
                receiptJson,
                now
            ) == 1
        ) { "SMS operation lost ownership before cross-source merge settlement" }
        SmsAutomaticPersistenceReceipt(targetTx.id, activeRevisionId)
    }

    private fun extractAnalysisReferenceIds(canonicalJson: String?): Set<String> {
        if (canonicalJson.isNullOrBlank()) return emptySet()
        return runCatching {
            val obj = JSONObject(canonicalJson)
            val arr = obj.optJSONObject("metadata")?.optJSONArray("reference_ids")
                ?: obj.optJSONArray("reference_ids")
                ?: return emptySet()
            buildSet {
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    val value = when (item) {
                        is JSONObject -> item.optString("value").ifBlank { item.optString("reference") }
                        is String -> item
                        else -> ""
                    }
                    if (value.isNotBlank()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun extractFallbackReferenceIds(rawText: String): Set<String> {
        if (rawText.isBlank()) return emptySet()
        return Regex("""\b\d{12}\b""")
            .findAll(rawText)
            .map { it.value }
            .toSet()
    }

    suspend fun retainForReview(
        claim: SmsOperationClaim,
        reasons: List<String>,
        now: Long,
        v2Evidence: SmsReviewV2Evidence? = null
    ): String = database.withTransaction {
        val operation = requireOwned(claim, now)
        val existing = dao.getReviewCaseForOperation(operation.id)
            ?: operation.parentOperationId?.let { dao.getReviewCaseForOperation(it) }
            ?: reusableOpenReview(operation)
        val reviewCase = when {
            existing == null -> SmsReviewCaseEntity(
                id = UUID.randomUUID().toString(),
                sourceId = operation.sourceId,
                currentOperationId = operation.id,
                state = "open",
                revision = 0,
                reasonCodesJson = jsonArray(reasons),
                draftJson = null,
                stableEventIdsJson = jsonArray(listOf(operation.stableEventId)),
                createdAt = now,
                updatedAt = now
            ).also { check(dao.insertReviewCase(it) != -1L) }
            existing.currentOperationId == operation.id -> existing
            shouldPromoteReview(existing, operation) -> existing.copy(
                currentOperationId = operation.id,
                state = "open",
                reasonCodesJson = jsonArray(reasons),
                stableEventIdsJson = mergedReviewEventIds(existing, operation.stableEventId),
                updatedAt = now
            ).also { check(dao.updateReviewCase(it) == 1) }
            else -> existing
        }
        if (operation.contractReleaseId in SUPPORTED_RELEASE_IDS &&
            reviewCase.currentOperationId == operation.id) {
            val evidence = v2Evidence ?: SmsReviewV2Evidence(
                furthestStage = stageForState(operation.state),
                analyzerSuggestionsJson = "[]",
                fieldEvidenceJson = "[]"
            )
            dao.upsertReviewCaseV2Extension(
                SmsReviewCaseV2ExtensionEntity(
                    reviewCaseId = reviewCase.id,
                    operationId = operation.id,
                    contractVersion = "pocketfinancer.review-case/2",
                    furthestStage = evidence.furthestStage,
                    analyzerSuggestionsJson = evidence.analyzerSuggestionsJson,
                    fieldEvidenceJson = evidence.fieldEvidenceJson,
                    createdAt = now
                )
            )
        }
        val receipt = "{" +
            "\"reasons\":${jsonArray(reasons)}," +
            "\"review_case_id\":${JSONObject.quote(reviewCase.id)}}"
        check(
            dao.settleToReview(
                operationId = operation.id,
                ownerToken = claim.ownerToken,
                ownerGeneration = claim.ownerGeneration,
                receiptJson = receipt,
                now = now
            ) == 1
        ) { "SMS operation lost ownership before review settlement" }
        reviewCase.id
    }

    suspend fun settleDiscarded(
        claim: SmsOperationClaim,
        reason: String,
        now: Long,
        retentionState: String = RETENTION_TERMINALLY_DISCARDED
    ) = database.withTransaction {
        require(retentionState in TOMBSTONE_RETENTION_STATES)
        val operation = requireOwned(claim, now)
        val source = dao.getSource(operation.sourceId)
            ?: throw SmsProcessingStoreException("Admitted SMS source not found")
        val existingBodySha256 = (source.tombstoneMetadataJson
            ?: source.sourceAlternateFingerprint?.takeIf { it.startsWith("{") })
            ?.takeIf { source.rawMessage.isEmpty() }
            ?.let { raw -> runCatching { JSONObject(raw).optString("body_sha256") }.getOrNull() }
            ?.takeIf { it.matches(SHA256_REGEX) }
        val bodyDigest = existingBodySha256 ?: sha256(source.rawMessage)
        val tombstoneMetadata = tombstoneMetadataJson(
            bodySha256 = bodyDigest,
            reason = reason,
            tombstonedAtEpochMs = now
        )
        check(
            dao.tombstoneSource(
                sourceId = operation.sourceId,
                expectedDeletionEpoch = operation.deletionEpoch,
                retentionState = retentionState,
                tombstoneMetadata = tombstoneMetadata
            ) == 1
        ) {
            "SMS source deletion epoch changed before terminal discard"
        }
        dao.scrubAnalysesForSource(operation.sourceId)
        dao.scrubSelectorAttemptsForSource(operation.sourceId)
        dao.scrubPriorReconstructedResultsForSource(operation.sourceId, operation.id)
        dao.scrubReviewExtensionsForSource(operation.sourceId)
        dao.closeOpenReviewCasesForSource(
            sourceId = operation.sourceId,
            operationId = operation.id,
            newState = "discarded",
            now = now
        )
        val receipt = JSONObject()
            .put("reason", reason)
            .put("retention_state", retentionState)
            .put("body_sha256", bodyDigest)
            .put("tombstoned_at_epoch_ms", now)
            .toString()
        check(
            dao.settleDiscarded(
                operation.id,
                claim.ownerToken,
                claim.ownerGeneration,
                receipt,
                now
            ) == 1
        ) { "SMS operation lost ownership before terminal discard" }
    }

    suspend fun requestStop(operationId: String, now: Long): SmsStopReceipt =
        database.withTransaction {
            val operation = dao.getOperation(operationId)
                ?: throw SmsProcessingStoreException("SMS operation not found")
            if (operation.settledAt != null) {
                return@withTransaction SmsStopReceipt(
                    operationId,
                    dao.getReviewCaseForOperation(operationId)?.id,
                    operation.state,
                    operation.state == "persisted"
                )
            }
            check(dao.fenceAndInterrupt(operationId, now) == 1)
            val reviewCaseId = retainInterruptedOperation(operation, "operation_interrupted", now)
            SmsStopReceipt(operationId, reviewCaseId, "interrupted", false)
        }

    /**
     * Makes an unowned invalid/interrupted operation visible without stealing
     * a still-live owner. The operation remains recoverable rather than being
     * represented by a fabricated review identifier.
     */
    suspend fun retainUnownedForReview(
        operationId: String,
        reason: String,
        now: Long
    ): String? = database.withTransaction {
        val operation = dao.getOperation(operationId) ?: return@withTransaction null
        dao.getReviewCaseForOperation(operationId)?.let { return@withTransaction it.id }
        if (operation.settledAt != null) return@withTransaction null
        if (operation.ownerToken != null && (operation.claimExpiresAt ?: Long.MIN_VALUE) > now) {
            return@withTransaction null
        }
        check(dao.fenceAndInterrupt(operationId, now) == 1)
        retainInterruptedOperation(operation, reason, now)
    }

    private suspend fun retainInterruptedOperation(
        operation: SmsProcessingOperationEntity,
        reason: String,
        now: Long
    ): String {
        val existing = dao.getReviewCaseForOperation(operation.id)
            ?: operation.parentOperationId?.let { dao.getReviewCaseForOperation(it) }
            ?: reusableOpenReview(operation)
        if (existing != null) {
            if (!shouldPromoteReview(existing, operation)) return existing.id
            val updated = existing.copy(
                currentOperationId = operation.id,
                state = "open",
                reasonCodesJson = jsonArray(listOf(reason)),
                stableEventIdsJson = mergedReviewEventIds(existing, operation.stableEventId),
                updatedAt = now
            )
            check(dao.updateReviewCase(updated) == 1)
            retainEmptyReviewExtensionIfNeeded(updated.id, operation, now)
            return updated.id
        }
        val review = SmsReviewCaseEntity(
            id = UUID.randomUUID().toString(),
            sourceId = operation.sourceId,
            currentOperationId = operation.id,
            state = "open",
            revision = 0,
            reasonCodesJson = jsonArray(listOf(reason)),
            draftJson = null,
            stableEventIdsJson = jsonArray(listOf(operation.stableEventId)),
            createdAt = now,
            updatedAt = now
        )
        check(dao.insertReviewCase(review) != -1L)
        retainEmptyReviewExtensionIfNeeded(review.id, operation, now)
        return review.id
    }

    private suspend fun reusableOpenReview(
        operation: SmsProcessingOperationEntity
    ): SmsReviewCaseEntity? = if (operation.contractReleaseId in SUPPORTED_RELEASE_IDS) {
        dao.getUneditedOpenReviewCaseForSource(operation.sourceId)
    } else {
        null
    }

    private suspend fun shouldPromoteReview(
        existing: SmsReviewCaseEntity,
        operation: SmsProcessingOperationEntity
    ): Boolean {
        if (existing.currentOperationId == operation.id) return true
        val current = dao.getOperation(existing.currentOperationId) ?: return false
        return operation.createdAt >= current.createdAt
    }

    private fun mergedReviewEventIds(
        existing: SmsReviewCaseEntity,
        stableEventId: String
    ): String {
        val stored = JSONArray(existing.stableEventIdsJson)
        val ids = (0 until stored.length()).map { stored.getString(it) }
        return jsonArray((ids + stableEventId).distinct().sorted())
    }

    private suspend fun retainEmptyReviewExtensionIfNeeded(
        reviewCaseId: String,
        operation: SmsProcessingOperationEntity,
        now: Long
    ) {
        if (operation.contractReleaseId !in SUPPORTED_RELEASE_IDS) return
        dao.upsertReviewCaseV2Extension(
            SmsReviewCaseV2ExtensionEntity(
                reviewCaseId = reviewCaseId,
                operationId = operation.id,
                contractVersion = "pocketfinancer.review-case/2",
                furthestStage = stageForState(operation.state),
                analyzerSuggestionsJson = "[]",
                fieldEvidenceJson = "[]",
                createdAt = now
            )
        )
    }

    private fun stageForState(state: String): String = when (state) {
        "ready", "claimed" -> "configuration"
        "analyzed", "triaged" -> "analysis_advisory"
        "selector_running" -> "extractor_execution"
        "selector_recorded", "validated" -> "extractor_validation"
        "reconstructed" -> "normalization"
        else -> "settlement"
    }

    private suspend fun requireOwned(
        claim: SmsOperationClaim,
        now: Long
    ): SmsProcessingOperationEntity {
        val operation = dao.getOperation(claim.operationId)
            ?: throw SmsProcessingStoreException("SMS operation not found")
        check(
            operation.ownerToken == claim.ownerToken &&
                operation.ownerGeneration == claim.ownerGeneration &&
                (operation.claimExpiresAt ?: Long.MIN_VALUE) >= now &&
                operation.settledAt == null
        ) { "SMS operation ownership was lost" }
        return operation
    }

    companion object {
        const val CLAIM_LEASE_MS = 120_000L
        const val CLAIM_HEARTBEAT_MS = 15_000L
        const val DUPLICATE_WINDOW_MS = 300_000L
        const val RETENTION_TERMINALLY_DISCARDED = "terminally_discarded"
        const val RETENTION_TOMBSTONED_EXCLUDED = "tombstoned_excluded"
        const val RETENTION_TOMBSTONED_NONE = "tombstoned_none"
        const val RETENTION_TOMBSTONED_REJECTED = "tombstoned_rejected"
        const val DISPOSITION_PROCESS = "process"
        const val DISPOSITION_ALREADY_SAVED = "already_saved"
        const val DISPOSITION_TOMBSTONED = "tombstoned"
        const val DISPOSITION_OPEN_REVIEW = "open_review"
        val TOMBSTONE_RETENTION_STATES = setOf(
            RETENTION_TERMINALLY_DISCARDED,
            RETENTION_TOMBSTONED_EXCLUDED,
            RETENTION_TOMBSTONED_NONE,
            RETENTION_TOMBSTONED_REJECTED
        )
        private const val UNIFIED_RELEASE_ID = "pocketfinancer.sms-pipeline/1"
        private const val ALERT_V2_RELEASE_ID = "pocketfinancer.alert-pipeline/2"
        val SUPPORTED_RELEASE_IDS = setOf(UNIFIED_RELEASE_ID, ALERT_V2_RELEASE_ID)
        private val SHA256_REGEX = Regex("[0-9a-f]{64}")
        private val TRACE_STAGES = setOf(
            "admission",
            "prefilter",
            "configuration",
            "claim",
            "analysis",
            "analysis_advisory",
            "triage",
            "extractor_input",
            "extractor_execution",
            "extractor_validation",
            "selector_execution",
            "selector_validation",
            "normalization",
            "reconstruction",
            "account_resolution",
            "duplicate_assessment",
            "persistence_gate",
            "settlement",
            "review",
            "recovery",
            "erase"
        )

        private fun tombstoneMetadataJson(
            bodySha256: String,
            reason: String,
            tombstonedAtEpochMs: Long
        ): String = JSONObject()
            .put("body_sha256", bodySha256)
            .put("reason", reason)
            .put("tombstoned_at_epoch_ms", tombstonedAtEpochMs)
            .toString()
        private val TRACE_STATUSES = setOf(
            "pending",
            "running",
            "completed",
            "skipped",
            "failed",
            "interrupted",
            "retained"
        )

        private fun canonicalTracePayload(
            sequence: Long,
            eventId: String,
            occurredAt: Long,
            stage: String,
            status: String,
            reasonCodes: List<String>,
            detailJson: String?,
            previousHash: String?
        ): String = "{" +
            "\"detail\":${detailJson ?: "null"}," +
            "\"event_id\":${JSONObject.quote(eventId)}," +
            "\"occurred_at_epoch_ms\":$occurredAt," +
            "\"previous_event_hash\":${previousHash?.let(JSONObject::quote) ?: "null"}," +
            "\"reason_codes\":${jsonArray(reasonCodes)}," +
            "\"sequence\":$sequence," +
            "\"stage\":${JSONObject.quote(stage)}," +
            "\"status\":${JSONObject.quote(status)}}"

        internal fun jsonArray(values: List<String>): String =
            values.joinToString(prefix = "[", postfix = "]", separator = ",") {
                JSONObject.quote(it)
            }

        fun sha256(value: String): String = MessageDigest
            .getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
