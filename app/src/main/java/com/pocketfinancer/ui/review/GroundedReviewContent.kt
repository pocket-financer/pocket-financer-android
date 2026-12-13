package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import com.pocketfinancer.data.repository.DuplicateWindowTransactionSummary
import com.pocketfinancer.data.repository.SmsFieldCorrection
import com.pocketfinancer.data.repository.SmsFieldGroundingClassification
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.data.repository.SmsReviewGrounding
import com.pocketfinancer.data.repository.SmsReviewRetainedEvidence
import com.pocketfinancer.data.repository.SmsReviewSourceSpan
import com.pocketfinancer.ui.common.CurrencyFormatter
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

internal enum class ReviewAccountMode {
    EXISTING,
    CREATE_NEW
}

@Composable
internal fun GroundedReviewContent(
    details: SmsReviewDetails,
    state: ReviewUiState,
    padding: PaddingValues,
    viewModel: ReviewViewModel
) {
    GroundedReviewBody(
        details = details,
        loading = state.loading,
        error = state.error,
        padding = padding,
        onResolveGrounded = viewModel::resolveGrounded,
        onMergeIntoTransaction = viewModel::mergeDuplicateReviewCase,
        onRetry = { viewModel.resolve(SmsReviewAction.RETRY, retryConfiguration = "current") },
        onLookupMatchingAccounts = viewModel::matchingAccountIds,
        onLookupDuplicates = { accountId, direction, minorUnits, currency, occurredAt ->
            viewModel.matchingDuplicatesInWindow(
                accountId = accountId,
                direction = direction,
                minorUnits = minorUnits,
                currency = currency,
                occurredAtEpochMs = occurredAt,
                excludeSourceId = details.source.id,
                excludeOperationId = details.operation.id
            )
        }
    )
}

