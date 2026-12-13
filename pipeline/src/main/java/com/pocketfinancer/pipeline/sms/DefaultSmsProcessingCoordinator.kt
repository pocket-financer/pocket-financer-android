package com.pocketfinancer.pipeline.sms

import android.content.Context
import com.pocketfinancer.data.repository.CrossSourceMerger
import com.pocketfinancer.data.repository.GroundedAccountResolution
import com.pocketfinancer.data.repository.GroundedAccountResolver
import com.pocketfinancer.data.repository.SmsAutomaticDuplicateWindowConflict
import com.pocketfinancer.data.repository.SmsAutomaticPersistenceConflict
import com.pocketfinancer.data.repository.SmsAutomaticTransactionInput
import com.pocketfinancer.data.repository.SmsOperationClaim
import com.pocketfinancer.data.repository.SmsProcessingStore
import com.pocketfinancer.data.repository.SmsReviewV2Evidence
import com.pocketfinancer.data.repository.SmsSourceEvidence
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.hardware.resolveActiveSlmTier
import com.pocketfinancer.inference.CandidateSelectorRuntimeProfile
import com.pocketfinancer.inference.DirectCandidateSelectorResult
import com.pocketfinancer.inference.SlmLease
import com.pocketfinancer.inference.SlmModelSpec
import com.pocketfinancer.inference.SlmModelStorage
import com.pocketfinancer.inference.SlmRuntime
import com.pocketfinancer.inference.SlmRuntimeOwner
import com.pocketfinancer.inference.SlmTokenCallback
import com.pocketfinancer.inference.withLease
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Consolidated grounded processing coordinator for `pocketfinancer.sms-pipeline/1`. */
@Singleton
class DefaultSmsProcessingCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: SmsProcessingStore,
    private val runtime: SlmRuntime,
    private val modelStorage: SlmModelStorage,
    private val deviceCapabilities: DeviceCapabilities,
    private val extractor: DefaultDirectSmsExtractor,
    private val accountResolver: GroundedAccountResolver,
    private val snapshotFactory: SmsOperationSnapshotFactory
) : SmsProcessingCoordinator {
    private val analyzer = StructuralSmsAnalyzer()
    private val modelDigestCache = object : LinkedHashMap<ModelDigestCacheKey, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ModelDigestCacheKey, String>?): Boolean =
            size > 16
    }

    private data class ModelDigestCacheKey(
        val canonicalPath: String,
        val length: Long,
        val lastModified: Long
    )

    override suspend fun process(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome = processInternal(source, operation, observer, null)

    override suspend fun requestStop(operationId: String): SmsProcessingStopReceipt {
        val receipt = store.requestStop(operationId, System.currentTimeMillis())
        return SmsProcessingStopReceipt(
            operationId = receipt.operationId,
            reviewCaseId = receipt.reviewCaseId,
            state = receipt.state,
            committed = receipt.committed
        )
    }

    suspend fun processUsingLease(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot,
        lease: SlmLease,
        observer: SmsProcessingObserver = SmsProcessingObserver.None
    ): SmsProcessingOutcome = processInternal(source, operation, observer, lease)

    /** Runs the first claim already acquired atomically with source admission. */
    suspend fun processAdmitted(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot,
        claim: SmsOperationClaim,
        lease: SlmLease?,
        observer: SmsProcessingObserver = SmsProcessingObserver.None
    ): SmsProcessingOutcome = processInternal(source, operation, observer, lease, claim)

    fun currentModelIdentity(): SmsModelIdentity = identityFor(resolveCurrentModel())

    fun modelIdentityForLease(lease: SlmLease): SmsModelIdentity = identityFor(lease.model)

    private suspend fun processInternal(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot,
        observer: SmsProcessingObserver,
        preferredLease: SlmLease?,
        admittedClaim: SmsOperationClaim? = null
    ): SmsProcessingOutcome {
        val initialClaim = admittedClaim ?: operation.admissionClaim
        require(initialClaim == null || initialClaim.operationId == operation.operationId)
        if (!operationIsValid(source, operation)) {
            if (initialClaim != null) {
                val reasons = listOf("operation_release_incompatible")
                val reviewId = store.retainForReview(
                    initialClaim,
                    reasons,
                    System.currentTimeMillis(),
                    SmsReviewV2Evidence("configuration", "[]", "[]")
                )
                return SmsProcessingOutcome.RetainedForReview(operation.operationId, reviewId, reasons)
            }
            return retainWithoutClaim(operation, listOf("operation_release_incompatible"))
        }
        settledOutcome(operation)?.let { return it }
        val claim = initialClaim ?: try {
            store.claim(operation.operationId, System.currentTimeMillis())
        } catch (_: Exception) {
            return settledOutcome(operation) ?: SmsProcessingOutcome.RetryableFailure(
                operation.operationId, null, "persistence_claim_ownership_invalid", "existing_operation"
            )
        }
        return supervisorScope {
            val heartbeat = launchHeartbeat(claim)
            try {
                processOwned(source, operation, claim, observer, preferredLease)
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    throw cancelled
                }
                withContext(NonCancellable) {
                    val stopped = store.requestStop(operation.operationId, System.currentTimeMillis())
                    SmsProcessingOutcome.Stopped(
                        operation.operationId,
                        stopped.reviewCaseId,
                        if (stopped.committed) "already_committed" else "processing_cancelled"
                    )
                }
            } catch (_: Exception) {
                withContext(NonCancellable) {
                    val reasons = listOf("runtime_failure")
                    val reviewId = runCatching {
                        store.retainForReview(
                            claim,
                            reasons,
                            System.currentTimeMillis(),
                            SmsReviewV2Evidence("configuration", "[]", "[]")
                        )
                    }.getOrNull() ?: store.requestStop(
                        operation.operationId,
                        System.currentTimeMillis()
                    ).reviewCaseId
                    if (reviewId != null) {
                        SmsProcessingOutcome.RetainedForReview(
                            operation.operationId, reviewId, reasons
                        )
                    } else {
                        SmsProcessingOutcome.RetryableFailure(
                            operation.operationId,
                            null,
                            reasons.single(),
                            "foreground_or_model_availability"
                        )
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    heartbeat.cancelAndJoin()
                }
            }
        }
    }

    private fun operationIsValid(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot
    ): Boolean = source.sourceId == operation.configuration.sourceId &&
        SmsProcessingStore.sha256(source.sourceId) == operation.configuration.sourceRefHash &&
        operation.operationId == operation.configuration.operationId &&
        operation.parentOperationId == operation.configuration.parentOperationId &&
        operation.configuration.contract == SmsContractAssets.PROCESSING_CONFIG_CONTRACT &&
        operation.configuration.releaseId == SmsContractAssets.RELEASE_ID &&
        operation.configuration.releaseManifestHash == SmsContractAssets.MANIFEST_SHA256 &&
        operation.configuration.modelIdentityKind == "file_sha256" &&
        operation.configuration.rolloutMode == "automatic" &&
        operation.configuration.wireTransport == "direct_json" &&
        (operation.configuration.trigger != "retry" || operation.parentOperationId != null) &&
        snapshotFactory.configurationMatches(operation)

    private suspend fun processOwned(
        source: AdmittedMessageRef,
        operation: SmsOperationSnapshot,
        initialClaim: SmsOperationClaim,
        observer: SmsProcessingObserver,
        preferredLease: SlmLease?
    ): SmsProcessingOutcome {
        var claim = initialClaim
        emit(claim, "claim", "completed", emptyList(), observer)
        val evidence = store.sourceEvidence(source.sourceId)
        if (
            evidence.admissionReceiptId != source.admissionReceiptId ||
            SmsProcessingStore.sha256(evidence.body) != source.sourceDigest
        ) {
            return retainOwned(
                claim,
                operation,
                listOf("persistence_configuration_hash_mismatch"),
                observer,
                SmsReviewV2Evidence("configuration", "[]", "[]")
            )
        }

        val prefilter = SmsPrefilter.evaluate(evidence.body)
        if (prefilter.excluded) {
            return settlePrefilterExcluded(claim, operation, prefilter, observer)
        }
        emit(claim, "prefilter", "completed", listOf(prefilter.traceReasonCode), observer)

        val analysis = analyzer.analyze(evidence.body, operation)
        store.recordAnalysis(
            claim,
            analysis.analysisId,
            analysis.contract,
            analysis.sourceHash,
            analysis.configurationHash,
            analysis.canonicalJson(),
            System.currentTimeMillis()
        )
        store.transition(claim, "claimed", "analyzed", System.currentTimeMillis())
        emit(claim, "analysis", "completed", analysis.reasonCodes, observer)
        store.transition(claim, "analyzed", "triaged", System.currentTimeMillis())
        emit(claim, "triage", "completed", analysis.reasonCodes, observer)

        if (!operation.configuration.extractorEligible) {
            return retainOwned(
                claim,
                operation,
                listOf(operation.configuration.extractorIneligibilityReason ?: "runtime_unavailable"),
                observer,
                reviewEvidence(analysis, "extractor_input")
            )
        }
        val model = preferredLease?.model ?: resolveCurrentModel() ?: return retainOwned(
            claim,
            operation,
            listOf("runtime_unavailable"),
            observer,
            reviewEvidence(analysis, "extractor_input")
        )
        val currentIdentity = identityFor(model)
        if (
            !currentIdentity.eligible ||
            currentIdentity.modelIdentifier != operation.configuration.modelIdentifier ||
            currentIdentity.modelFileSha256 != operation.configuration.modelFileSha256
        ) {
            return retainOwned(
                claim,
                operation,
                listOf("runtime_ineligible"),
                observer,
                reviewEvidence(analysis, "extractor_input")
            )
        }

        val tokenRelay = LiveTokenRelay(operation.operationId, observer)
        val grammarEnabled = operation.configuration.grammarEnabled
        val request = DirectSmsExtractorRequest(
            source = evidence.body,
            senderFamily = SmsProcessingJson.senderFamily(evidence.sender),
            primaryCurrency = operation.configuration.primaryCurrency,
            profileIds = operation.configuration.enabledProfiles,
            advisoryEvidence = SmsProcessingJson.advisoryEvidence(analysis),
            prompt = SmsContractAssets.readExtractorPrompt(context.assets),
            grammar = if (grammarEnabled) SmsContractAssets.readExtractorGrammar(context.assets) else "",
            jsonCallback = SlmTokenCallback(tokenRelay::onToken),
            sourceChannel = evidence.sourceChannel,
            sourceAppId = evidence.sourceAppPackage,
            sourceAppDisplayName = evidence.sourceAppDisplayName
        )
        val profile = CandidateSelectorRuntimeProfile()
        store.transition(claim, "triaged", "selector_running", System.currentTimeMillis())
        emit(claim, "selector_execution", "running", emptyList(), observer)
        emitTransient(
            operation.operationId,
            observer,
            SmsProcessingTransientEvent.InferenceStarted(
                model,
                grammarEnabled = grammarEnabled,
                answerTokenBudget = profile.answerTokenLimit
            )
        )
        val startedAt = System.currentTimeMillis()
        val runtimeResult = runExtractor(preferredLease, model, request)
        emitTransient(
            operation.operationId,
            observer,
            SmsProcessingTransientEvent.InferenceCompleted(runtimeResult)
        )
        if (runtimeResult.completion == "interrupted") {
            recordAttempt(claim, profile, request.payload(), runtimeResult, null, startedAt)
            emit(
                claim,
                "selector_execution",
                "interrupted",
                listOf("operation_interrupted"),
                observer
            )
            val stopped = withContext(NonCancellable) {
                store.requestStop(operation.operationId, System.currentTimeMillis())
            }
            return SmsProcessingOutcome.Stopped(
                operation.operationId,
                stopped.reviewCaseId,
                if (stopped.committed) "already_committed" else "processing_cancelled"
            )
        }
        val raw = runtimeResult.rawOutput
        if (raw == null) {
            recordAttempt(claim, profile, request.payload(), runtimeResult, null, startedAt)
            val reason = runtimeResult.safeErrorCode ?: "runtime_failure"
            emit(claim, "selector_execution", "failed", listOf(reason), observer)
            return retainOwned(
                claim,
                operation,
                listOf(reason),
                observer,
                reviewEvidence(analysis, "extractor_execution")
            )
        }
        emit(claim, "selector_execution", "completed", emptyList(), observer)

        val strictSpanCoordinates = operation.configuration.strictSpanCoordinates
        val parsed = try {
            SmsExtractorValidator.validate(
                raw,
                evidence.body,
                profile.rawOutputByteLimit,
                strictSpanCoordinates
            )
        } catch (error: SmsExtractorValidationException) {
            val partial = SmsExtractorValidator.collectGroundedFields(
                raw,
                evidence.body,
                operation.configuration.primaryCurrency,
                operation.configuration.enabledProfiles,
                profile.rawOutputByteLimit,
                strictSpanCoordinates
            )
            recordAttempt(
                claim,
                profile,
                request.payload(),
                runtimeResult,
                null,
                startedAt,
                error.reasonCode
            )
            emit(claim, "selector_validation", "failed", listOf(error.reasonCode), observer)
            return retainOwned(
                claim,
                operation,
                listOf(error.reasonCode),
                observer,
                reviewEvidence(analysis, "extractor_validation", partial = partial)
            )
        }
        val normalized = try {
            (parsed as? SmsExtractorResult.Posted)?.let {
                SmsExtractorNormalizer.normalize(
                    posted = it,
                    primaryCurrency = operation.configuration.primaryCurrency,
                    enabledProfiles = operation.configuration.enabledProfiles,
                    source = evidence.body
                )
            }
        } catch (error: SmsExtractorValidationException) {
            val partial = SmsExtractorValidator.collectGroundedFields(
                raw,
                evidence.body,
                operation.configuration.primaryCurrency,
                operation.configuration.enabledProfiles,
                profile.rawOutputByteLimit,
                strictSpanCoordinates
            )
            recordAttempt(
                claim,
                profile,
                request.payload(),
                runtimeResult,
                null,
                startedAt,
                error.reasonCode
            )
            emit(claim, "selector_validation", "failed", listOf(error.reasonCode), observer)
            return retainOwned(
                claim,
                operation,
                listOf(error.reasonCode),
                observer,
                reviewEvidence(analysis, "normalization", partial = partial)
            )
        }
        recordAttempt(
            claim,
            profile,
            request.payload(),
            runtimeResult,
            SmsProcessingJson.validated(parsed),
            startedAt
        )
        store.transition(claim, "selector_running", "selector_recorded", System.currentTimeMillis())
        emit(claim, "selector_validation", "completed", emptyList(), observer)
        store.transition(claim, "selector_recorded", "validated", System.currentTimeMillis())
        claim = store.heartbeat(claim, System.currentTimeMillis())
        return when (parsed) {
            SmsExtractorResult.None -> settleNotPosted(claim, operation, observer)
            SmsExtractorResult.Abstain -> settleAbstain(claim, operation, analysis, observer)
            is SmsExtractorResult.Posted -> settlePosted(
                claim,
                operation,
                analysis,
                evidence,
                requireNotNull(normalized),
                observer
            )
        }
    }

    private suspend fun runExtractor(
        preferredLease: SlmLease?,
        model: SlmModelSpec,
        request: DirectSmsExtractorRequest
    ): DirectCandidateSelectorResult = try {
        if (preferredLease != null) {
            extractor.extract(preferredLease, request)
        } else {
            runtime.withLease(SlmRuntimeOwner.SMS_WORKER, model) { extractor.extract(it, request) }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        DirectCandidateSelectorResult(null, "failed", "runtime_failure", model, null, null)
    }

    private suspend fun settlePrefilterExcluded(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        prefilter: SmsPrefilter.Result,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome {
        val reasons = listOf(prefilter.traceReasonCode, "tombstoned_excluded").distinct().sorted()
        val now = System.currentTimeMillis()
        emit(claim, "prefilter", "completed", reasons, observer)
        store.recordReconstruction(
            claim = claim,
            semanticResultJson = SmsProcessingJson.result(
                status = "tombstoned_excluded",
                decision = null,
                semantic = null,
                operation = operation,
                account = null,
                duplicate = null,
                gate = null,
                reasons = reasons
            ),
            now = now,
            contractVersion = SmsContractAssets.PROCESSING_RESULT_CONTRACT,
            recognitionDecision = "tombstoned_excluded",
            transactionFingerprint = null
        )
        store.transition(claim, "claimed", "reconstructed", now)
        emit(claim, "settlement", "completed", reasons, observer)
        store.settleDiscarded(
            claim = claim,
            reason = prefilter.traceReasonCode,
            now = now,
            retentionState = SmsProcessingStore.RETENTION_TOMBSTONED_EXCLUDED
        )
        return SmsProcessingOutcome.TerminallyDiscarded(
            operation.operationId,
            prefilter.traceReasonCode
        )
    }

    private suspend fun settleNotPosted(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome {
        val reasons = listOf("extractor_none", "tombstoned_none").distinct().sorted()
        val accountReason = "account_resolution_unresolved"
        val gate = SmsProcessingJson.gate(false, accountReason, "clear")
        val account = SmsProcessingJson.account(GroundedAccountResolution.Missing, "")
        val duplicate = SmsProcessingJson.duplicate(
            "clear",
            operation.configuration.sourceId,
            operation.stableEventId,
            SmsProcessingStore.sha256("not-posted")
        )
        recordResult(
            claim,
            operation,
            "none",
            "tombstoned_none",
            null,
            account,
            duplicate,
            gate,
            reasons
        )
        store.recordGateDecision(
            claim,
            "not_posted",
            "persistence_not_posted",
            SmsProcessingJson.checksJson(false, accountReason, "clear"),
            CanonicalAndroidJson.stringify(account),
            "automatic",
            System.currentTimeMillis()
        )
        emit(claim, "persistence_gate", "completed", reasons, observer)
        emit(claim, "settlement", "completed", reasons, observer)
        store.settleDiscarded(
            claim = claim,
            reason = "extractor_none",
            now = System.currentTimeMillis(),
            retentionState = SmsProcessingStore.RETENTION_TOMBSTONED_NONE
        )
        return SmsProcessingOutcome.TerminallyDiscarded(operation.operationId, "extractor_none")
    }

    private suspend fun settleAbstain(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        analysis: SmsAnalysis,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome {
        val reasons = listOf("extractor_abstained")
        recordResult(claim, operation, "abstain", "review", null, null, null, null, reasons)
        return retainOwned(
            claim,
            operation,
            reasons,
            observer,
            reviewEvidence(analysis, "extractor_validation")
        )
    }

    private suspend fun settlePosted(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        analysis: SmsAnalysis,
        evidence: SmsSourceEvidence,
        normalized: NormalizedSmsExtraction,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome {
        val resolution = accountResolver.resolveOrCreate(
            sourceGroundedAlias = normalized.accountReference,
            senderOrAppHint = evidence.sender,
            sourceChannel = evidence.sourceChannel,
            sourceAppPackage = evidence.sourceAppPackage,
            sourceAppDisplayName = evidence.sourceAppDisplayName
        )
        emit(
            claim,
            "account_resolution",
            "completed",
            SmsProcessingJson.accountReasons(resolution),
            observer
        )
        val accountId = (resolution as? GroundedAccountResolution.UniquelyResolved)?.accountId
        val fingerprint = SmsProcessingStore.sha256(
            "${normalized.minorUnits}\u0000${normalized.currency}\u0000${normalized.direction}\u0000" +
                "${accountId.orEmpty()}\u0000${operation.configuration.receivedTimestampEpochMs}"
        )
        val mergeDecision = if (accountId != null) {
            store.evaluateCrossSourceMerge(
                sourceId = operation.configuration.sourceId,
                amountMinorUnits = normalized.minorUnits,
                currency = normalized.currency,
                direction = normalized.direction,
                counterparty = normalized.counterparty,
                accountId = accountId,
                occurredAtEpochMs = operation.configuration.receivedTimestampEpochMs,
                referenceIds = analysis.referenceIds.map { it.value }.toSet(),
                embeddedTimestampsEpochMs = analysis.embeddedTimestamps.mapNotNull { it.epochMs }
            )
        } else {
            CrossSourceMerger.Decision.Distinct
        }
        val matches = store.duplicateMatchCounts(
            operationId = operation.operationId,
            sourceId = operation.configuration.sourceId,
            stableEventId = operation.stableEventId,
            transactionFingerprint = fingerprint,
            accountId = accountId,
            direction = normalized.direction,
            minorUnits = normalized.minorUnits,
            currency = normalized.currency,
            primaryCurrency = operation.configuration.primaryCurrency,
            occurredAtEpochMs = operation.configuration.receivedTimestampEpochMs,
            duplicateWindowMs = SmsContractAssets.DUPLICATE_WINDOW_MS
        )
        val duplicateStatus = when {
            matches.persistedSourceEvents > 0 -> "already_persisted"
            mergeDecision is CrossSourceMerger.Decision.SameSourcePossibleDuplicate -> "possible_duplicate"
            mergeDecision is CrossSourceMerger.Decision.AmbiguousReview -> "possible_delayed_duplicate"
            mergeDecision is CrossSourceMerger.Decision.AutoMerge -> "clear"
            matches.matchingTransactionFingerprints > 0 || matches.windowDuplicateMatches > 0 ->
                "possible_duplicate"
            else -> "clear"
        }
        val accountReasons = SmsProcessingJson.accountReasons(resolution)
        val reasons = buildList {
            addAll(accountReasons)
            when (duplicateStatus) {
                "already_persisted" -> add("duplicate_already_persisted")
                "possible_delayed_duplicate" -> add("possible_delayed_duplicate")
                "clear" -> Unit
                else -> add("duplicate_possible")
            }
        }.distinct().sorted()
        val accountJson = SmsProcessingJson.account(resolution, normalized.accountReference)
        val duplicateJson = SmsProcessingJson.duplicate(
            duplicateStatus,
            operation.configuration.sourceId,
            operation.stableEventId,
            fingerprint
        )
        val accountReason = accountReasons.firstOrNull()
        val gate = SmsProcessingJson.gate(true, accountReason, duplicateStatus)
        if (gate.getString("result") != "eligible" || accountId == null) {
            recordResult(
                claim,
                operation,
                "posted",
                "review",
                SmsProcessingJson.semantic(normalized),
                accountJson,
                duplicateJson,
                gate,
                reasons,
                fingerprint
            )
            emit(claim, "reconstruction", "completed", emptyList(), observer)
            store.recordGateDecision(
                claim,
                gate.getString("result"),
                gate.getString("primary_reason"),
                SmsProcessingJson.checksJson(true, accountReason, duplicateStatus),
                CanonicalAndroidJson.stringify(accountJson),
                "automatic",
                System.currentTimeMillis()
            )
            emit(claim, "persistence_gate", "completed", reasons, observer)
            return retainOwned(
                claim,
                operation,
                reasons,
                observer,
                reviewEvidence(analysis, "duplicate_assessment", normalized = normalized)
            )
        }

        val resultJson = SmsProcessingJson.result(
            "eligible",
            "posted",
            SmsProcessingJson.semantic(normalized),
            operation,
            accountJson,
            duplicateJson,
            gate,
            emptyList()
        )
        emit(claim, "reconstruction", "completed", emptyList(), observer)
        emit(claim, "persistence_gate", "completed", emptyList(), observer)
        emit(claim, "settlement", "running", emptyList(), observer)
        val txInput = SmsAutomaticTransactionInput(
            amountMinorUnits = normalized.minorUnits,
            currency = normalized.currency,
            direction = normalized.direction,
            counterparty = normalized.counterparty,
            accountId = accountId,
            occurredAtEpochMs = operation.configuration.receivedTimestampEpochMs,
            timestampProvenance = operation.configuration.receivedTimestampProvenance,
            modelIdentifier = requireNotNull(operation.configuration.modelIdentifier),
            primaryCurrency = operation.configuration.primaryCurrency,
            processingResultJson = resultJson,
            transactionFingerprint = fingerprint,
            checksJson = SmsProcessingJson.checksJson(true, null, "clear"),
            accountResolutionJson = CanonicalAndroidJson.stringify(accountJson)
        )
        return try {
            if (mergeDecision is CrossSourceMerger.Decision.AutoMerge) {
                val receipt = store.mergeIntoExistingTransaction(
                    claim = claim,
                    targetTransactionId = mergeDecision.targetTransactionId,
                    linkReason = mergeDecision.linkReason,
                    input = txInput,
                    upgradeAccount = mergeDecision.upgradeAccount,
                    enrichCounterparty = mergeDecision.enrichCounterparty,
                    now = System.currentTimeMillis()
                )
                return SmsProcessingOutcome.Persisted(
                    operation.operationId,
                    listOf(receipt.transactionId),
                    alreadyCommitted = true
                )
            }
            val receipt = store.persistEligibleTransaction(
                claim,
                txInput,
                System.currentTimeMillis()
            )
            SmsProcessingOutcome.Persisted(
                operation.operationId,
                listOf(receipt.transactionId),
                alreadyCommitted = false
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SmsAutomaticDuplicateWindowConflict) {
            settlePersistenceFailure(
                claim,
                operation,
                analysis,
                normalized,
                accountJson,
                SmsProcessingJson.duplicate(
                    "possible_duplicate",
                    operation.configuration.sourceId,
                    operation.stableEventId,
                    fingerprint
                ),
                fingerprint,
                "duplicate_possible",
                observer
            )
        } catch (_: SmsAutomaticPersistenceConflict) {
            settlePersistenceFailure(
                claim,
                operation,
                analysis,
                normalized,
                accountJson,
                SmsProcessingJson.duplicate(
                    "already_persisted",
                    operation.configuration.sourceId,
                    operation.stableEventId,
                    fingerprint
                ),
                fingerprint,
                "duplicate_already_persisted",
                observer
            )
        } catch (_: Exception) {
            settlePersistenceFailure(
                claim,
                operation,
                analysis,
                normalized,
                accountJson,
                duplicateJson,
                fingerprint,
                "persistence_atomic_write_failed",
                observer
            )
        }
    }

    private suspend fun settlePersistenceFailure(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        analysis: SmsAnalysis,
        normalized: NormalizedSmsExtraction,
        accountJson: JSONObject,
        duplicateJson: JSONObject,
        fingerprint: String,
        reason: String,
        observer: SmsProcessingObserver
    ): SmsProcessingOutcome {
        val gate = SmsProcessingJson.persistenceFailureGate(reason)
        recordResult(
            claim,
            operation,
            "posted",
            "review",
            SmsProcessingJson.semantic(normalized),
            accountJson,
            duplicateJson,
            gate,
            listOf(reason),
            fingerprint
        )
        store.recordGateDecision(
            claim,
            "review_required",
            reason,
            SmsProcessingJson.persistenceFailureChecksJson(reason),
            CanonicalAndroidJson.stringify(accountJson),
            "automatic",
            System.currentTimeMillis()
        )
        return retainOwned(
            claim,
            operation,
            listOf(reason),
            observer,
            reviewEvidence(analysis, "persistence_gate", normalized = normalized)
        )
    }

    private suspend fun recordResult(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        decision: String?,
        status: String,
        semantic: JSONObject?,
        account: JSONObject?,
        duplicate: JSONObject?,
        gate: JSONObject?,
        reasons: List<String>,
        fingerprint: String? = null
    ) {
        store.recordReconstruction(
            claim,
            SmsProcessingJson.result(
                status,
                decision,
                semantic,
                operation,
                account,
                duplicate,
                gate,
                reasons
            ),
            System.currentTimeMillis(),
            contractVersion = SmsContractAssets.PROCESSING_RESULT_CONTRACT,
            recognitionDecision = decision ?: status,
            transactionFingerprint = fingerprint
        )
        store.transition(claim, "validated", "reconstructed", System.currentTimeMillis())
    }

    private suspend fun recordAttempt(
        claim: SmsOperationClaim,
        profile: CandidateSelectorRuntimeProfile,
        requestJson: String,
        result: DirectCandidateSelectorResult,
        validated: String?,
        startedAt: Long,
        overrideError: String? = null
    ) = store.recordSelectorAttempt(
        claim = claim,
        runtimeProfileJson = CanonicalAndroidJson.stringify(
            JSONObject()
                .put("generation_mode", profile.generationMode)
                .put("decoding", profile.decoding)
                .put("answer_token_limit", profile.answerTokenLimit)
                .put("raw_output_utf8_byte_limit", profile.rawOutputByteLimit)
                .put("parser_deadline_ms", profile.deadlineMs)
        ),
        requestJson = requestJson,
        rawOutput = result.rawOutput,
        completion = if (overrideError == null) result.completion else "invalid",
        validatedSelectionJson = validated,
        safeErrorCode = overrideError ?: result.safeErrorCode,
        startedAt = startedAt,
        completedAt = System.currentTimeMillis()
    )

    private fun reviewEvidence(
        analysis: SmsAnalysis,
        furthestStage: String,
        normalized: NormalizedSmsExtraction? = null,
        partial: List<SmsPartialFieldEvidence> = emptyList()
    ): SmsReviewV2Evidence = SmsReviewV2Evidence(
        furthestStage = furthestStage,
        analyzerSuggestionsJson = CanonicalAndroidJson.stringify(
            SmsProcessingJson.reviewAnalyzerSuggestions(analysis)
        ),
        fieldEvidenceJson = CanonicalAndroidJson.stringify(
            SmsProcessingJson.fieldEvidence(analysis, normalized, partial)
        )
    )

    private fun resolveCurrentModel(): SlmModelSpec? {
        val device = deviceCapabilities.assessDevice()
        val tier = resolveActiveSlmTier(context, modelStorage.modelDirectory, device) ?: return null
        val file = modelStorage.modelFile(tier.modelFile)
        if (!file.isFile || file.length() <= 0L) return null
        return SlmModelSpec(
            tier.id,
            file.canonicalPath,
            "${tier.modelFile}:${file.length()}:${file.lastModified()}",
            3072,
            0,
            0,
            device.cpu?.hasFp16 ?: false
        )
    }

    private fun identityFor(model: SlmModelSpec?): SmsModelIdentity {
        if (model == null) return SmsModelIdentity(false, null, null)
        val file = File(model.modelPath)
        if (!file.isFile || file.length() <= 0L) {
            return SmsModelIdentity(false, model.modelId, null)
        }
        return runCatching {
            val canonical = file.canonicalFile
            val key = ModelDigestCacheKey(
                canonicalPath = canonical.path,
                length = canonical.length(),
                lastModified = canonical.lastModified()
            )
            val cached = synchronized(modelDigestCache) { modelDigestCache[key] }
            val sha256 = cached ?: sha256File(canonical).also { computed ->
                synchronized(modelDigestCache) {
                    modelDigestCache[key] = computed
                }
            }
            SmsModelIdentity(true, model.modelId, sha256)
        }.getOrElse { SmsModelIdentity(false, model.modelId, null) }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun kotlinx.coroutines.CoroutineScope.launchHeartbeat(
        claim: SmsOperationClaim
    ): Job = launch {
        var current = claim
        while (isActive) {
            delay(SmsProcessingStore.CLAIM_HEARTBEAT_MS)
            try {
                current = store.heartbeat(current, System.currentTimeMillis())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                // Operation settled or ownership was lost concurrently; stop ticking.
                break
            }
        }
    }

    private suspend fun emit(
        claim: SmsOperationClaim,
        stage: String,
        status: String,
        reasons: List<String>,
        observer: SmsProcessingObserver
    ) {
        val safeReasons = reasons.distinct().sorted()
        val receipt = store.appendTrace(
            claim,
            stage,
            status,
            safeReasons,
            null,
            System.currentTimeMillis()
        )
        runCatching {
            observer.onEvent(
                SmsProcessingObserverEvent(
                    claim.operationId,
                    receipt.sequence,
                    stage,
                    status,
                    safeReasons
                )
            )
        }
    }

    private fun emitTransient(
        operationId: String,
        observer: SmsProcessingObserver,
        transient: SmsProcessingTransientEvent
    ) {
        runCatching {
            observer.onEvent(
                SmsProcessingObserverEvent(
                    operationId,
                    -1,
                    "selector_execution",
                    "running",
                    emptyList(),
                    transient
                )
            )
        }
    }

    private suspend fun retainOwned(
        claim: SmsOperationClaim,
        operation: SmsOperationSnapshot,
        reasons: List<String>,
        observer: SmsProcessingObserver,
        evidence: SmsReviewV2Evidence
    ): SmsProcessingOutcome {
        val safe = reasons.ifEmpty { listOf("persistence_triage_requires_review") }
            .distinct().sorted()
        emit(claim, "settlement", "retained", safe, observer)
        val reviewId = store.retainForReview(
            claim,
            safe,
            System.currentTimeMillis(),
            evidence
        )
        return SmsProcessingOutcome.RetainedForReview(operation.operationId, reviewId, safe)
    }

    private suspend fun retainWithoutClaim(
        operation: SmsOperationSnapshot,
        reasons: List<String>
    ): SmsProcessingOutcome {
        settledOutcome(operation)?.let { return it }
        val reason = reasons.firstOrNull() ?: "operation_interrupted"
        val reviewId = store.retainUnownedForReview(
            operation.operationId,
            reason,
            System.currentTimeMillis()
        )
        return if (reviewId != null) {
            SmsProcessingOutcome.RetainedForReview(operation.operationId, reviewId, reasons)
        } else {
            SmsProcessingOutcome.RetryableFailure(
                operation.operationId,
                null,
                reason,
                "foreground_or_model_availability"
            )
        }
    }

    private suspend fun settledOutcome(operation: SmsOperationSnapshot): SmsProcessingOutcome? {
        val settled = store.settledReceipt(operation.operationId) ?: return null
        return when (settled.first) {
            "discarded" -> SmsProcessingOutcome.TerminallyDiscarded(
                operation.operationId,
                "already_discarded"
            )
            "persisted" -> {
                val ids = runCatching {
                    val values = JSONObject(settled.second ?: "{}").getJSONArray("transaction_ids")
                    (0 until values.length()).map(values::getString)
                }.getOrDefault(emptyList())
                SmsProcessingOutcome.Persisted(operation.operationId, ids, true)
            }
            "retain_review" -> SmsProcessingOutcome.RetainedForReview(
                operation.operationId,
                store.reviewCaseIdForOperation(operation.operationId) ?: return null,
                listOf("persistence_triage_requires_review")
            )
            else -> null
        }
    }

    private class LiveTokenRelay(
        private val operationId: String,
        private val observer: SmsProcessingObserver
    ) {
        private val cumulative = StringBuilder()

        @Synchronized
        fun onToken(delta: String) {
            cumulative.append(delta)
            runCatching {
                observer.onEvent(
                    SmsProcessingObserverEvent(
                        operationId = operationId,
                        sequence = -1,
                        stage = "selector_execution",
                        status = "running",
                        reasonCodes = emptyList(),
                        transient = SmsProcessingTransientEvent.DecodedToken(
                            delta = delta,
                            cumulativeStructuredOutput = cumulative.toString()
                        )
                    )
                )
            }
        }
    }
}
