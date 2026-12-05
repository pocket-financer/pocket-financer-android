package com.pocketfinancer.ui.home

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import kotlin.math.abs

private val HEATMAP_CELL_SIZE = 14.dp
private val HEATMAP_CELL_GAP = 3.dp
private val HEATMAP_MONTH_HEADER_HEIGHT = 22.dp
private val HEATMAP_GRID_TOTAL_HEIGHT =
    HEATMAP_MONTH_HEADER_HEIGHT + (HEATMAP_CELL_SIZE * 7) + (HEATMAP_CELL_GAP * 6)

@Composable
fun CashFlowHeatmapCard(
    state: CashFlowHeatmapState,
    onSelectMode: (HeatmapMode) -> Unit,
    onSelectCurrency: (String) -> Unit,
    onDayClick: (String) -> Unit,
    onResetDay: () -> Unit,
    onMonthClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    var currencyMenuExpanded by remember { mutableStateOf(false) }

    val heroText: String
    val heroColor: Color
    val heroSubLabel: String
    when (state.mode) {
        HeatmapMode.OUT -> {
            heroText = CashFlowFormatters.formatAmount(
                amount = if (state.heroOutflow > 0.0) -state.heroOutflow else 0.0,
                currencyCode = state.activeCurrency,
                signed = state.heroOutflow > 0.0
            )
            heroColor = colors.inkPrimary
            heroSubLabel = "Outflow"
        }

        HeatmapMode.IN -> {
            heroText = CashFlowFormatters.formatAmount(
                amount = state.heroInflow,
                currencyCode = state.activeCurrency,
                signed = state.heroInflow > 0.0
            )
            heroColor = colors.green
            heroSubLabel = "Inflow"
        }

        HeatmapMode.NET -> {
            heroText = CashFlowFormatters.formatAmount(
                amount = state.heroNet,
                currencyCode = state.activeCurrency,
                signed = abs(state.heroNet) > 1e-6
            )
            heroColor = if (state.heroNet > 1e-6) colors.green else colors.inkPrimary
            heroSubLabel = "Net cash flow"
        }
    }

    val compactInflow = CashFlowFormatters.formatAmount(
        amount = state.heroInflow,
        currencyCode = state.activeCurrency,
        compact = true
    )
    val compactOutflow = CashFlowFormatters.formatAmount(
        amount = state.heroOutflow,
        currencyCode = state.activeCurrency,
        compact = true
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("cash-flow-heatmap-card"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.card),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ── Top Row: Context Label + Optional Currency Pill + Out | In | Net ──
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = state.contextLabel,
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .testTag("heatmap-context-label")
                        )
                        if (state.selectedDayIso != null) {
                            Text(
                                text = "Reset",
                                color = colors.vermilion,
                                style = AppTypography.eyebrow.copy(
                                    textDecoration = TextDecoration.Underline
                                ),
                                maxLines = 1,
                                modifier = Modifier
                                    .clickable(role = Role.Button, onClick = onResetDay)
                                    .padding(horizontal = 2.dp, vertical = 2.dp)
                                    .testTag("heatmap-reset-day")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.showCurrencyPicker) {
                            Box {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                                        .background(colors.surfaceRecessed)
                                        .border(
                                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                                            RoundedCornerShape(DirectionBRadii.chip)
                                        )
                                        .clickable(
                                            role = Role.DropdownList,
                                            onClick = { currencyMenuExpanded = true }
                                        )
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("heatmap-currency-pill"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${state.activeCurrency} ▾",
                                        color = colors.inkPrimary,
                                        style = AppTypography.eyebrowBold,
                                        maxLines = 1
                                    )
                                }
                                DropdownMenu(
                                    expanded = currencyMenuExpanded,
                                    onDismissRequest = { currencyMenuExpanded = false },
                                    modifier = Modifier.background(colors.surface)
                                ) {
                                    state.availableCurrencies.forEach { code ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = code,
                                                    color = if (code == state.activeCurrency) {
                                                        colors.vermilion
                                                    } else {
                                                        colors.inkPrimary
                                                    },
                                                    style = AppTypography.eyebrowBold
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

                        HeatmapModeSwitch(
                            activeMode = state.mode,
                            onSelectMode = onSelectMode
                        )
                    }
                }

                // ── Full-Width Hero Amount ──
                Text(
                    text = heroText,
                    color = heroColor,
                    style = AppTypography.amountHero.copy(
                        fontSize = 28.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("heatmap-hero-amount")
                )

                // ── Single-Line Non-Wrapping Breakdown ──
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = heroSubLabel,
                        color = colors.inkMuted,
                        style = AppTypography.monoBody,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "↑ $compactInflow",
                        color = colors.green,
                        style = AppTypography.monoBody,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("heatmap-hero-inflow")
                    )
                    Text(
                        text = "↓ $compactOutflow",
                        color = colors.vermilion,
                        style = AppTypography.monoBody,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("heatmap-hero-outflow")
                    )
                }
            }

            HorizontalDivider(
                thickness = DirectionBRadii.hairline,
                color = colors.rule
            )

            // ── Heatmap Grid: Pinned Weekday Rail + Scrollable Month Blocks ──
            val scrollState = rememberScrollState()
            LaunchedEffect(state.monthBlocks.size, state.activeCurrency) {
                scrollState.scrollTo(scrollState.maxValue)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                // Pinned Mon-Sun weekday rail (M, W, F, S)
                Column(
                    modifier = Modifier.padding(top = HEATMAP_MONTH_HEADER_HEIGHT, bottom = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(HEATMAP_CELL_GAP)
                ) {
                    listOf("M", "", "W", "", "F", "", "S").forEach { dayLabel ->
                        Box(
                            modifier = Modifier.height(HEATMAP_CELL_SIZE),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = dayLabel,
                                color = colors.inkMuted,
                                style = AppTypography.eyebrow.copy(
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }

                // Horizontally scrollable month columns anchored to right edge (Today)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(scrollState)
                        .padding(vertical = 2.dp)
                        .testTag("heatmap-scroller"),
                    verticalAlignment = Alignment.Top
                ) {
                    state.monthBlocks.forEachIndexed { monthIndex, block ->
                        if (monthIndex > 0) {
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .width(DirectionBRadii.hairline)
                                    .height(HEATMAP_GRID_TOTAL_HEIGHT)
                                    .background(colors.ruleStrong)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }

                        Column {
                            // Clickable uppercase mono month header (MON ↗)
                            Box(
                                modifier = Modifier
                                    .height(HEATMAP_MONTH_HEADER_HEIGHT)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = { onMonthClick(block.monthKey) }
                                    )
                                    .semantics {
                                        contentDescription = "Open ${block.fullLabel} monthly statement"
                                    }
                                    .testTag("heatmap-month-${block.monthKey}"),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = "${block.label} ↗",
                                    color = colors.inkMuted,
                                    style = AppTypography.eyebrowBold,
                                    maxLines = 1
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(HEATMAP_CELL_GAP)
                            ) {
                                block.weeks.forEach { week ->
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(HEATMAP_CELL_GAP)
                                    ) {
                                        week.forEach { isoDate ->
                                            if (isoDate == null) {
                                                Spacer(modifier = Modifier.size(HEATMAP_CELL_SIZE))
                                            } else {
                                                HeatmapDayTile(
                                                    isoDate = isoDate,
                                                    style = state.cellStyleFor(isoDate),
                                                    isToday = isoDate == state.todayIso,
                                                    isSelected = isoDate == state.selectedDayIso,
                                                    onClick = { onDayClick(isoDate) }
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

            // ── Legend Footer ──
            HeatmapLegendFooter(mode = state.mode)
        }
    }
}

@Composable
private fun HeatmapModeSwitch(
    activeMode: HeatmapMode,
    onSelectMode: (HeatmapMode) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(DirectionBRadii.chip))
            .background(colors.surfaceRecessed)
            .border(
                BorderStroke(DirectionBRadii.hairline, colors.rule),
                RoundedCornerShape(DirectionBRadii.chip)
            )
            .padding(2.dp)
            .testTag("heatmap-mode-switch"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeatmapMode.entries.forEach { mode ->
            val selected = mode == activeMode
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) colors.surface else Color.Transparent)
                    .clickable(
                        role = Role.Tab,
                        onClick = { onSelectMode(mode) }
                    )
                    .semantics { this.selected = selected }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("heatmap-mode-${mode.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.label,
                    color = if (selected) colors.inkPrimary else colors.inkMuted,
                    style = if (selected) AppTypography.eyebrowBold else AppTypography.eyebrow,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun HeatmapDayTile(
    isoDate: String,
    style: HeatmapCellStyle,
    isToday: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val fillColor = when (style.tone) {
        HeatmapCellTone.EMPTY,
        HeatmapCellTone.BALANCED -> colors.heatmapEmpty
        HeatmapCellTone.OUTFLOW -> colors.outflowHeatmapColor(style.level)
        HeatmapCellTone.INFLOW -> colors.inflowHeatmapColor(style.level)
    }
    val cellShape = RoundedCornerShape(DirectionBRadii.heatmapCell)

    Box(
        modifier = Modifier
            .size(HEATMAP_CELL_SIZE)
            .drawBehind {
                if (isSelected) {
                    val gapPx = 1.5.dp.toPx()
                    val ringStrokePx = 1.5.dp.toPx()
                    val radiusPx = (DirectionBRadii.heatmapCell + 1.5.dp).toPx()
                    drawRoundRect(
                        color = colors.canvas,
                        topLeft = Offset(-gapPx, -gapPx),
                        size = Size(size.width + gapPx * 2f, size.height + gapPx * 2f),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(width = gapPx * 2f)
                    )
                    drawRoundRect(
                        color = colors.inkPrimary,
                        topLeft = Offset(-(gapPx + ringStrokePx / 2f), -(gapPx + ringStrokePx / 2f)),
                        size = Size(
                            size.width + (gapPx + ringStrokePx / 2f) * 2f,
                            size.height + (gapPx + ringStrokePx / 2f) * 2f
                        ),
                        cornerRadius = CornerRadius(radiusPx + 1.dp.toPx(), radiusPx + 1.dp.toPx()),
                        style = Stroke(width = ringStrokePx)
                    )
                }
            }
            .clip(cellShape)
            .background(fillColor)
            .then(
                if (isToday && !isSelected) {
                    Modifier.border(
                        BorderStroke(1.5.dp, colors.inkPrimary),
                        cellShape
                    )
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (isToday) "Today $isoDate" else isoDate
                selected = isSelected
            }
            .testTag("heatmap-day-$isoDate"),
        contentAlignment = Alignment.Center
    ) {
        if (style.balanced) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .border(BorderStroke(1.dp, colors.ruleStrong), CircleShape)
            )
        }
    }
}

@Composable
private fun HeatmapLegendFooter(mode: HeatmapMode) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Tap day · Tap month",
            color = colors.inkMuted,
            style = AppTypography.timestamp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (mode == HeatmapMode.NET) {
                Text("Out", color = colors.inkMuted, style = AppTypography.timestamp, maxLines = 1)
                LegendSwatch(colors.heatmapOut4)
                LegendSwatch(colors.heatmapOut2)
                LegendSwatch(colors.heatmapEmpty)
                LegendSwatch(colors.heatmapIn2)
                LegendSwatch(colors.heatmapIn4)
                Text("In", color = colors.inkMuted, style = AppTypography.timestamp, maxLines = 1)
            } else {
                Text("Less", color = colors.inkMuted, style = AppTypography.timestamp, maxLines = 1)
                LegendSwatch(colors.heatmapEmpty)
                if (mode == HeatmapMode.OUT) {
                    LegendSwatch(colors.heatmapOut1)
                    LegendSwatch(colors.heatmapOut2)
                    LegendSwatch(colors.heatmapOut3)
                    LegendSwatch(colors.heatmapOut4)
                } else {
                    LegendSwatch(colors.heatmapIn1)
                    LegendSwatch(colors.heatmapIn2)
                    LegendSwatch(colors.heatmapIn3)
                    LegendSwatch(colors.heatmapIn4)
                }
                Text("More", color = colors.inkMuted, style = AppTypography.timestamp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LegendSwatch(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(color)
    )
}
