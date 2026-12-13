package com.pocketfinancer.ui.transactions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.ui.home.CashFlowFormatters
import com.pocketfinancer.ui.home.CashFlowHeatmapMath.resolvedCurrency
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifiedLedgerReceiptSheet(
    transaction: Transaction,
    accounts: List<Account>,
    primaryCurrency: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    var showDeleteConfirm by remember(transaction.id) { mutableStateOf(false) }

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
        VerifiedLedgerReceiptContent(
            transaction = transaction,
            accounts = accounts,
            primaryCurrency = primaryCurrency,
            onEdit = onEdit,
            onRequestDelete = { showDeleteConfirm = true },
            onClose = onDismiss
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkMuted,
            title = {
                Text(
                    text = "Delete transaction?",
                    style = AppTypography.titleSmallBold
                )
            },
            text = {
                Text(
                    text = "This removes “${transaction.merchant}” from your local ledger. This cannot be undone.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    modifier = Modifier.testTag("receipt-confirm-delete")
                ) {
                    Text(
                        text = "Delete",
                        color = colors.vermilion,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        )
    }
}

@Composable
fun VerifiedLedgerReceiptContent(
    transaction: Transaction,
    accounts: List<Account>,
    primaryCurrency: String,
    onEdit: () -> Unit,
    onRequestDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val accountsById = remember(accounts) { accounts.associateBy { it.id } }
    val currencyCode = transaction.resolvedCurrency(primaryCurrency)
    val isCredit = transaction.type == TransactionType.CREDIT
    val signedAmount = CashFlowFormatters.formatAmount(
        amount = if (isCredit) transaction.amount else -transaction.amount,
        currencyCode = currencyCode,
        signed = true
    )
    val accountDisplay = TimelineLedgerMath.accountDisplayLabel(transaction, accountsById)
    val timestampText = remember(transaction.date) {
        Instant.ofEpochMilli(transaction.date)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd · HH:mm", Locale.US))
    }
    val extractionLabel = when {
        transaction.isEdited -> "Edited · Grounded"
        !transaction.slmModelName.isNullOrBlank() -> "On-device · ${transaction.slmModelName}"
        else -> "On-device · Verified"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .testTag("verified-ledger-receipt")
    ) {
        // ── Sheet Header ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "VERIFIED LEDGER RECEIPT",
                color = colors.inkMuted,
                style = AppTypography.eyebrow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                        .background(colors.surface)
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.chip)
                        )
                        .clickable(role = Role.Button, onClick = onEdit)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("receipt-edit-button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Edit",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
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
                        .semantics { contentDescription = "Close receipt" }
                        .testTag("receipt-close-button"),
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
            // ── Hero Amount Card ──
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.card),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isCredit) "CREDIT · INFLOW" else "DEBIT · OUTFLOW",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow
                    )
                    Text(
                        text = signedAmount,
                        color = if (isCredit) colors.green else colors.inkPrimary,
                        style = AppTypography.amountHero.copy(
                            fontSize = 30.sp,
                            lineHeight = 36.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("receipt-hero-amount")
                    )
                    Text(
                        text = transaction.merchant,
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            // ── Metadata Card ──
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.card),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ReceiptMetaRow(
                        label = "Account",
                        value = accountDisplay,
                        valueColor = colors.inkPrimary
                    )
                    HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
                    ReceiptMetaRow(
                        label = "Timestamp",
                        value = timestampText,
                        valueColor = colors.inkPrimary
                    )
                    HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
                    ReceiptMetaRow(
                        label = "Extraction",
                        value = extractionLabel,
                        valueColor = colors.green
                    )
                }
            }

            // ── Separate Local Evidence Card(s) ──
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val linkedSources = transaction.linkedSources
                Text(
                    text = if (linkedSources.size > 1) {
                        "LINKED SOURCES (${linkedSources.size}) · LOCAL EVIDENCE"
                    } else {
                        "SOURCE ALERT · LOCAL EVIDENCE"
                    },
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )

                if (linkedSources.isNotEmpty()) {
                    linkedSources.forEachIndexed { idx, linked ->
                        val channelLabel = formatReceiptChannelLabel(
                            channel = linked.sourceChannel,
                            appDisplayName = linked.sourceAppDisplayName,
                            sender = linked.sender
                        )
                        val linkedTime = remember(linked.occurredAt) {
                            Instant.ofEpochMilli(linked.occurredAt)
                                .atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd · HH:mm", Locale.US))
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(
                                    if (idx == 0) {
                                        "receipt-source-evidence-card"
                                    } else {
                                        "receipt-linked-source-$idx"
                                    }
                                ),
                            color = colors.surface,
                            shape = RoundedCornerShape(DirectionBRadii.card),
                            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceRecessed)
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = channelLabel,
                                        color = colors.inkPrimary,
                                        style = AppTypography.eyebrowBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = linkedTime,
                                        color = colors.inkMuted,
                                        style = AppTypography.timestamp,
                                        maxLines = 1
                                    )
                                }
                                HorizontalDivider(
                                    thickness = DirectionBRadii.hairline,
                                    color = colors.rule
                                )
                                Text(
                                    text = linked.rawMessage.ifBlank {
                                        if (linked.sourceChannel == "manual") {
                                            "Manually added entry stored on this device."
                                        } else {
                                            "Source body was not retained for this alert."
                                        }
                                    },
                                    color = colors.inkPrimary,
                                    style = AppTypography.monoBody.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp
                                    ),
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("receipt-source-evidence-card"),
                        color = colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.card),
                        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceRecessed)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = formatReceiptChannelLabel(
                                        channel = transaction.sourceChannel,
                                        appDisplayName = null,
                                        sender = transaction.sender
                                    ),
                                    color = colors.inkPrimary,
                                    style = AppTypography.eyebrowBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider(
                                thickness = DirectionBRadii.hairline,
                                color = colors.rule
                            )
                            Text(
                                text = transaction.rawMessage.ifBlank {
                                    "Source alert body was not retained for this transaction."
                                },
                                color = colors.inkPrimary,
                                style = AppTypography.monoBody.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                ),
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }
            }

            // ── Destructive Delete Action ──
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DirectionBRadii.row))
                    .clickable(role = Role.Button, onClick = onRequestDelete)
                    .testTag("receipt-delete-button"),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Delete Transaction",
                        color = colors.vermilion,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ReceiptMetaRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            color = valueColor,
            style = AppTypography.monoBody.copy(fontSize = 12.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun formatReceiptChannelLabel(
    channel: String?,
    appDisplayName: String?,
    sender: String
): String {
    val cleanSender = sender.trim()
    val cleanApp = appDisplayName?.trim()?.takeIf { it.isNotEmpty() }
    return when (channel?.trim()?.lowercase(Locale.ROOT)) {
        "android_notification" -> {
            val label = cleanApp ?: cleanSender.ifBlank { "App" }
            "App Notification · $label"
        }
        "email_notification" -> {
            val label = cleanApp ?: cleanSender.ifBlank { "Email" }
            "Email Alert · $label"
        }
        "manual" -> "Manual Entry"
        else -> {
            if (cleanSender.isNotBlank()) "Bank SMS · $cleanSender" else "Bank SMS · Local"
        }
    }
}