@Composable
internal fun GroundedReviewBody(
    details: SmsReviewDetails,
    loading: Boolean,
    error: String?,
    padding: PaddingValues = PaddingValues(0.dp),
    onResolveGrounded: (SmsReviewAction, List<SmsFieldCorrection>) -> Unit,
    onRetry: () -> Unit,
    onMergeIntoTransaction: (targetTransactionId: String) -> Unit = {},
    onLookupMatchingAccounts: suspend (String) -> List<String> = { emptyList() },
    onLookupDuplicates: suspend (
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long
    ) -> List<DuplicateWindowTransactionSummary> = { _, _, _, _, _ -> emptyList() }
) {
    val colors = PocketFinancerTheme.colors
    val reason = remember(details.reviewCase.reasonCodesJson) {
        reviewReasonSummary(details.reviewCase.reasonCodesJson)
    }
    var draft by remember(details.reviewCase.revision, details.reviewCase.draftJson) {
        mutableStateOf(
            GroundedEditorEngine.seedForReview(
                details = details,
                reasonSummary = reason
            )
        )
    }
    var showProcessingDetails by remember(details.reviewCase.revision) { mutableStateOf(false) }

    val domainAccounts = remember(details.accounts) {
        details.accounts.map { entity ->
            Account(id = entity.id, name = entity.name, bank = entity.bank, type = entity.type)
        }
    }

    val normalizedAccountRef = remember(draft.accountTokenIndices, draft.sourceText) {
        draft.spanFor(GroundedField.ACCOUNT)?.text?.let(SmsReviewGrounding::normalizeAccount)
            ?.takeIf(String::isNotBlank)
    }
    var matchingAccountIds by remember(details.reviewCase.revision, details.accounts) {
        mutableStateOf(fallbackMatchingAccountIds(normalizedAccountRef, details))
    }
    var liveDuplicateMatches by remember(details.reviewCase.revision) {
        mutableStateOf(details.duplicateMatches)
    }

    LaunchedEffect(normalizedAccountRef, details.accounts) {
        val reference = normalizedAccountRef
        if (reference.isNullOrBlank()) {
            matchingAccountIds = emptyList()
            return@LaunchedEffect
        }
        val lookedUp = onLookupMatchingAccounts(reference)
        val resolved = if (lookedUp.isNotEmpty()) {
            lookedUp
        } else {
            fallbackMatchingAccountIds(reference, details)
        }
        matchingAccountIds = resolved
        if (resolved.size == 1 && draft.selectedAccountId != resolved.single()) {
            draft = draft.copy(selectedAccountId = resolved.single())
        } else if (resolved.size > 1 && draft.selectedAccountId !in resolved) {
            draft = draft.copy(selectedAccountId = null)
        }
    }

    val receiptTimestampEpochMs = details.retainedEvidence?.receiptTimestampEpochMs
        ?: details.groundedProposal?.receiptTimestampEpochMs
        ?: details.reviewCase.createdAt

    LaunchedEffect(
        draft.selectedAccountId,
        draft.direction,
        draft.amountTokenIndices,
        draft.manualAmount,
        draft.currencyCode
    ) {
        val accountId = draft.selectedAccountId?.takeIf(String::isNotBlank)
        val directionWire = when (draft.direction) {
            TransactionType.CREDIT -> "credit"
            TransactionType.DEBIT -> "debit"
            null -> null
        }
        val minorUnits = draft.resolvedAmountMinorUnits()
        if (accountId != null && directionWire != null && minorUnits != null && minorUnits > 0L) {
            liveDuplicateMatches = onLookupDuplicates(
                accountId,
                directionWire,
                minorUnits,
                draft.currencyCode,
                receiptTimestampEpochMs
            )
        } else if (accountId == null) {
            liveDuplicateMatches = details.duplicateMatches
        }
    }

    val reasonCodes = remember(details.reviewCase.reasonCodesJson) {
        parseReviewReasonCodes(details.reviewCase.reasonCodesJson)
    }
    val duplicateBlocked = details.groundedProposal?.duplicateStatus == "already_persisted" ||
        reasonCodes.any { it == "duplicate_already_persisted" || it == "already_persisted" }
    val isPossibleDuplicate = !duplicateBlocked && (
        details.groundedProposal?.duplicateStatus == "possible_duplicate" ||
            reasonCodes.any { it == "possible_duplicate" || it == "duplicate_possible" } ||
            details.windowDuplicateMatchCount > 0 ||
            liveDuplicateMatches.isNotEmpty()
        )
    val isAmbiguousAccount = matchingAccountIds.size > 1 ||
        details.groundedProposal?.accountStatus == "ambiguous" ||
        reasonCodes.contains("account_ambiguous")
    val ambiguousAccounts = remember(matchingAccountIds, details.accounts) {
        val candidateIds = matchingAccountIds.toSet()
        if (candidateIds.isNotEmpty()) {
            details.accounts.filter { it.id in candidateIds }
        } else {
            details.accounts
        }
    }
    val accountBlocked = isAmbiguousAccount &&
        ambiguousAccounts.isNotEmpty() &&
        draft.selectedAccountId.isNullOrBlank()
    val canConfirm = draft.canSubmitReview() && !duplicateBlocked && !accountBlocked

    UnifiedGroundedEditorContent(
        draft = draft,
        accounts = domainAccounts,
        isBusy = loading,
        errorMessage = error ?: when {
            duplicateBlocked -> "This source event was already saved. Confirmation is blocked."
            accountBlocked -> "More than one owned account matches this evidence. Choose an account above."
            else -> null
        },
        secondaryActionLabel = if (isPossibleDuplicate) "Dismiss as duplicate" else "Not a Transaction",
        primaryActionLabel = if (isPossibleDuplicate) "Save as Separate" else "Save Grounded Entry",
        canSubmit = canConfirm,
        onDraftChange = { draft = it },
        onSecondaryAction = {
            onResolveGrounded(SmsReviewAction.REJECT, emptyList())
        },
        onPrimaryAction = {
            val corrections = GroundedEditorEngine.toReviewFieldCorrections(draft)
            onResolveGrounded(SmsReviewAction.CORRECT, corrections)
        },
        showHeaderClose = false,
        primaryActionTestTag = "review_confirm_button",
        extraBannerContent = {
            if (duplicateBlocked) {
                DuplicateBlockedBanner()
            } else if (isPossibleDuplicate) {
                PossibleDuplicateBanner(
                    matches = liveDuplicateMatches,
                    fallbackCurrency = draft.currencyCode,
                    isBusy = loading,
                    onMergeIntoTransaction = onMergeIntoTransaction
                )
            }
            if (isAmbiguousAccount && ambiguousAccounts.isNotEmpty()) {
                AmbiguousAccountBanner(
                    accountReference = normalizedAccountRef,
                    ambiguousAccounts = ambiguousAccounts,
                    selectedAccountId = draft.selectedAccountId,
                    onSelectAccount = { accountId ->
                        draft = draft.copy(selectedAccountId = accountId)
                    }
                )
            }
        },
        extraFooterContent = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReviewSecondaryPill(
                        label = "Save draft",
                        enabled = !loading,
                        onClick = {
                            val corrections = GroundedEditorEngine.toReviewFieldCorrections(draft)
                            onResolveGrounded(SmsReviewAction.SAVE_DRAFT, corrections)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("review-save-draft")
                    )
                    ReviewSecondaryPill(
                        label = "Retry extraction",
                        enabled = !loading,
                        onClick = onRetry,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("review-retry-extraction")
                    )
                }

                val retained = details.retainedEvidence
                if (retained != null) {
                    Text(
                        text = if (showProcessingDetails) "Hide processing details" else "Show processing details",
                        color = colors.inkMuted,
                        style = AppTypography.timestamp,
                        modifier = Modifier
                            .clickable(role = Role.Button) {
                                showProcessingDetails = !showProcessingDetails
                            }
                            .padding(vertical = 4.dp)
                    )
                    if (showProcessingDetails) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.surfaceRecessed,
                            shape = RoundedCornerShape(DirectionBRadii.row),
                            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Processing reached: ${retained.furthestStage.replace('_', ' ')}",
                                    color = colors.inkPrimary,
                                    style = AppTypography.timestamp
                                )
                                retained.analyzerSuggestions
                                    .distinctBy { it.kind to it.summary }
                                    .forEach { hint ->
                                        Text(
                                            text = "${hint.kind.replaceFirstChar(Char::uppercase)}: ${hint.summary}",
                                            color = colors.inkMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                            }
                        }
                    }
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
    )
}

