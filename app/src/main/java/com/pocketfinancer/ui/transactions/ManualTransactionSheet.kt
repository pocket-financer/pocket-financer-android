package com.pocketfinancer.ui.transactions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import com.pocketfinancer.ui.common.CurrencyFormatter
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

data class ManualTransactionDraft(
    val direction: TransactionType = TransactionType.DEBIT,
    val amountText: String = "",
    val currencyCode: String = "INR",
    val counterparty: String = "",
    val selectedAccountId: String? = null,
    val newAccountName: String = "",
    val note: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualTransactionSheet(
    accounts: List<Account>,
    primaryCurrency: String,
    isBusy: Boolean = false,
    errorMessage: String? = null,
    onSave: (
        amountMinorUnits: Long,
        currencyCode: String,
        type: TransactionType,
        counterparty: String,
        selectedAccountId: String?,
        newAccountName: String,
        occurredAtEpochMs: Long,
        note: String
    ) -> Unit,
    onDismiss: () -> Unit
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
        ManualTransactionContent(
            accounts = accounts,
            primaryCurrency = primaryCurrency,
            isBusy = isBusy,
            errorMessage = errorMessage,
            onSave = onSave,
            onClose = onDismiss
        )
    }
}

@Composable
fun ManualTransactionContent(
    accounts: List<Account>,
    primaryCurrency: String,
    isBusy: Boolean = false,
    errorMessage: String? = null,
    onSave: (
        amountMinorUnits: Long,
        currencyCode: String,
        type: TransactionType,
        counterparty: String,
        selectedAccountId: String?,
        newAccountName: String,
        occurredAtEpochMs: Long,
        note: String
    ) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val normalizedDefaultCurrency = CurrencyFormatter.normalizeCode(primaryCurrency, "INR")
    var draft by remember(accounts, normalizedDefaultCurrency) {
        mutableStateOf(
            ManualTransactionDraft(
                currencyCode = normalizedDefaultCurrency,
                selectedAccountId = accounts.firstOrNull()?.id
            )
        )
    }
    var showCurrencyMenu by remember { mutableStateOf(false) }

    val currencies = remember(normalizedDefaultCurrency) {
        buildList {
            add(normalizedDefaultCurrency)
            CurrencyScaleRegistry.supportedCodes.forEach { code ->
                if (code != normalizedDefaultCurrency) add(code)
            }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.inkPrimary,
        unfocusedBorderColor = colors.rule,
        focusedTextColor = colors.inkPrimary,
        unfocusedTextColor = colors.inkPrimary,
        focusedLabelColor = colors.inkPrimary,
        unfocusedLabelColor = colors.inkMuted,
        cursorColor = colors.vermilion,
        focusedContainerColor = colors.surface,
        unfocusedContainerColor = colors.surface
    )

    val parsedMinorUnits = remember(draft.amountText, draft.currencyCode) {
        parseManualAmountMinorUnits(draft.amountText, draft.currencyCode)
    }
    val hasValidAccount =
        !draft.selectedAccountId.isNullOrBlank() || draft.newAccountName.trim().isNotEmpty()
    val canSubmit = !isBusy &&
        parsedMinorUnits != null &&
        parsedMinorUnits > 0L &&
        draft.counterparty.trim().isNotEmpty() &&
        hasValidAccount

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .testTag("manual-transaction-sheet")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).semantics { heading() }) {
                Text(
                    text = "MANUAL ENTRY · LOCAL LEDGER",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )
                Text(
                    text = "Add Transaction",
                    color = colors.inkPrimary,
                    style = AppTypography.titleSmallBold
                )
            }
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
                    .semantics { contentDescription = "Close manual entry" }
                    .testTag("manual-entry-close"),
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

        HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Direction toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    TransactionType.DEBIT to "Debit (Outflow)",
                    TransactionType.CREDIT to "Credit (Inflow)"
                ).forEach { (dir, label) ->
                    val selected = draft.direction == dir
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(DirectionBRadii.chip))
                            .clickable(role = Role.RadioButton) {
                                draft = draft.copy(direction = dir)
                            }
                            .testTag("manual-direction-${dir.name.lowercase(Locale.ROOT)}"),
                        color = if (selected) colors.inkPrimary else colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.chip),
                        border = BorderStroke(
                            DirectionBRadii.hairline,
                            if (selected) colors.inkPrimary else colors.rule
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Medium
                                ),
                                color = if (selected) colors.canvas else colors.inkPrimary
                            )
                        }
                    }
                }
            }

            // Amount + Currency row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = draft.amountText,
                    onValueChange = { draft = draft.copy(amountText = it) },
                    label = { Text("Amount", style = AppTypography.timestamp) },
                    placeholder = { Text("0.00", color = colors.inkMuted) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = fieldColors,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("manual-amount-input")
                )

                Box {
                    Surface(
                        modifier = Modifier
                            .height(54.dp)
                            .clip(RoundedCornerShape(DirectionBRadii.chip))
                            .clickable(role = Role.Button) { showCurrencyMenu = true }
                            .testTag("manual-currency-selector"),
                        color = colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.chip),
                        border = BorderStroke(DirectionBRadii.hairline, colors.rule)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = draft.currencyCode,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.inkPrimary
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = "Select currency",
                                tint = colors.inkMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showCurrencyMenu,
                        onDismissRequest = { showCurrencyMenu = false }
                    ) {
                        currencies.forEach { code ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = code,
                                        fontWeight = if (code == draft.currencyCode) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                },
                                onClick = {
                                    draft = draft.copy(currencyCode = code)
                                    showCurrencyMenu = false
                                }
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = draft.counterparty,
                onValueChange = { draft = draft.copy(counterparty = it) },
                label = { Text("Counterparty", style = AppTypography.timestamp) },
                placeholder = { Text("e.g. Acme Coffee", color = colors.inkMuted) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual-counterparty-input")
            )

            // Account chips + quick account option
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "ACCOUNT",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    accounts.forEach { account ->
                        val selected = draft.selectedAccountId == account.id
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(DirectionBRadii.chip))
                                .clickable(role = Role.RadioButton) {
                                    draft = draft.copy(
                                        selectedAccountId = account.id,
                                        newAccountName = ""
                                    )
                                },
                            color = if (selected) colors.inkPrimary else colors.surface,
                            shape = RoundedCornerShape(DirectionBRadii.chip),
                            border = BorderStroke(
                                DirectionBRadii.hairline,
                                if (selected) colors.inkPrimary else colors.rule
                            )
                        ) {
                            Text(
                                text = account.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.canvas else colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }

                    val createSelected = draft.selectedAccountId == null
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DirectionBRadii.chip))
                            .clickable(role = Role.RadioButton) {
                                draft = draft.copy(selectedAccountId = null)
                            },
                        color = if (createSelected) colors.inkPrimary else colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.chip),
                        border = BorderStroke(
                            DirectionBRadii.hairline,
                            if (createSelected) colors.inkPrimary else colors.rule
                        )
                    ) {
                        Text(
                            text = "+ New Account",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (createSelected) colors.canvas else colors.inkPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }

                if (draft.selectedAccountId == null) {
                    OutlinedTextField(
                        value = draft.newAccountName,
                        onValueChange = { draft = draft.copy(newAccountName = it) },
                        label = { Text("New account name", style = AppTypography.timestamp) },
                        placeholder = { Text("e.g. Cash / Wallet", color = colors.inkMuted) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual-new-account-input")
                    )
                }
            }

            OutlinedTextField(
                value = draft.note,
                onValueChange = { draft = draft.copy(note = it) },
                label = { Text("Note (optional)", style = AppTypography.timestamp) },
                placeholder = { Text("Optional context stored locally", color = colors.inkMuted) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual-note-input")
            )

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Button(
                onClick = {
                    val minorUnits = parsedMinorUnits ?: return@Button
                    onSave(
                        minorUnits,
                        draft.currencyCode,
                        draft.direction,
                        draft.counterparty.trim(),
                        draft.selectedAccountId,
                        draft.newAccountName.trim(),
                        System.currentTimeMillis(),
                        draft.note.trim()
                    )
                },
                enabled = canSubmit,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("manual-save-button"),
                shape = RoundedCornerShape(DirectionBRadii.row),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.inkPrimary,
                    contentColor = colors.canvas
                )
            ) {
                Text(
                    text = if (isBusy) "Saving…" else "Save Entry",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

internal fun parseManualAmountMinorUnits(raw: String, currencyCode: String): Long? {
    val cleaned = raw.trim().replace(",", ".")
    if (cleaned.isEmpty()) return null
    val scale = CurrencyScaleRegistry.scale(currencyCode) ?: 2
    val bd = runCatching { BigDecimal(cleaned) }.getOrNull() ?: return null
    if (bd.compareTo(BigDecimal.ZERO) <= 0) return null
    val scaled = bd.movePointRight(scale)
    if (scaled.stripTrailingZeros().scale() > 0) return null
    return runCatching { scaled.setScale(0, RoundingMode.UNNECESSARY).longValueExact() }.getOrNull()
}
