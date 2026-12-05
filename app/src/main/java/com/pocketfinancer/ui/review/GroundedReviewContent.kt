package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.math.BigDecimal

@Composable
internal fun GroundedReviewContent(
    details: SmsReviewDetails,
    state: ReviewUiState,
    padding: PaddingValues,
    viewModel: ReviewViewModel
) {
    val colors = PocketFinancerTheme.colors
    val reason = remember(details.reviewCase.reasonCodesJson) { reasonSummary(details) }
    var draft by remember(details.reviewCase.revision, details.reviewCase.draftJson) {
        mutableStateOf(
            GroundedEditorEngine.seedForReview(
                details = details,
                reasonSummary = reason
            )
        )
    }
    var showProcessingDetails by remember(details.reviewCase.revision) { mutableStateOf(false) }

    val duplicateBlocked = details.groundedProposal?.duplicateStatus == "already_persisted" ||
        details.reviewCase.reasonCodesJson.contains("duplicate_already_persisted")
    val accountBlocked = details.groundedProposal?.accountStatus == "ambiguous" &&
        draft.selectedAccountId.isNullOrBlank()
    val canConfirm = draft.canSubmitReview() && !duplicateBlocked && !accountBlocked

    val domainAccounts = remember(details.accounts) {
        details.accounts.map { entity ->
            Account(id = entity.id, name = entity.name, bank = entity.bank, type = entity.type)
        }
    }

    UnifiedGroundedEditorContent(
        draft = draft,
        accounts = domainAccounts,
        isBusy = state.loading,
        errorMessage = state.error ?: when {
            duplicateBlocked -> "This source event was already saved. Confirmation is blocked."
            accountBlocked -> "More than one owned account matches this evidence. Pick an account below."
            else -> null
        },
        secondaryActionLabel = "Not a Transaction",
        primaryActionLabel = "Save Grounded Entry",
        canSubmit = canConfirm,
        onDraftChange = { draft = it },
        onSecondaryAction = {
            viewModel.resolveGrounded(SmsReviewAction.REJECT, emptyList())
        },
        onPrimaryAction = {
            val corrections = GroundedEditorEngine.toReviewFieldCorrections(draft)
            viewModel.resolveGrounded(SmsReviewAction.CORRECT, corrections)
        },
        showHeaderClose = false,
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
                        enabled = !state.loading,
                        onClick = {
                            val corrections = GroundedEditorEngine.toReviewFieldCorrections(draft)
                            viewModel.resolveGrounded(SmsReviewAction.SAVE_DRAFT, corrections)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("review-save-draft")
                    )
                    ReviewSecondaryPill(
                        label = "Retry extraction",
                        enabled = !state.loading,
                        onClick = {
                            viewModel.resolve(SmsReviewAction.RETRY, retryConfiguration = "current")
                        },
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
    return "Amount: ${currency.uppercase()} ${decimal.toPlainString()}"
}

internal fun reasonSummary(details: SmsReviewDetails): String {
    val reasons = details.reviewCase.reasonCodesJson
        .removePrefix("[").removeSuffix("]")
        .replace("\"", "")
        .split(',').map(String::trim).filter(String::isNotBlank)
    return reasons.firstOrNull()?.replace('_', ' ')?.replaceFirstChar(Char::uppercase)
        ?: "Review required"
}
