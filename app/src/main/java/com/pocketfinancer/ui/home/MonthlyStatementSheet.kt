package com.pocketfinancer.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthlyStatementSheet(
    statement: MonthlyStatementData,
    availableCurrencies: List<String> = listOf(statement.currencyCode),
    onSelectCurrency: (String) -> Unit = {},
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
        MonthlyStatementContent(
            statement = statement,
            availableCurrencies = availableCurrencies,
            onSelectCurrency = onSelectCurrency,
            onClose = onDismiss
        )
    }
}

@Composable
fun MonthlyStatementContent(
    statement: MonthlyStatementData,
    availableCurrencies: List<String> = listOf(statement.currencyCode),
    onSelectCurrency: (String) -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    var currencyMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .testTag("monthly-statement-sheet")
    ) {
        // ── Sheet Header ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).semantics { heading() }) {
                Text(
                    text = "MONTHLY STATEMENT",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )
                Text(
                    text = statement.fullLabel,
                    color = colors.inkPrimary,
                    style = AppTypography.titleSmallBold
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (availableCurrencies.size > 1) {
                    Box {
                        Surface(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(DirectionBRadii.chip))
                                .clickable(role = Role.Button) { currencyMenuExpanded = true }
                                .testTag("monthly-statement-currency-switcher"),
                            color = colors.surface,
                            shape = RoundedCornerShape(DirectionBRadii.chip),
                            border = BorderStroke(DirectionBRadii.hairline, colors.rule)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = statement.currencyCode,
                                    color = colors.inkPrimary,
                                    style = AppTypography.eyebrowBold
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ArrowDropDown,
                                    contentDescription = "Switch statement currency",
                                    tint = colors.inkMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = currencyMenuExpanded,
                            onDismissRequest = { currencyMenuExpanded = false }
                        ) {
                            availableCurrencies.forEach { code ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = code,
                                            fontWeight = if (code == statement.currencyCode) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            }
                                        )
                                    },
                                    onClick = {
                                        currencyMenuExpanded = false
                                        onSelectCurrency(code)
                                    }
                                )
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                        .background(colors.surface)
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.chip)
                        )
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = "Close Monthly Statement" }
                        .testTag("monthly-statement-close"),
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── 3-Up Cash Flow Cards ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatementMetricCard(
                    label = "OUTFLOW",
                    value = CashFlowFormatters.formatAmount(
                        amount = statement.outflow,
                        currencyCode = statement.currencyCode,
                        compact = true
                    ),
                    valueColor = colors.vermilion,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("statement-metric-outflow")
                )
                StatementMetricCard(
                    label = "INFLOW",
                    value = CashFlowFormatters.formatAmount(
                        amount = statement.inflow,
                        currencyCode = statement.currencyCode,
                        compact = true
                    ),
                    valueColor = colors.green,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("statement-metric-inflow")
                )
                StatementMetricCard(
                    label = "NET",
                    value = CashFlowFormatters.formatAmount(
                        amount = statement.net,
                        currencyCode = statement.currencyCode,
                        signed = abs(statement.net) > 1e-6,
                        compact = true
                    ),
                    valueColor = if (statement.net > 1e-6) colors.green else colors.inkPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("statement-metric-net")
                )
            }

            // ── Top Outflow Counterparties ──
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "TOP OUTFLOW COUNTERPARTIES",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    if (statement.topOutflowMerchants.isEmpty()) {
                        Text(
                            text = "No verified outflows in this month",
                            color = colors.inkMuted,
                            style = AppTypography.monoBody,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            statement.topOutflowMerchants.forEach { merchant ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = merchant.merchant,
                                            color = colors.inkPrimary,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.Medium
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = CashFlowFormatters.formatAmount(
                                                amount = merchant.amount,
                                                currencyCode = statement.currencyCode
                                            ),
                                            color = colors.inkPrimary,
                                            style = AppTypography.monoBody,
                                            maxLines = 1
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.surfaceRecessed)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(merchant.shareFraction)
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(colors.vermilion)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── By Account Split ──
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "BY ACCOUNT",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    if (statement.byAccount.isEmpty()) {
                        Text(
                            text = "No account activity in this month",
                            color = colors.inkMuted,
                            style = AppTypography.monoBody,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            statement.byAccount.forEachIndexed { idx, row ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = row.label,
                                            color = colors.inkPrimary,
                                            style = AppTypography.monoBodyBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (row.count == 1) "1 entry" else "${row.count} entries",
                                            color = colors.inkMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = CashFlowFormatters.formatAmount(
                                                amount = if (row.outflow > 0.0) -row.outflow else 0.0,
                                                currencyCode = statement.currencyCode,
                                                signed = row.outflow > 0.0
                                            ),
                                            color = colors.inkPrimary,
                                            style = AppTypography.monoBody,
                                            maxLines = 1
                                        )
                                        if (row.inflow > 0.0) {
                                            Text(
                                                text = CashFlowFormatters.formatAmount(
                                                    amount = row.inflow,
                                                    currencyCode = statement.currencyCode,
                                                    signed = true
                                                ),
                                                color = colors.green,
                                                style = AppTypography.timestamp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                if (idx < statement.byAccount.lastIndex) {
                                    HorizontalDivider(
                                        thickness = DirectionBRadii.hairline,
                                        color = colors.rule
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

@Composable
private fun StatementMetricCard(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier,
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                color = colors.inkMuted,
                style = AppTypography.eyebrow.copy(fontSize = 10.sp),
                maxLines = 1
            )
            Text(
                text = value,
                color = valueColor,
                style = AppTypography.amountCompact,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
