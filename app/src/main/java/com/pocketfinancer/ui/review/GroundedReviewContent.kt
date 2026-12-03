package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pocketfinancer.data.db.entity.AccountEntity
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
import com.pocketfinancer.ui.theme.M3_Error
import com.pocketfinancer.ui.theme.M3_ErrorContainer
import com.pocketfinancer.ui.theme.M3_OnErrorContainer
import com.pocketfinancer.ui.theme.M3_OnSurface
import com.pocketfinancer.ui.theme.M3_OnSurfaceVariant
import com.pocketfinancer.ui.theme.M3_OutlineVariant
import com.pocketfinancer.ui.theme.M3_Primary
import com.pocketfinancer.ui.theme.M3_SurfaceContainerLow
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
    onLookupMatchingAccounts: suspend (String) -> List<String> = { emptyList() },
    onLookupDuplicates: suspend (
        accountId: String,
        direction: String,
        minorUnits: Long,
        currency: String,
        occurredAtEpochMs: Long
    ) -> List<DuplicateWindowTransactionSummary> = { _, _, _, _, _ -> emptyList() }
) {
    val retained = requireNotNull(details.retainedEvidence)
    val seed = remember(details.reviewCase.revision, details.reviewCase.draftJson) {
        automaticReviewSeed(details, retained)
    }
    var working by remember(details.reviewCase.revision) { mutableStateOf(seed.working) }
    var pendingSelection by remember(details.reviewCase.revision) {
        mutableStateOf<SmsReviewSourceSpan?>(null)
    }
    var assignmentError by remember(details.reviewCase.revision) { mutableStateOf<String?>(null) }
    var showTechnicalDetails by remember(details.reviewCase.revision) { mutableStateOf(false) }
    val selections = remember(details.reviewCase.revision) {
        mutableStateMapOf<ReviewField, SmsReviewSourceSpan?>().apply {
            putAll(seed.selections)
        }
    }

    var matchingAccountIds by remember(details.reviewCase.revision) {
        mutableStateOf(seed.initialMatchingAccountIds)
    }
    var accountMode by remember(details.reviewCase.revision) {
        mutableStateOf(seed.initialAccountMode)
    }
    var selectedExistingAccountId by remember(details.reviewCase.revision) {
        mutableStateOf(seed.initialSelectedAccountId)
    }
    var liveDuplicateMatches by remember(details.reviewCase.revision) {
        mutableStateOf(details.duplicateMatches)
    }

    LaunchedEffect(working.accountReference, details.accounts) {
        val reference = working.accountReference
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
        if (resolved.size == 1) {
            accountMode = ReviewAccountMode.EXISTING
            selectedExistingAccountId = resolved.single()
        } else if (resolved.size > 1) {
            accountMode = ReviewAccountMode.EXISTING
            if (selectedExistingAccountId !in resolved) {
                selectedExistingAccountId = null
            }
        }
    }

    LaunchedEffect(
        selectedExistingAccountId,
        accountMode,
        working.direction,
        working.amountMinorUnits,
        working.currency
    ) {
        val accountId = selectedExistingAccountId?.takeIf { accountMode == ReviewAccountMode.EXISTING }
        val direction = working.direction
        val minorUnits = working.amountMinorUnits
        if (accountId != null && (direction == "debit" || direction == "credit") && minorUnits != null && minorUnits > 0) {
            val refreshed = onLookupDuplicates(
                accountId,
                direction,
                minorUnits,
                working.currency,
                retained.receiptTimestampEpochMs
            )
            liveDuplicateMatches = refreshed
        } else if (accountId == null) {
            liveDuplicateMatches = details.duplicateMatches
        }
    }

    val source = details.source.rawMessage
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
    val effectiveSelectedAccountId = if (accountMode == ReviewAccountMode.EXISTING) {
        selectedExistingAccountId
    } else {
        null
    }

    val missing = buildList {
        if (working.amountMinorUnits?.let { it > 0 } != true ||
            selections[ReviewField.AMOUNT] == null
        ) add("amount")
        if (working.direction !in setOf("debit", "credit")) add("direction")
        if (working.accountReference == null || selections[ReviewField.ACCOUNT] == null) {
            add("account")
        }
        if (accountMode == ReviewAccountMode.EXISTING &&
            details.accounts.isNotEmpty() &&
            effectiveSelectedAccountId == null
        ) {
            add("matching account")
        }
    }
    val canConfirm = missing.isEmpty() && !duplicateBlocked && !loading
    val corrections = automaticReviewCorrections(
        working = working,
        selections = selections,
        selectedAccountId = effectiveSelectedAccountId
    )
    fun assignQuickChoice(field: ReviewField, span: SmsReviewSourceSpan) {
        updateAutomaticSelection(field, span, working)?.let { updated ->
            working = updated
            selections[field] = span
            pendingSelection = null
            assignmentError = null
        }
    }

    val directionSpan = selections[ReviewField.DIRECTION]
    val supportedSpanDirections = remember(directionSpan) {
        directionSpan?.let { SmsReviewGrounding.supportedDirections(it.text) }.orEmpty()
    }

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)
            .pointerInput(Unit) {
                detectTapGestures {
                    pendingSelection = null
                    assignmentError = null
                }
            },
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "${details.source.sender.ifBlank { "Saved alert" }} · " +
                DateFormat.getDateTimeInstance().format(Date(retained.receiptTimestampEpochMs))
        )
        TextButton(onClick = { showTechnicalDetails = !showTechnicalDetails }) {
            Text(if (showTechnicalDetails) "Hide processing details" else "Why review?")
        }
        if (showTechnicalDetails) {
            Text(reviewReasonSummary(details.reviewCase.reasonCodesJson))
            Text("Processing reached: ${retained.furthestStage.replace('_', ' ')}")
            if (retained.analyzerSuggestions.isNotEmpty()) {
                Text("Analyzer hints (not model output)")
                retained.analyzerSuggestions.distinctBy { it.kind to it.summary }.forEach {
                    Text("${it.kind.replaceFirstChar(Char::uppercase)}: ${it.summary}")
                }
            }
        }

        if (duplicateBlocked) {
            DuplicateBlockedBanner()
        } else if (isPossibleDuplicate) {
            PossibleDuplicateBanner(matches = liveDuplicateMatches, fallbackCurrency = working.currency)
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        ) {
            ReviewField.entries.forEach { field ->
                val assigned = when (field) {
                    ReviewField.AMOUNT -> working.amountMinorUnits != null && selections[field] != null
                    ReviewField.DIRECTION -> working.direction != null
                    ReviewField.ACCOUNT -> working.accountReference != null && selections[field] != null
                    ReviewField.COUNTERPARTY -> working.counterparty != null
                }
                AssistChip(
                    onClick = {
                        val span = pendingSelection
                        if (span == null) {
                            assignmentError = "Select wording in the message first."
                        } else {
                            val updated = updateAutomaticSelection(field, span, working)
                            if (updated == null) {
                                assignmentError = "That wording cannot be used for this field."
                            } else {
                                working = updated
                                selections[field] = span
                                pendingSelection = null
                                assignmentError = null
                            }
                        }
                    },
                    label = { Text(field.label) },
                    colors = AssistChipDefaults.assistChipColors(
                        labelColor = if (selections[field] != null) {
                            ReviewHighlightTextColor
                        } else MaterialTheme.colorScheme.onSurface,
                        containerColor = if (selections[field] != null) {
                            field.highlightColor()
                        } else MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.semantics {
                        contentDescription = if (assigned) {
                            "${field.label}, assigned"
                        } else {
                            "${field.label}, unassigned"
                        }
                    }
                )
            }
        }
        EvidenceSelectionText(
            source = source,
            selections = selections,
            pendingSelection = pendingSelection,
            onSelectionChanged = { pendingSelection = it; assignmentError = null }
        )
        Text("Select text in the message, then tap the field it belongs to.")
        assignmentError?.let { Text(it, color = M3_Error) }
        if (pendingSelection != null) {
            TextButton(onClick = { pendingSelection = null; assignmentError = null }) {
                Text("Cancel selection")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                ReviewFieldRow(
                    ReviewField.AMOUNT,
                    if (selections[ReviewField.AMOUNT] != null && working.amountMinorUnits != null) {
                        formatReviewAmount(working.amountMinorUnits, working.currency).removePrefix("Amount: ")
                    } else "Unassigned",
                    selections[ReviewField.AMOUNT] != null,
                    onClear = {
                        working = working.clear(ReviewField.AMOUNT)
                        selections[ReviewField.AMOUNT] = null
                    }
                )
            }
            CurrencySwitchButton(
                selectedCurrency = working.currency,
                onSelectCurrency = { code ->
                    val amountSpan = selections[ReviewField.AMOUNT]
                    val updatedMinorUnits = amountSpan?.let { span ->
                        runCatching { SmsReviewGrounding.minorUnits(span.text, code) }.getOrNull()
                    }
                    working = working.copy(
                        currency = code,
                        amountMinorUnits = if (amountSpan != null) updatedMinorUnits else working.amountMinorUnits
                    )
                }
            )
        }
        if (selections[ReviewField.AMOUNT] == null) {
            QuickSourceChoice(ReviewField.AMOUNT, retained, source, working) { span ->
                assignQuickChoice(ReviewField.AMOUNT, span)
            }
        }

        ReviewFieldRow(
            ReviewField.DIRECTION,
            working.direction?.replaceFirstChar(Char::uppercase) ?: "Unassigned",
            working.direction != null,
            onClear = {
                working = working.clear(ReviewField.DIRECTION)
                selections[ReviewField.DIRECTION] = null
            },
            highlighted = selections[ReviewField.DIRECTION] != null
        )
        if (selections[ReviewField.DIRECTION] == null) {
            QuickSourceChoice(ReviewField.DIRECTION, retained, source, working) { span ->
                assignQuickChoice(ReviewField.DIRECTION, span)
            }
            Text("If the message has no direction wording, choose:")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { working = working.copy(direction = "debit") }) {
                    Text("Debit")
                }
                OutlinedButton(onClick = { working = working.copy(direction = "credit") }) {
                    Text("Credit")
                }
            }
        } else if (supportedSpanDirections.size > 1) {
            Text(
                "This wording can indicate debit or credit. Choose the intended direction:",
                style = MaterialTheme.typography.bodySmall,
                color = M3_OnSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("review_direction_span_toggle")
            ) {
                supportedSpanDirections.forEach { option ->
                    FilterChip(
                        selected = working.direction == option,
                        onClick = { working = working.copy(direction = option) },
                        label = { Text(option.replaceFirstChar(Char::uppercase)) }
                    )
                }
            }
        }

        ReviewFieldRow(
            ReviewField.ACCOUNT,
            if (selections[ReviewField.ACCOUNT] != null) {
                working.accountReference ?: "Unassigned"
            } else "Unassigned",
            selections[ReviewField.ACCOUNT] != null,
            onClear = {
                working = working.clear(ReviewField.ACCOUNT)
                selections[ReviewField.ACCOUNT] = null
            }
        )
        if (selections[ReviewField.ACCOUNT] == null) {
            QuickSourceChoice(ReviewField.ACCOUNT, retained, source, working) { span ->
                assignQuickChoice(ReviewField.ACCOUNT, span)
            }
        }

        AccountResolutionSection(
            accountReference = working.accountReference,
            accounts = details.accounts,
            isAmbiguousAccount = isAmbiguousAccount,
            ambiguousAccounts = ambiguousAccounts,
            matchingAccountIds = matchingAccountIds,
            accountMode = accountMode,
            selectedExistingAccountId = selectedExistingAccountId,
            onModeSelected = { mode ->
                accountMode = mode
                if (mode == ReviewAccountMode.EXISTING && selectedExistingAccountId == null) {
                    selectedExistingAccountId = matchingAccountIds.singleOrNull()
                        ?: details.accounts.singleOrNull()?.id
                }
            },
            onSelectExistingAccount = { accountId ->
                accountMode = ReviewAccountMode.EXISTING
                selectedExistingAccountId = accountId
            }
        )

        ReviewFieldRow(
            ReviewField.COUNTERPARTY,
            working.counterparty ?: "Not supplied",
            working.counterparty != null,
            onClear = {
                working = working.clear(ReviewField.COUNTERPARTY)
                selections[ReviewField.COUNTERPARTY] = null
            },
            highlighted = selections[ReviewField.COUNTERPARTY] != null
        )
        if (selections[ReviewField.COUNTERPARTY] == null) {
            QuickSourceChoice(ReviewField.COUNTERPARTY, retained, source, working) { span ->
                assignQuickChoice(ReviewField.COUNTERPARTY, span)
            }
        }
        if (missing.isNotEmpty() && !duplicateBlocked) {
            Text("To confirm, assign ${missing.joinToString(" and ")}.")
        }

        Button(
            onClick = {
                onResolveGrounded(SmsReviewAction.CORRECT, corrections)
            },
            enabled = canConfirm,
            modifier = Modifier.fillMaxWidth().testTag("review_confirm_button")
        ) {
            Text(
                if (isPossibleDuplicate) {
                    "Confirm as separate transaction"
                } else {
                    "Confirm transaction"
                }
            )
        }
        OutlinedButton(
            onClick = { onResolveGrounded(SmsReviewAction.SAVE_DRAFT, corrections) },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save draft") }
        TextButton(
            enabled = !loading,
            onClick = onRetry
        ) { Text("Retry extraction") }
        TextButton(
            enabled = !loading,
            onClick = { onResolveGrounded(SmsReviewAction.REJECT, emptyList()) },
            colors = ButtonDefaults.textButtonColors(
                contentColor = if (isPossibleDuplicate) M3_Error else M3_Primary
            ),
            modifier = Modifier.testTag("review_reject_button")
        ) {
            Text(if (isPossibleDuplicate) "Dismiss as duplicate" else "Not a transaction")
        }
        error?.let { Text(it, color = M3_Error) }
    }
}

