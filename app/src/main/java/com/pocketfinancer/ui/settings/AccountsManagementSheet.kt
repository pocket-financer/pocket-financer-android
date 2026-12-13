package com.pocketfinancer.ui.settings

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import com.pocketfinancer.ui.transactions.TimelineLedgerMath

private fun accountKindDisplayLabel(kind: String): String = when (kind) {
    "card" -> "CARD"
    "vpa" -> "UPI VPA"
    "wallet_pass" -> "WALLET PASS"
    "payment_app" -> "PAYMENT APP"
    else -> "BANK ACCOUNT"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsManagementSheet(
    accounts: List<Account>,
    onRenameAccount: (accountId: String, newName: String) -> Unit,
    onMergeAccounts: (sourceAccountId: String, targetAccountId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    var renamingAccount by remember { mutableStateOf<Account?>(null) }
    var renameText by remember { mutableStateOf("") }
    var mergingSource by remember { mutableStateOf<Account?>(null) }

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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .testTag("accounts-management-sheet")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ACCOUNTS MANAGEMENT",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow
                    )
                    Text(
                        text = "${accounts.size} local account" + if (accounts.size == 1) "" else "s",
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
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

            if (accounts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Accounts are created automatically when alerts or manual entries arrive.",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(accounts, key = { it.id }) { account ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.surface,
                            shape = RoundedCornerShape(DirectionBRadii.row),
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = TimelineLedgerMath.formatAccountChipLabel(account),
                                        color = colors.inkPrimary,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = accountKindDisplayLabel(account.accountKind),
                                        color = colors.inkMuted,
                                        style = AppTypography.eyebrow
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(
                                        onClick = {
                                            renamingAccount = account
                                            renameText = account.name
                                        }
                                    ) {
                                        Text(
                                            text = "Rename",
                                            color = colors.inkPrimary,
                                            style = AppTypography.eyebrowBold
                                        )
                                    }
                                    if (accounts.size > 1) {
                                        TextButton(
                                            onClick = { mergingSource = account }
                                        ) {
                                            Text(
                                                text = "Merge",
                                                color = colors.vermilion,
                                                style = AppTypography.eyebrowBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renamingAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingAccount = null },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkPrimary,
            title = {
                Text(text = "Rename account", style = AppTypography.titleSmallBold)
            },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Account name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.trim().isNotEmpty(),
                    onClick = {
                        onRenameAccount(target.id, renameText.trim())
                        renamingAccount = null
                    }
                ) {
                    Text(text = "Save", color = colors.vermilion)
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingAccount = null }) {
                    Text(text = "Cancel", color = colors.inkMuted)
                }
            }
        )
    }

    mergingSource?.let { source ->
        val candidates = accounts.filter { it.id != source.id }
        AlertDialog(
            onDismissRequest = { mergingSource = null },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkMuted,
            title = {
                Text(
                    text = "Merge “${TimelineLedgerMath.formatAccountChipLabel(source)}” into…",
                    style = AppTypography.titleSmallBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "All transactions and aliases will move into the chosen account.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(4.dp))
                    candidates.forEach { target ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(DirectionBRadii.row))
                                .clickable {
                                    onMergeAccounts(source.id, target.id)
                                    mergingSource = null
                                },
                            color = colors.surfaceRecessed,
                            shape = RoundedCornerShape(DirectionBRadii.row),
                            border = BorderStroke(DirectionBRadii.hairline, colors.rule)
                        ) {
                            Text(
                                text = TimelineLedgerMath.formatAccountChipLabel(target),
                                color = colors.inkPrimary,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { mergingSource = null }) {
                    Text(text = "Cancel", color = colors.inkMuted)
                }
            }
        )
    }
}