@Composable
private fun DuplicateBlockedBanner() {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_duplicate_blocked_banner"),
        color = colors.vermilionSoft.compositeOver(colors.surface),
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.vermilion.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Already saved",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.vermilion
            )
            Text(
                text = "This source event was already saved as a transaction. Confirmation is blocked.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary
            )
        }
    }
}

@Composable
private fun PossibleDuplicateBanner(
    matches: List<DuplicateWindowTransactionSummary>,
    fallbackCurrency: String,
    isBusy: Boolean = false,
    onMergeIntoTransaction: (targetTransactionId: String) -> Unit = {}
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_duplicate_warning_banner"),
        color = colors.amberSoft.compositeOver(colors.surface),
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.amber.copy(alpha = 0.5f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Possible cross-source or delayed duplicate",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.amber
            )
            Text(
                text = "A similar transaction was already saved. Merge both alerts into that entry, or choose Save as Separate below.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary
            )
            if (matches.isNotEmpty()) {
                HorizontalDivider(
                    thickness = DirectionBRadii.hairline,
                    color = colors.amber.copy(alpha = 0.3f)
                )
                Text(
                    text = "Matching recent transaction${if (matches.size == 1) "" else "s"}",
                    style = AppTypography.eyebrowBold,
                    color = colors.inkMuted
                )
                matches.forEach { match ->
                    Surface(
                        color = colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.chip),
                        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = match.merchant,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.inkPrimary
                                    )
                                    val timeText = DateFormat.getTimeInstance(DateFormat.SHORT)
                                        .format(Date(match.occurredAtEpochMs))
                                    Text(
                                        text = "${match.direction.replaceFirstChar(Char::uppercase)} · " +
                                            "${match.accountLabel ?: "Local account"} · $timeText",
                                        style = AppTypography.timestamp,
                                        color = colors.inkMuted
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                val formatted = if (match.amountMinorUnits != null && !match.currencyCode.isNullOrBlank()) {
                                    CurrencyFormatter.formatMinorUnits(
                                        minorUnits = match.amountMinorUnits!!,
                                        currencyCode = match.currencyCode,
                                        fallbackCurrency = fallbackCurrency
                                    )
                                } else {
                                    CurrencyFormatter.formatAmount(
                                        amount = match.legacyAmount,
                                        currencyCode = match.currencyCode ?: fallbackCurrency,
                                        fallbackCurrency = fallbackCurrency
                                    )
                                }
                                Text(
                                    text = formatted,
                                    style = AppTypography.amountCompact,
                                    color = colors.inkPrimary
                                )
                            }
                            OutlinedButton(
                                onClick = { onMergeIntoTransaction(match.transactionId) },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("review_merge_duplicate_${match.transactionId}"),
                                shape = RoundedCornerShape(DirectionBRadii.chip),
                                border = BorderStroke(DirectionBRadii.hairline, colors.inkPrimary),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = colors.inkPrimary
                                )
                            ) {
                                Text(
                                    text = "Same Transaction (Merge)",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AmbiguousAccountBanner(
    accountReference: String?,
    ambiguousAccounts: List<AccountEntity>,
    selectedAccountId: String?,
    onSelectAccount: (String) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_account_ambiguous_banner"),
        color = colors.amberSoft.compositeOver(colors.surface),
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.amber.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Multiple local accounts matched ${accountReference ?: "this reference"}.",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.amber
            )
            Text(
                text = "Choose which account owns this transaction to unblock confirmation.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary
            )
            ambiguousAccounts.forEach { account ->
                val isSelected = selectedAccountId == account.id
                OutlinedButton(
                    onClick = { onSelectAccount(account.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_ambiguous_account_${account.id}"),
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(
                        DirectionBRadii.hairline,
                        if (isSelected) colors.vermilion else colors.ruleStrong
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isSelected) {
                            colors.vermilionSoft.compositeOver(colors.surface)
                        } else {
                            colors.surface
                        },
                        contentColor = colors.inkPrimary
                    )
                ) {
                    Text(
                        text = if (isSelected) {
                            "Selected: ${account.name} (${account.bank})"
                        } else {
                            "${account.name} (${account.bank})"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewSecondaryPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Text(
            text = label,
            color = colors.inkMuted,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
        )
    }
}

internal fun formatReviewAmount(minorUnits: Long?, currency: String): String {
    val amount = minorUnits ?: return "Amount: Unassigned"
    val scale = CurrencyScaleRegistry.scale(currency) ?: return "Amount: Unassigned"
    val decimal = BigDecimal.valueOf(amount).movePointLeft(scale).setScale(scale)
    return "Amount: ${currency.uppercase(Locale.ROOT)} ${decimal.toPlainString()}"
}

internal fun reasonSummary(details: SmsReviewDetails): String =
    reviewReasonSummary(details.reviewCase.reasonCodesJson)

internal data class AutomaticReviewWorking(
    val amountMinorUnits: Long?,
    val currency: String,
    val direction: String?,
    val accountReference: String?,
    val counterparty: String?
)

internal data class AutomaticReviewSeed(
    val working: AutomaticReviewWorking,
    val selections: Map<ReviewField, SmsReviewSourceSpan?>,
    val initialMatchingAccountIds: List<String>,
    val initialAccountMode: ReviewAccountMode,
    val initialSelectedAccountId: String?
)

internal fun automaticReviewSeed(
    details: SmsReviewDetails,
    retained: SmsReviewRetainedEvidence
): AutomaticReviewSeed {
    val proposal = details.groundedProposal
    var working = AutomaticReviewWorking(
        amountMinorUnits = proposal?.amountMinorUnits,
        currency = proposal?.currency ?: retained.primaryCurrency,
        direction = proposal?.direction,
        accountReference = proposal?.accountReference,
        counterparty = proposal?.counterparty
    )
    val selections = mutableMapOf<ReviewField, SmsReviewSourceSpan?>(
        ReviewField.AMOUNT to proposal?.amountSpan,
        ReviewField.DIRECTION to proposal?.directionSpan,
        ReviewField.ACCOUNT to proposal?.accountSpan,
        ReviewField.COUNTERPARTY to proposal?.counterpartySpan
    )
    ReviewField.entries.forEach { field ->
        retained.slmFields[field.wireName]?.let { evidence ->
            if (evidence.validationState == "valid") {
                selections[field] = evidence.sourceSpan
                working = working.fromRetained(field, evidence.normalizedValueJson)
            }
        }
    }
    var draftAccountId: String? = null
    var hasDraftAccountId = false
    details.draftCorrections.forEach { correction ->
        when (correction.field) {
            "amount" -> {
                selections[ReviewField.AMOUNT] = correction.span(details.source.rawMessage)
                working = if (correction.newValueJson == "null") {
                    working.copy(amountMinorUnits = null)
                } else {
                    val value = JSONObject(correction.newValueJson)
                    working.copy(
                        amountMinorUnits = value.optLong("minor_units").takeIf { it > 0 },
                        currency = value.optString("currency", working.currency).uppercase(Locale.ROOT)
                    )
                }
            }
            "direction" -> {
                selections[ReviewField.DIRECTION] = correction.span(details.source.rawMessage)
                working = working.copy(
                    direction = correction.newValueJson.stringLiteral()
                        ?.takeIf { it in setOf("debit", "credit") }
                )
            }
            "account" -> {
                selections[ReviewField.ACCOUNT] = correction.span(details.source.rawMessage)
                working = if (correction.newValueJson == "null") {
                    working.copy(accountReference = null)
                } else {
                    working.copy(
                        accountReference = JSONObject(correction.newValueJson)
                            .optString("reference").takeIf(String::isNotBlank)
                    )
                }
            }
            "account_id" -> {
                hasDraftAccountId = true
                draftAccountId = correction.newValueJson.stringLiteral()
                    ?.takeIf { id -> details.accounts.any { it.id == id } }
            }
            "counterparty" -> {
                selections[ReviewField.COUNTERPARTY] = correction.span(details.source.rawMessage)
                working = working.copy(counterparty = correction.newValueJson.stringLiteral())
            }
        }
    }
    val initialMatches = fallbackMatchingAccountIds(working.accountReference, details)
    val initialSelected = when {
        hasDraftAccountId -> draftAccountId
        initialMatches.size == 1 -> initialMatches.single()
        else -> null
    }
    val reasonCodes = parseReviewReasonCodes(details.reviewCase.reasonCodesJson)
    val isAmbiguous = proposal?.accountStatus == "ambiguous" ||
        reasonCodes.contains("account_ambiguous") ||
        initialMatches.size > 1
    val initialMode = when {
        hasDraftAccountId && draftAccountId == null -> ReviewAccountMode.CREATE_NEW
        initialSelected != null -> ReviewAccountMode.EXISTING
        isAmbiguous && details.accounts.isNotEmpty() -> ReviewAccountMode.EXISTING
        else -> ReviewAccountMode.CREATE_NEW
    }
    return AutomaticReviewSeed(
        working = working,
        selections = selections,
        initialMatchingAccountIds = initialMatches,
        initialAccountMode = initialMode,
        initialSelectedAccountId = initialSelected
    )
}

private fun fallbackMatchingAccountIds(
    accountReference: String?,
    details: SmsReviewDetails
): List<String> {
    details.groundedProposal?.resolvedAccountId?.let { resolvedId ->
        if (details.accounts.any { it.id == resolvedId }) return listOf(resolvedId)
    }
    val normalizedRef = accountReference?.takeIf { it.isNotBlank() } ?: return emptyList()
    return details.accounts
        .filter { SmsReviewGrounding.normalizeAccount(it.name) == normalizedRef }
        .map { it.id }
        .distinct()
        .sorted()
}

internal fun updateAutomaticSelection(
    field: ReviewField,
    span: SmsReviewSourceSpan,
    current: AutomaticReviewWorking
): AutomaticReviewWorking? = runCatching {
    when (field) {
        ReviewField.AMOUNT -> current.copy(
            amountMinorUnits = SmsReviewGrounding.minorUnits(span.text, current.currency)
        )
        ReviewField.DIRECTION -> {
            val supported = SmsReviewGrounding.supportedDirections(span.text)
            require(supported.isNotEmpty())
            val nextDirection = current.direction?.takeIf { it in supported }
                ?: SmsReviewGrounding.inferredDirection(span.text)
                ?: supported.first()
            current.copy(direction = nextDirection)
        }
        ReviewField.ACCOUNT -> current.copy(
            accountReference = SmsReviewGrounding.normalizeAccount(span.text)
                .also { require(it.isNotBlank()) }
        )
        ReviewField.COUNTERPARTY -> current.copy(
            counterparty = SmsReviewGrounding.normalizeText(span.text)
                .also { require(it.isNotBlank()) }
        )
    }
}.getOrNull()

private fun AutomaticReviewWorking.clear(field: ReviewField): AutomaticReviewWorking = when (field) {
    ReviewField.AMOUNT -> copy(amountMinorUnits = null)
    ReviewField.DIRECTION -> copy(direction = null)
    ReviewField.ACCOUNT -> copy(accountReference = null)
    ReviewField.COUNTERPARTY -> copy(counterparty = null)
}

private fun AutomaticReviewWorking.fromRetained(
    field: ReviewField,
    normalizedValueJson: String?
): AutomaticReviewWorking = runCatching {
    when (field) {
        ReviewField.AMOUNT -> {
            val value = JSONObject(requireNotNull(normalizedValueJson))
            copy(
                amountMinorUnits = value.getLong("minor_units"),
                currency = value.getString("currency").uppercase(Locale.ROOT)
            )
        }
        ReviewField.DIRECTION -> copy(
            direction = requireNotNull(normalizedValueJson.stringLiteral())
                .also { require(it in setOf("debit", "credit")) }
        )
        ReviewField.ACCOUNT -> copy(
            accountReference = requireNotNull(normalizedValueJson.stringLiteral())
                .takeIf(String::isNotBlank)
        )
        ReviewField.COUNTERPARTY -> copy(
            counterparty = normalizedValueJson.stringLiteral()?.takeIf(String::isNotBlank)
        )
    }
}.getOrElse { clear(field) }

internal fun automaticReviewCorrections(
    working: AutomaticReviewWorking,
    selections: Map<ReviewField, SmsReviewSourceSpan?>,
    selectedAccountId: String? = null
): List<SmsFieldCorrection> = buildList {
    fun add(
        field: String,
        span: SmsReviewSourceSpan?,
        value: String,
        classification: SmsFieldGroundingClassification =
            SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS
    ) {
        add(
            SmsFieldCorrection(
                field = field,
                classification = classification,
                previousRevisionId = null,
                candidateId = null,
                evidenceJson = span?.let(::spanJson),
                newValueJson = value
            )
        )
    }
    val amountSpan = selections[ReviewField.AMOUNT]
    add(
        "amount",
        amountSpan,
        if (working.amountMinorUnits == null || amountSpan == null) {
            "null"
        } else {
            JSONObject()
                .put("minor_units", working.amountMinorUnits)
                .put("currency", working.currency)
                .toString()
        }
    )
    val directionSpan = selections[ReviewField.DIRECTION]
    add(
        "direction",
        directionSpan,
        working.direction?.let(JSONObject::quote) ?: "null",
        if (directionSpan == null) {
            SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
        } else {
            SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS
        }
    )
    val accountSpan = selections[ReviewField.ACCOUNT]
    if (accountSpan != null && working.accountReference != null) {
        add(
            "account",
            accountSpan,
            JSONObject().put("reference", working.accountReference).toString()
        )
    }
    add(
        "account_id",
        null,
        selectedAccountId?.takeIf { it.isNotBlank() }?.let(JSONObject::quote) ?: "null",
        SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
    )
    val counterpartySpan = selections[ReviewField.COUNTERPARTY]
    add(
        "counterparty",
        counterpartySpan,
        if (counterpartySpan != null && working.counterparty != null) {
            JSONObject.quote(working.counterparty)
        } else {
            "null"
        }
    )
}

private val ReviewField.wireName: String
    get() = name.lowercase(Locale.ROOT)

private fun SmsFieldCorrection.span(source: String): SmsReviewSourceSpan? =
    evidenceJson?.let { json ->
        runCatching {
            val value = JSONObject(json)
            SmsReviewGrounding.span(
                source,
                value.getInt("start_scalar"),
                value.getInt("end_scalar")
            ).also { require(it.text == value.getString("text")) }
        }.getOrNull()
    }

private fun String?.stringLiteral(): String? {
    if (this == null || this == "null") return null
    return runCatching { JSONObject("{\"value\":$this}").getString("value") }.getOrNull()
}

private fun spanJson(span: SmsReviewSourceSpan): String = JSONObject()
    .put("start_scalar", span.startScalar)
    .put("end_scalar", span.endScalar)
    .put("text", span.text)
    .toString()