@Composable
private fun DuplicateBlockedBanner() {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("review_duplicate_blocked_banner"),
        colors = CardDefaults.cardColors(containerColor = M3_ErrorContainer.copy(alpha = 0.7f)),
        border = BorderStroke(1.dp, M3_Error.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Already saved",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = M3_OnErrorContainer
            )
            Text(
                text = "This source event was already saved as a transaction. Confirmation is blocked.",
                style = MaterialTheme.typography.bodySmall,
                color = M3_OnErrorContainer
            )
        }
    }
}

@Composable
private fun PossibleDuplicateBanner(
    matches: List<DuplicateWindowTransactionSummary>,
    fallbackCurrency: String
) {
    val warningAccent = Color(0xFFE65100)
    val warningBg = Color(0xFFFFF3E0)
    Card(
        modifier = Modifier.fillMaxWidth().testTag("review_duplicate_warning_banner"),
        colors = CardDefaults.cardColors(containerColor = warningBg),
        border = BorderStroke(1.dp, warningAccent.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Possible duplicate within 5 minutes",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = warningAccent
            )
            Text(
                text = "A similar transaction was saved within 5 minutes. Confirm only if this is a separate transaction, or dismiss it as a duplicate.",
                style = MaterialTheme.typography.bodySmall,
                color = ReviewHighlightTextColor
            )
            if (matches.isNotEmpty()) {
                HorizontalDivider(color = warningAccent.copy(alpha = 0.25f))
                Text(
                    text = "Matching recent transaction${if (matches.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ReviewHighlightTextColor
                )
                matches.forEach { match ->
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = match.merchant,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ReviewHighlightTextColor
                                )
                                val timeText = DateFormat.getTimeInstance(DateFormat.SHORT)
                                    .format(Date(match.occurredAtEpochMs))
                                Text(
                                    text = "${match.direction.replaceFirstChar(Char::uppercase)} · " +
                                        "${match.accountLabel ?: "Local account"} · $timeText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF5F6368)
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
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ReviewHighlightTextColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountResolutionSection(
    accountReference: String?,
    accounts: List<AccountEntity>,
    isAmbiguousAccount: Boolean,
    ambiguousAccounts: List<AccountEntity>,
    matchingAccountIds: List<String>,
    accountMode: ReviewAccountMode,
    selectedExistingAccountId: String?,
    onModeSelected: (ReviewAccountMode) -> Unit,
    onSelectExistingAccount: (String) -> Unit
) {
    var pickerExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("review_account_resolution_card"),
        colors = CardDefaults.cardColors(containerColor = M3_SurfaceContainerLow),
        border = BorderStroke(1.dp, M3_OutlineVariant.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "SAVE TO LOCAL ACCOUNT",
                style = MaterialTheme.typography.labelSmall,
                color = M3_OnSurfaceVariant,
                fontWeight = FontWeight.Bold
            )

            if (isAmbiguousAccount && ambiguousAccounts.isNotEmpty()) {
                val warningAccent = Color(0xFFE65100)
                val warningBg = Color(0xFFFFF3E0)
                Surface(
                    color = warningBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, warningAccent.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth().testTag("review_account_ambiguous_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Multiple local accounts matched ${accountReference ?: "this reference"}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = warningAccent
                        )
                        Text(
                            text = "Choose which account owns this transaction to unblock confirmation.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ReviewHighlightTextColor
                        )
                        ambiguousAccounts.forEach { account ->
                            val isSelected = accountMode == ReviewAccountMode.EXISTING &&
                                selectedExistingAccountId == account.id
                            OutlinedButton(
                                onClick = { onSelectExistingAccount(account.id) },
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("review_ambiguous_account_${account.id}"),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (isSelected) {
                                        M3_Primary.copy(alpha = 0.14f)
                                    } else {
                                        Color.White
                                    }
                                )
                            ) {
                                Text(
                                    text = if (isSelected) {
                                        "Selected: ${account.name} (${account.bank})"
                                    } else {
                                        "${account.name} (${account.bank})"
                                    },
                                    color = ReviewHighlightTextColor
                                )
                            }
                        }
                    }
                }
            }

            if (accounts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = accountMode == ReviewAccountMode.EXISTING,
                        onClick = { onModeSelected(ReviewAccountMode.EXISTING) },
                        label = { Text("Existing account") }
                    )
                    FilterChip(
                        selected = accountMode == ReviewAccountMode.CREATE_NEW,
                        onClick = { onModeSelected(ReviewAccountMode.CREATE_NEW) },
                        label = { Text("Create new") }
                    )
                }
            }

            if (accountMode == ReviewAccountMode.EXISTING && accounts.isNotEmpty()) {
                val selectedAccount = accounts.firstOrNull { it.id == selectedExistingAccountId }
                Box {
                    OutlinedButton(
                        onClick = { pickerExpanded = true },
                        modifier = Modifier.fillMaxWidth().testTag("review_existing_account_picker")
                    ) {
                        Text(
                            selectedAccount?.let { "${it.name} (${it.bank})" }
                                ?: "Choose an existing account"
                        )
                    }
                    DropdownMenu(
                        expanded = pickerExpanded,
                        onDismissRequest = { pickerExpanded = false }
                    ) {
                        accounts.forEach { account ->
                            DropdownMenuItem(
                                text = { Text("${account.name} (${account.bank})") },
                                onClick = {
                                    pickerExpanded = false
                                    onSelectExistingAccount(account.id)
                                }
                            )
                        }
                    }
                }
                if (selectedAccount != null && !accountReference.isNullOrBlank()) {
                    val helperText = if (matchingAccountIds.size == 1 &&
                        matchingAccountIds.first() == selectedAccount.id
                    ) {
                        "Matched ${selectedAccount.name} by confirmed alias."
                    } else {
                        "Confirming will link $accountReference to ${selectedAccount.name} so future alerts can auto-save."
                    }
                    Text(
                        text = helperText,
                        style = MaterialTheme.typography.bodySmall,
                        color = M3_OnSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = if (!accountReference.isNullOrBlank()) {
                        "A new local account will be created and linked to $accountReference only when you confirm."
                    } else {
                        "A new local account will be created only when you confirm."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = M3_OnSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CurrencySwitchButton(
    selectedCurrency: String,
    onSelectCurrency: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(selectedCurrency)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CurrencyScaleRegistry.supportedCodes.forEach { code ->
                DropdownMenuItem(
                    text = { Text(code) },
                    onClick = {
                        expanded = false
                        onSelectCurrency(code)
                    }
                )
            }
        }
    }
}

@Composable
private fun QuickSourceChoice(
    field: ReviewField,
    retained: SmsReviewRetainedEvidence,
    source: String,
    working: AutomaticReviewWorking,
    onAssign: (SmsReviewSourceSpan) -> Unit
) {
    val candidates = buildList {
        retained.slmFields[field.wireName]?.sourceSpan?.let(::add)
        if (field != ReviewField.COUNTERPARTY) {
            retained.analyzerSuggestions.filter { it.kind == field.wireName }
                .mapNotNullTo(this) { it.sourceSpan }
        }
    }.filter { span ->
        span.text.length <= 40 &&
            SmsReviewGrounding.utf16Range(source, span) != null &&
            updateAutomaticSelection(field, span, working) != null
    }.distinctBy { span ->
        when (field) {
            ReviewField.AMOUNT ->
                runCatching { SmsReviewGrounding.minorUnits(span.text, working.currency) }.getOrNull()
            ReviewField.DIRECTION -> SmsReviewGrounding.inferredDirection(span.text)
            ReviewField.ACCOUNT -> SmsReviewGrounding.normalizeAccount(span.text)
            ReviewField.COUNTERPARTY -> SmsReviewGrounding.normalizeText(span.text)
        }
    }.take(2)
    if (candidates.isEmpty()) return

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Use text:")
        candidates.forEach { span ->
            AssistChip(onClick = { onAssign(span) }, label = { Text("“${span.text}”") })
        }
    }
}

@Composable
private fun ReviewFieldRow(
    field: ReviewField,
    value: String,
    assigned: Boolean,
    onClear: () -> Unit,
    highlighted: Boolean = assigned
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${field.label}: $value",
            Modifier.weight(1f)
                .background(
                    if (highlighted) field.highlightColor() else MaterialTheme.colorScheme.surface,
                    RoundedCornerShape(8.dp)
                )
                .padding(8.dp),
            color = if (highlighted) ReviewHighlightTextColor else M3_OnSurface
        )
        if (assigned) TextButton(onClick = onClear) { Text("Clear") }
    }
}

internal fun formatReviewAmount(minorUnits: Long?, currency: String): String {
    val amount = minorUnits ?: return "Amount: Unassigned"
    val scale = CurrencyScaleRegistry.scale(currency) ?: return "Amount: Unassigned"
    val decimal = BigDecimal.valueOf(amount).movePointLeft(scale).setScale(scale)
    return "Amount: ${currency.uppercase(Locale.ROOT)} ${decimal.toPlainString()}"
}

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
