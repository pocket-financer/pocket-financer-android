package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBColors
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import com.pocketfinancer.ui.transactions.TimelineLedgerMath

private val CHIP_LIGHT_INK = Color(0xFFFAF8F4)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedGroundedEditorSheet(
    draft: GroundedEditorDraft,
    accounts: List<Account>,
    isBusy: Boolean = false,
    errorMessage: String? = null,
    secondaryActionLabel: String = if (draft.mode == GroundedEditorMode.REVIEW) {
        "Not a Transaction"
    } else {
        "Cancel"
    },
    primaryActionLabel: String = if (draft.mode == GroundedEditorMode.REVIEW) {
        "Save Grounded Entry"
    } else {
        "Save Corrections"
    },
    canSubmit: Boolean = if (draft.mode == GroundedEditorMode.REVIEW) {
        draft.canSubmitReview()
    } else {
        draft.canSubmitEdit(accounts)
    },
    onDraftChange: (GroundedEditorDraft) -> Unit,
    onSecondaryAction: () -> Unit,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
    extraFooterContent: (@Composable () -> Unit)? = null
) {
    val colors = PocketFinancerTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.canvas,
        contentColor = colors.inkPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(colors.ruleStrong, CircleShape)
            )
        }
    ) {
        UnifiedGroundedEditorContent(
            draft = draft,
            accounts = accounts,
            isBusy = isBusy,
            errorMessage = errorMessage,
            secondaryActionLabel = secondaryActionLabel,
            primaryActionLabel = primaryActionLabel,
            canSubmit = canSubmit,
            onDraftChange = onDraftChange,
            onSecondaryAction = onSecondaryAction,
            onPrimaryAction = onPrimaryAction,
            onClose = onDismiss,
            showHeaderClose = true,
            extraFooterContent = extraFooterContent
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedGroundedEditorContent(
    draft: GroundedEditorDraft,
    accounts: List<Account>,
    isBusy: Boolean = false,
    errorMessage: String? = null,
    secondaryActionLabel: String = if (draft.mode == GroundedEditorMode.REVIEW) {
        "Not a Transaction"
    } else {
        "Cancel"
    },
    primaryActionLabel: String = if (draft.mode == GroundedEditorMode.REVIEW) {
        "Save Grounded Entry"
    } else {
        "Save Corrections"
    },
    canSubmit: Boolean = if (draft.mode == GroundedEditorMode.REVIEW) {
        draft.canSubmitReview()
    } else {
        draft.canSubmitEdit(accounts)
    },
    onDraftChange: (GroundedEditorDraft) -> Unit,
    onSecondaryAction: () -> Unit,
    onPrimaryAction: () -> Unit,
    onClose: (() -> Unit)? = null,
    showHeaderClose: Boolean = onClose != null,
    primaryActionTestTag: String = "grounded-editor-primary",
    extraBannerContent: (@Composable () -> Unit)? = null,
    extraFooterContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val isEdit = draft.mode == GroundedEditorMode.EDIT

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .testTag("unified-grounded-editor")
    ) {
        // ── Sheet Header ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isEdit) "EDIT GROUNDED FIELDS" else "GROUNDED WORD REVIEW",
                    color = colors.vermilion,
                    style = AppTypography.eyebrowBold,
                    maxLines = 1,
                    modifier = Modifier.testTag("grounded-editor-eyebrow")
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${draft.sender} · ${draft.receivedAtLabel}",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showHeaderClose && onClose != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                        .background(colors.surface)
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.chip)
                        )
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = "Close editor" }
                        .testTag("grounded-editor-close"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = DirectionBRadii.hairline,
            color = colors.rule
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ── Context Banner ──
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grounded-editor-context-banner"),
                color = colors.surfaceRecessed,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Text(
                    text = if (isEdit) {
                        "Select a field below and tap words in the source SMS to update this saved transaction."
                    } else {
                        "Why review: ${draft.reasonSummary?.ifBlank { "Needs confirmation before saving." } ?: "Needs confirmation before saving."}"
                    },
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }

            extraBannerContent?.invoke()

            // ── Step 1: 2x2 Field Selector Switches ──
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "1 · SELECT FIELD TO ASSIGN",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GroundedFieldSwitchCard(
                        field = GroundedField.MERCHANT,
                        summary = draft.fieldSummary(GroundedField.MERCHANT, accounts),
                        isActive = draft.activeField == GroundedField.MERCHANT,
                        accentColor = fieldAccentColor(GroundedField.MERCHANT, colors),
                        onClick = { onDraftChange(GroundedEditorEngine.selectField(draft, GroundedField.MERCHANT)) },
                        modifier = Modifier.weight(1f)
                    )
                    GroundedFieldSwitchCard(
                        field = GroundedField.AMOUNT,
                        summary = draft.fieldSummary(GroundedField.AMOUNT, accounts),
                        isActive = draft.activeField == GroundedField.AMOUNT,
                        accentColor = fieldAccentColor(GroundedField.AMOUNT, colors),
                        onClick = { onDraftChange(GroundedEditorEngine.selectField(draft, GroundedField.AMOUNT)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GroundedFieldSwitchCard(
                        field = GroundedField.DIRECTION,
                        summary = draft.fieldSummary(GroundedField.DIRECTION, accounts),
                        isActive = draft.activeField == GroundedField.DIRECTION,
                        accentColor = fieldAccentColor(GroundedField.DIRECTION, colors),
                        onClick = { onDraftChange(GroundedEditorEngine.selectField(draft, GroundedField.DIRECTION)) },
                        modifier = Modifier.weight(1f)
                    )
                    GroundedFieldSwitchCard(
                        field = GroundedField.ACCOUNT,
                        summary = draft.fieldSummary(GroundedField.ACCOUNT, accounts),
                        isActive = draft.activeField == GroundedField.ACCOUNT,
                        accentColor = fieldAccentColor(GroundedField.ACCOUNT, colors),
                        onClick = { onDraftChange(GroundedEditorEngine.selectField(draft, GroundedField.ACCOUNT)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Explicit Direction Toggle shown whenever Direction field is active
                if (draft.activeField == GroundedField.DIRECTION) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grounded-direction-fallback-bar"),
                        color = colors.surfaceRecessed,
                        shape = RoundedCornerShape(DirectionBRadii.row),
                        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Tap wording below or set:",
                                color = colors.inkMuted,
                                style = AppTypography.timestamp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            DirectionSegmentedSwitch(
                                selectedDirection = draft.direction,
                                onSelect = { dir ->
                                    onDraftChange(GroundedEditorEngine.setExplicitDirection(draft, dir))
                                }
                            )
                        }
                    }
                }
            }

            // ── Step 2: Tap-Word Source SMS Evidence Box ──
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2 · TAP WORDS IN SOURCE SMS",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow
                    )
                    Text(
                        text = "Assigning: ${draft.activeField.label.lowercase()}",
                        color = fieldAccentColor(draft.activeField, colors),
                        style = AppTypography.eyebrowBold,
                        maxLines = 1
                    )
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("grounded-token-frame"),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.card),
                    border = BorderStroke(DirectionBRadii.hairline, colors.ruleStrong),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    if (draft.tokens.isEmpty()) {
                        Text(
                            text = "No source SMS body attached. Use manual entry below.",
                            color = colors.inkMuted,
                            style = AppTypography.monoBody,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            draft.tokens.forEach { token ->
                                val owner = draft.tokenOwner(token.index)
                                val bgColor = when (owner) {
                                    GroundedField.MERCHANT -> colors.inkPrimary
                                    GroundedField.AMOUNT -> colors.vermilion
                                    GroundedField.DIRECTION -> colors.amber
                                    GroundedField.ACCOUNT -> colors.green
                                    null -> colors.canvas
                                }
                                val fgColor = when (owner) {
                                    GroundedField.MERCHANT -> colors.canvas
                                    GroundedField.AMOUNT,
                                    GroundedField.DIRECTION,
                                    GroundedField.ACCOUNT -> CHIP_LIGHT_INK
                                    null -> colors.inkPrimary
                                }
                                val borderColor = when (owner) {
                                    null -> colors.rule
                                    else -> bgColor
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(bgColor)
                                        .border(
                                            BorderStroke(DirectionBRadii.hairline, borderColor),
                                            RoundedCornerShape(6.dp)
                                        )
                                        .clickable(role = Role.Button) {
                                            onDraftChange(
                                                GroundedEditorEngine.tapToken(draft, token.index, accounts)
                                            )
                                        }
                                        .semantics {
                                            selected = owner != null
                                            contentDescription = if (owner != null) {
                                                "${token.text}, assigned to ${owner.label}"
                                            } else {
                                                token.text
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                        .testTag("grounded-token-${token.index}")
                                ) {
                                    Text(
                                        text = token.text,
                                        color = fgColor,
                                        style = AppTypography.monoBody.copy(fontSize = 12.sp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── Optional Collapsed Manual Fallback Disclosure ──
            ManualFallbackSection(
                draft = draft,
                accounts = accounts,
                onDraftChange = onDraftChange
            )

            errorMessage?.let { err ->
                Text(
                    text = err,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("grounded-editor-error")
                )
            }

            // ── Footer Actions ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(DirectionBRadii.row))
                        .clickable(
                            enabled = !isBusy,
                            role = Role.Button,
                            onClick = onSecondaryAction
                        )
                        .testTag("grounded-editor-secondary"),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = secondaryActionLabel,
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val submitEnabled = canSubmit && !isBusy
                Surface(
                    modifier = Modifier
                        .weight(1.45f)
                        .alpha(if (submitEnabled) 1f else 0.42f)
                        .clip(RoundedCornerShape(DirectionBRadii.row))
                        .clickable(
                            enabled = submitEnabled,
                            role = Role.Button,
                            onClick = onPrimaryAction
                        )
                        .testTag(primaryActionTestTag),
                    color = colors.inkPrimary,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = primaryActionLabel,
                            color = colors.canvas,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            extraFooterContent?.invoke()
        }
    }
}

@Composable
private fun GroundedFieldSwitchCard(
    field: GroundedField,
    summary: String,
    isActive: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .alpha(if (isActive) 1f else 0.78f)
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                selected = isActive
                contentDescription = "${field.label}: $summary"
            }
            .testTag("grounded-field-${field.name.lowercase()}"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else DirectionBRadii.hairline,
            color = if (isActive) accentColor else colors.rule
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = field.label.uppercase(),
                color = accentColor,
                style = AppTypography.eyebrowBold.copy(fontSize = 10.sp),
                maxLines = 1
            )
            Text(
                text = summary,
                color = colors.inkPrimary,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DirectionSegmentedSwitch(
    selectedDirection: TransactionType?,
    onSelect: (TransactionType) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(DirectionBRadii.chip))
            .background(colors.canvas)
            .border(
                BorderStroke(DirectionBRadii.hairline, colors.rule),
                RoundedCornerShape(DirectionBRadii.chip)
            )
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val debitSelected = selectedDirection == TransactionType.DEBIT
        val creditSelected = selectedDirection == TransactionType.CREDIT
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (debitSelected) colors.vermilion else Color.Transparent)
                .clickable(role = Role.RadioButton) { onSelect(TransactionType.DEBIT) }
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("grounded-dir-debit"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Debit",
                color = if (debitSelected) CHIP_LIGHT_INK else colors.inkMuted,
                style = if (debitSelected) AppTypography.eyebrowBold else AppTypography.eyebrow,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (creditSelected) colors.green else Color.Transparent)
                .clickable(role = Role.RadioButton) { onSelect(TransactionType.CREDIT) }
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("grounded-dir-credit"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Credit",
                color = if (creditSelected) CHIP_LIGHT_INK else colors.inkMuted,
                style = if (creditSelected) AppTypography.eyebrowBold else AppTypography.eyebrow,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ManualFallbackSection(
    draft: GroundedEditorDraft,
    accounts: List<Account>,
    onDraftChange: (GroundedEditorDraft) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var currencyMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("grounded-manual-fallback"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        onDraftChange(draft.copy(manualFallbackExpanded = !draft.manualFallbackExpanded))
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("grounded-manual-fallback-toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Type custom value / Pick saved account",
                    color = colors.inkMuted,
                    style = AppTypography.timestamp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (draft.manualFallbackExpanded) {
                        Icons.Rounded.ExpandLess
                    } else {
                        Icons.Rounded.ExpandMore
                    },
                    contentDescription = if (draft.manualFallbackExpanded) "Collapse manual entry" else "Expand manual entry",
                    tint = colors.inkMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (draft.manualFallbackExpanded) {
                HorizontalDivider(
                    thickness = DirectionBRadii.hairline,
                    color = colors.rule
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.inkPrimary,
                        unfocusedBorderColor = colors.rule,
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedLabelColor = colors.inkPrimary,
                        unfocusedLabelColor = colors.inkMuted,
                        cursorColor = colors.vermilion,
                        focusedContainerColor = colors.canvas,
                        unfocusedContainerColor = colors.canvas
                    )

                    OutlinedTextField(
                        value = draft.manualMerchant,
                        onValueChange = { onDraftChange(draft.copy(manualMerchant = it)) },
                        label = { Text("Custom counterparty", style = AppTypography.timestamp) },
                        placeholder = {
                            Text(
                                draft.resolvedMerchant().ifBlank { "e.g. Acme Coffee" },
                                color = colors.inkMuted
                            )
                        },
                        singleLine = true,
                        colors = fieldColors,
                        textStyle = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grounded-manual-merchant-input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = draft.manualAmount,
                            onValueChange = { onDraftChange(draft.copy(manualAmount = it)) },
                            label = { Text("Amount", style = AppTypography.timestamp) },
                            placeholder = {
                                Text(
                                    draft.resolvedAmountText().ifBlank { "0.00" },
                                    color = colors.inkMuted
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            colors = fieldColors,
                            textStyle = AppTypography.monoBody,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("grounded-manual-amount-input")
                        )
                        if (draft.mode == GroundedEditorMode.EDIT) {
                            Box {
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                                        .clickable { currencyMenuExpanded = true },
                                    color = colors.canvas,
                                    shape = RoundedCornerShape(DirectionBRadii.chip),
                                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp
                                ) {
                                    Text(
                                        text = "${draft.currencyCode} ▾",
                                        color = colors.inkPrimary,
                                        style = AppTypography.eyebrowBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = currencyMenuExpanded,
                                    onDismissRequest = { currencyMenuExpanded = false },
                                    modifier = Modifier.background(colors.surface)
                                ) {
                                    CurrencyScaleRegistry.supportedCodes.forEach { code ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = code,
                                                    color = if (code == draft.currencyCode) {
                                                        colors.vermilion
                                                    } else {
                                                        colors.inkPrimary
                                                    },
                                                    style = AppTypography.eyebrowBold
                                                )
                                            },
                                            onClick = {
                                                currencyMenuExpanded = false
                                                onDraftChange(draft.copy(currencyCode = code))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Direction",
                            color = colors.inkMuted,
                            style = AppTypography.timestamp
                        )
                        DirectionSegmentedSwitch(
                            selectedDirection = draft.direction,
                            onSelect = { dir ->
                                onDraftChange(GroundedEditorEngine.setExplicitDirection(draft, dir))
                            }
                        )
                    }

                    if (accounts.isNotEmpty()) {
                        val selectedAccount = accounts.firstOrNull { it.id == draft.selectedAccountId }
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(DirectionBRadii.chip))
                                    .clickable { accountMenuExpanded = true }
                                    .testTag("grounded-manual-account-picker"),
                                color = colors.canvas,
                                shape = RoundedCornerShape(DirectionBRadii.chip),
                                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = selectedAccount?.let(TimelineLedgerMath::formatAccountChipLabel)
                                            ?: "Pick saved account",
                                        color = if (selectedAccount != null) colors.inkPrimary else colors.inkMuted,
                                        style = AppTypography.monoBody
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = accountMenuExpanded,
                                onDismissRequest = { accountMenuExpanded = false },
                                modifier = Modifier.background(colors.surface)
                            ) {
                                accounts.forEach { acc ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = TimelineLedgerMath.formatAccountChipLabel(acc),
                                                color = if (acc.id == draft.selectedAccountId) {
                                                    colors.vermilion
                                                } else {
                                                    colors.inkPrimary
                                                },
                                                style = AppTypography.monoBody
                                            )
                                        },
                                        onClick = {
                                            accountMenuExpanded = false
                                            onDraftChange(
                                                draft.copy(
                                                    selectedAccountId = acc.id,
                                                    manualAccountReference = ""
                                                )
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (draft.mode == GroundedEditorMode.EDIT) {
                        OutlinedTextField(
                            value = draft.manualAccountReference,
                            onValueChange = {
                                onDraftChange(draft.copy(manualAccountReference = it))
                            },
                            label = { Text("Or new account label", style = AppTypography.timestamp) },
                            placeholder = { Text("e.g. HDFC Card XX4821", color = colors.inkMuted) },
                            singleLine = true,
                            colors = fieldColors,
                            textStyle = AppTypography.monoBody,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

private fun fieldAccentColor(field: GroundedField, colors: DirectionBColors): Color = when (field) {
    GroundedField.MERCHANT -> colors.inkPrimary
    GroundedField.AMOUNT -> colors.vermilion
    GroundedField.DIRECTION -> colors.amber
    GroundedField.ACCOUNT -> colors.green
}
