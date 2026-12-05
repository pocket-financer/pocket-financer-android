package com.pocketfinancer.ui.smsprocessing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

/**
 * Shared lightweight monitor for every visible SMS processing path. The card
 * is intentionally not clickable: optional Inspect and Stop controls are
 * independent, accessible actions and return the exact rendered target.
 */
@Composable
fun SmsPipelineActivityCard(
    model: SmsPipelineCardUiModel,
    onInspect: (SmsProcessingTarget) -> Unit,
    onStop: (SmsProcessingTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val accentColor = when (model.tone) {
        SmsPipelineTone.PROCESSING -> colors.amber
        SmsPipelineTone.SUCCESS -> colors.green
        SmsPipelineTone.ISSUE -> colors.vermilion
    }
    val containerColor = when (model.tone) {
        SmsPipelineTone.PROCESSING -> colors.surface
        SmsPipelineTone.SUCCESS -> colors.greenSoft
        SmsPipelineTone.ISSUE -> colors.vermilionSoft
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = model.accessibilityText
                liveRegion = LiveRegionMode.Polite
            },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.30f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useStackedLayout =
                maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.3f
            val controlsNeedOwnRow =
                model.stopState == SmsStopUiState.STOPPING ||
                    model.stopState == SmsStopUiState.COMMIT_UNAVAILABLE

            Column(modifier = Modifier.padding(14.dp)) {
                PipelineHeader(
                    model = model,
                    accentColor = accentColor,
                    stacked = useStackedLayout
                )

                if (model.source is SmsSourcePreview.Message) {
                    Spacer(modifier = Modifier.height(12.dp))
                    SourcePreview(
                        source = model.source,
                        accentColor = accentColor
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(
                    thickness = DirectionBRadii.hairline,
                    color = colors.rule
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (useStackedLayout) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PipelineStep(model = model, accentColor = accentColor)
                        PipelineControls(
                            model = model,
                            onInspect = onInspect,
                            onStop = onStop,
                            fillWidth = true,
                            stackControls = true
                        )
                    }
                } else if (controlsNeedOwnRow) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PipelineStep(model = model, accentColor = accentColor)
                        PipelineControls(
                            model = model,
                            onInspect = onInspect,
                            onStop = onStop,
                            fillWidth = true,
                            stackControls = false
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            PipelineStep(model = model, accentColor = accentColor)
                        }
                        PipelineControls(
                            model = model,
                            onInspect = onInspect,
                            onStop = onStop,
                            fillWidth = false,
                            stackControls = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PipelineHeader(
    model: SmsPipelineCardUiModel,
    accentColor: Color,
    stacked: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(accentColor.copy(alpha = 0.11f), RoundedCornerShape(12.dp))
                .border(
                    BorderStroke(1.dp, accentColor.copy(alpha = 0.16f)),
                    RoundedCornerShape(12.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            when (model.tone) {
                SmsPipelineTone.PROCESSING -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = accentColor,
                    strokeWidth = 2.dp
                )

                SmsPipelineTone.SUCCESS -> Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )

                SmsPipelineTone.ISSUE -> Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "ON-DEVICE PIPELINE",
                color = accentColor,
                style = AppTypography.eyebrowBold
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = model.title,
                color = PocketFinancerTheme.colors.inkPrimary,
                style = AppTypography.titleSmallBold,
                maxLines = if (stacked) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = model.detail,
                color = PocketFinancerTheme.colors.inkMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (stacked) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
            if (stacked) {
                Spacer(modifier = Modifier.height(6.dp))
                PipelineBadge(model.badge, accentColor)
            }
        }

        if (!stacked) {
            PipelineBadge(model.badge, accentColor)
        }
    }
}

@Composable
private fun PipelineBadge(label: String, accentColor: Color) {
    Text(
        text = label,
        color = accentColor,
        style = AppTypography.eyebrowBold,
        maxLines = 1,
        modifier = Modifier
            .background(accentColor.copy(alpha = 0.12f), RoundedCornerShape(100))
            .border(
                BorderStroke(1.dp, accentColor.copy(alpha = 0.16f)),
                RoundedCornerShape(100)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun SourcePreview(
    source: SmsSourcePreview.Message,
    accentColor: Color
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                colors.surfaceRecessed,
                RoundedCornerShape(12.dp)
            )
            .border(
                BorderStroke(DirectionBRadii.hairline, colors.rule),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(accentColor.copy(alpha = 0.09f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Sms,
                contentDescription = null,
                tint = accentColor.copy(alpha = 0.90f),
                modifier = Modifier.size(14.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = source.sender.ifBlank { "Unknown sender" },
                color = colors.inkPrimary,
                style = AppTypography.eyebrowBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = source.body,
                color = colors.inkMuted,
                style = AppTypography.monoBody,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PipelineStep(model: SmsPipelineCardUiModel, accentColor: Color) {
    Column {
        Text(
            text = model.stepLabel,
            color = PocketFinancerTheme.colors.inkMuted,
            style = AppTypography.eyebrow
        )
        Text(
            text = model.stepValue,
            color = accentColor,
            style = AppTypography.bodySmallBold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PipelineControls(
    model: SmsPipelineCardUiModel,
    onInspect: (SmsProcessingTarget) -> Unit,
    onStop: (SmsProcessingTarget) -> Unit,
    fillWidth: Boolean,
    stackControls: Boolean
) {
    val colors = PocketFinancerTheme.colors
    val target = model.target ?: return
    val inspectControl: (@Composable (Modifier) -> Unit)? =
        if (model.inspectState == SmsInspectUiState.AVAILABLE) {
            { controlModifier ->
                OutlinedButton(
                    onClick = { onInspect(target) },
                    modifier = controlModifier
                        .defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.inkPrimary
                    ),
                    border = BorderStroke(
                        DirectionBRadii.hairline,
                        colors.ruleStrong
                    )
                ) {
                    Text(model.inspectLabel, maxLines = 2)
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        } else {
            null
        }

    val stopControl: (@Composable (Modifier) -> Unit)? =
        if (model.stopState != SmsStopUiState.HIDDEN) {
            val stopAvailable = model.stopState == SmsStopUiState.AVAILABLE
            { controlModifier ->
                OutlinedButton(
                    onClick = { onStop(target) },
                    enabled = stopAvailable,
                    modifier = controlModifier
                        .defaultMinSize(minHeight = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.vermilion,
                        disabledContentColor = colors.inkMuted
                    ),
                    border = BorderStroke(
                        DirectionBRadii.hairline,
                        if (stopAvailable) {
                            colors.vermilion
                        } else {
                            colors.rule
                        }
                    )
                ) {
                    Icon(
                        imageVector = if (stopAvailable) {
                            Icons.Rounded.StopCircle
                        } else {
                            Icons.Rounded.HourglassTop
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        when (model.stopState) {
                            SmsStopUiState.AVAILABLE -> "Stop"
                            SmsStopUiState.STOPPING -> "Stopping safely…"
                            SmsStopUiState.COMMIT_UNAVAILABLE -> "Finishing save…"
                            SmsStopUiState.HIDDEN -> ""
                        },
                        maxLines = 2
                    )
                }
            }
        } else {
            null
        }

    if (stackControls) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End
        ) {
            inspectControl?.invoke(Modifier.fillMaxWidth())
            stopControl?.invoke(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            inspectControl?.invoke(
                if (fillWidth) Modifier.weight(1f) else Modifier
            )
            stopControl?.invoke(
                if (fillWidth) Modifier.weight(1f) else Modifier
            )
        }
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun SmsPipelineActivityCardPreview() {
    PocketFinancerTheme {
        SmsPipelineActivityCard(
            model = SmsPipelineCardUiModel(
                target = SmsProcessingTarget.ManualRecent("preview-run", "preview-sms"),
                phase = SmsPipelinePhase.PROCESSING,
                tone = SmsPipelineTone.PROCESSING,
                title = "Processing message 2 of 4",
                detail = "From VK-AMEXIN",
                badge = "LIVE",
                source = SmsSourcePreview.Message(
                    sender = "VK-AMEXIN",
                    body = "You have spent INR 89,450.75 on your card ending 9876."
                ),
                stepLabel = "CURRENT STEP",
                stepValue = "Checking message",
                inspectState = SmsInspectUiState.AVAILABLE,
                inspectLabel = "Inspect",
                stopState = SmsStopUiState.AVAILABLE,
                accessibilityText =
                    "Processing message 2 of 4. Current step: Checking message."
            ),
            onInspect = {},
            onStop = {}
        )
    }
}

@Preview(widthDp = 320, fontScale = 2f, showBackground = true)
@Composable
private fun SmsPipelineActivityCardLargeTextPreview() {
    PocketFinancerTheme {
        SmsPipelineActivityCard(
            model = historicalSmsPipelineGapUiModel(
                runId = "preview-history",
                isCancelling = true,
                isFinishing = false
            ),
            onInspect = {},
            onStop = {}
        )
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun SmsPipelineActivityCardCompletePreview() {
    PocketFinancerTheme {
        SmsPipelineActivityCard(
            model = SmsPipelineCardUiModel(
                target = SmsProcessingTarget.ManualResult("preview-result"),
                phase = SmsPipelinePhase.COMPLETE,
                tone = SmsPipelineTone.SUCCESS,
                title = "Sync complete",
                detail = "Queue: 1 saved • 1 skipped",
                badge = "DONE",
                source = SmsSourcePreview.Hidden,
                stepLabel = "LATEST RESULT",
                stepValue = "Saved to transaction ledger",
                inspectState = SmsInspectUiState.AVAILABLE,
                inspectLabel = "Inspect",
                stopState = SmsStopUiState.HIDDEN,
                accessibilityText =
                    "Sync complete. One saved and one skipped."
            ),
            onInspect = {},
            onStop = {}
        )
    }
}
