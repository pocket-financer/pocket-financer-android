package com.pocketfinancer.ui.smsprocessing

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingStage
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.hasDiagnosticSourceEvidence
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingActivity
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingStage
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

enum class LiveEngineStageStatus(val label: String) {
    DONE("DONE"),
    LIVE("LIVE"),
    WAIT("WAIT")
}

data class LiveEngineStageRow(
    val index: Int,
    val title: String,
    val description: String,
    val status: LiveEngineStageStatus
)

/**
 * Compact active-engine summary shared by Home's single ~40dp strip and
 * Transactions' single deduplicated live row.
 */
data class LiveEngineActiveSummary(
    val target: SmsProcessingTarget?,
    val senderLabel: String,
    val bodySnippet: String?,
    val position: Int,
    val total: Int,
    val stageSummary: String,
    val isActive: Boolean
) {
    val progressLabel: String
        get() = "$position/$total · $stageSummary"
}

/**
 * Maps real Android pipeline telemetry honestly onto the 4 canonical
 * Live Engine inspector stages (`DONE` / `LIVE` / `WAIT`).
 */
fun mapLiveEngineStages(model: SmsTelemetryUiModel): List<LiveEngineStageRow> {
    val promptDesc = model.activeModelName
        ?.takeIf(String::isNotBlank)
        ?.let { "$it · llama.cpp KV ready" }
        ?: "llama.cpp chat template · KV ready"

    val statuses: List<LiveEngineStageStatus> = when {
        model.content is SmsTelemetryContent.Gap -> when (model.phase) {
            SmsPipelinePhase.FINISHING -> listOf(
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.DONE,
                LiveEngineStageStatus.LIVE
            )
            SmsPipelinePhase.ISSUE -> listOf(
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT
            )
            else -> listOf(
                LiveEngineStageStatus.LIVE,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT,
                LiveEngineStageStatus.WAIT
            )
        }

        model.isActiveCandidate -> {
            val isManual = model.target is SmsProcessingTarget.ManualRecent
            when {
                model.activeStageIndex <= 0 -> {
                    if (model.filterOutcome == SmsTelemetryFilterOutcome.PASSED) {
                        listOf(
                            LiveEngineStageStatus.DONE,
                            LiveEngineStageStatus.LIVE,
                            LiveEngineStageStatus.WAIT,
                            LiveEngineStageStatus.WAIT
                        )
                    } else {
                        listOf(
                            LiveEngineStageStatus.LIVE,
                            LiveEngineStageStatus.WAIT,
                            LiveEngineStageStatus.WAIT,
                            LiveEngineStageStatus.WAIT
                        )
                    }
                }

                model.activeStageIndex == 1 -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.LIVE,
                    LiveEngineStageStatus.WAIT
                )

                model.activeStageIndex == 2 && isManual && model.phase != SmsPipelinePhase.FINISHING -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.LIVE,
                    LiveEngineStageStatus.WAIT
                )

                else -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.LIVE
                )
            }
        }

        else -> {
            val settled = telemetrySettledFacts(model.status)
            when {
                settled.upstreamCompleted && settled.ledgerVerified -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE
                )

                model.status == SmsTelemetryStatus.RETAINED_REVIEW -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE
                )

                settled.ledgerVerified -> listOf(
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.DONE
                )

                model.wasFilteredAfterAutomaticInference() -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.WAIT
                )

                model.status == SmsTelemetryStatus.FILTERED_OUT ||
                    model.status == SmsTelemetryStatus.ERROR ||
                    model.filterOutcome != null -> listOf(
                    LiveEngineStageStatus.DONE,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT
                )

                else -> listOf(
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT,
                    LiveEngineStageStatus.WAIT
                )
            }
        }
    }

    return listOf(
        LiveEngineStageRow(
            index = 0,
            title = "1 · Deterministic Prefilter",
            description = "Sender & structural signal check",
            status = statuses[0]
        ),
        LiveEngineStageRow(
            index = 1,
            title = "2 · Local Prompt & Context",
            description = promptDesc,
            status = statuses[1]
        ),
        LiveEngineStageRow(
            index = 2,
            title = "3 · Grounded Selection",
            description = "Live token decode & verbatim span match",
            status = statuses[2]
        ),
        LiveEngineStageRow(
            index = 3,
            title = "4 · Encrypted Persistence",
            description = if (model.status == SmsTelemetryStatus.RETAINED_REVIEW) {
                "Saved for review"
            } else {
                "Room atomic commit & scrub"
            },
            status = statuses[3]
        )
    )
}

fun AutomaticSmsProcessingActivity.isActiveInLiveEngine(): Boolean =
    stage in setOf(
        AutomaticSmsProcessingStage.PREPARING,
        AutomaticSmsProcessingStage.FILTERING,
        AutomaticSmsProcessingStage.LOADING_MODEL,
        AutomaticSmsProcessingStage.GENERATING,
        AutomaticSmsProcessingStage.PERSISTING
    )

/**
 * Resolves the single active on-device engine summary across historical,
 * manual recent, and automatic WorkManager pipelines. Returns `null` when idle.
 */
fun resolveActiveLiveEngineSummary(
    manualState: HomeSyncState,
    manualStartPending: Boolean,
    historicalRunId: String?,
    historicalActivity: HistoricalSmsProcessingActivity?,
    historicalCancelling: Boolean,
    historicalFinishing: Boolean,
    historicalPreparingModel: Boolean,
    automaticActivity: AutomaticSmsProcessingActivity?
): LiveEngineActiveSummary? {
    if (historicalRunId != null && !historicalPreparingModel) {
        val activity = historicalActivity
        if (activity != null) {
            val stageText = when {
                historicalCancelling -> "Stopping"
                historicalFinishing -> "Persisting"
                activity.stage == HistoricalSmsProcessingStage.FILTERING -> "Prefilter"
                activity.stage == HistoricalSmsProcessingStage.GENERATING -> "Decoding"
                else -> "Persisting"
            }
            return LiveEngineActiveSummary(
                target = SmsProcessingTarget.Historical(historicalRunId, activity.candidateKey),
                senderLabel = activity.sender.ifBlank { "Unknown sender" },
                bodySnippet = activity.body.takeIf(String::isNotBlank),
                position = activity.position,
                total = activity.total,
                stageSummary = stageText,
                isActive = true
            )
        }
        return LiveEngineActiveSummary(
            target = SmsProcessingTarget.Historical(historicalRunId, null),
            senderLabel = "Local engine",
            bodySnippet = null,
            position = 1,
            total = 1,
            stageSummary = when {
                historicalCancelling -> "Stopping"
                historicalFinishing -> "Persisting"
                else -> "Preparing"
            },
            isActive = true
        )
    }

    val manualActive = manualState.status in setOf(
        HomeSyncState.Status.SCANNING,
        HomeSyncState.Status.SYNCING,
        HomeSyncState.Status.CANCELLING
    )
    if (manualActive || manualStartPending) {
        val runId = manualState.activeRunId
        val activeItem = manualState.activeSmsPipelineItem()
        val total = manualState.queue.size.coerceAtLeast(1)
        val position = if (activeItem != null) {
            manualState.queue.indexOfFirst { it.id == activeItem.id }
                .takeIf { it >= 0 }
                ?.plus(1)
                ?: manualState.currentIndex?.plus(1)?.coerceIn(1, total)
                ?: 1
        } else {
            1
        }
        val stageText = when {
            manualState.status == HomeSyncState.Status.CANCELLING -> "Stopping"
            manualState.status == HomeSyncState.Status.SCANNING || manualStartPending -> "Scanning"
            manualState.currentStageIndex == null || manualState.currentStageIndex == 0 -> "Prefilter"
            manualState.currentStageIndex == 1 || manualState.currentStageIndex == 2 -> "Decoding"
            else -> "Persisting"
        }
        val sourceItem = activeItem?.takeIf { it.hasDiagnosticSourceEvidence() }
        val provenanceLabel = if (sourceItem != null) {
            formatAlertProvenanceLabel(
                channel = sourceItem.sourceChannel,
                appDisplayName = sourceItem.sourceAppDisplayName,
                sender = sourceItem.sender
            )
        } else {
            "Local engine"
        }
        return LiveEngineActiveSummary(
            target = runId?.let { SmsProcessingTarget.ManualRecent(it, activeItem?.id) },
            senderLabel = provenanceLabel,
            bodySnippet = sourceItem?.body,
            position = position,
            total = total,
            stageSummary = stageText,
            isActive = true
        )
    }

    val auto = automaticActivity?.takeIf { it.isActiveInLiveEngine() }
    if (auto != null) {
        val stageText = when (auto.stage) {
            AutomaticSmsProcessingStage.PREPARING,
            AutomaticSmsProcessingStage.FILTERING -> "Prefilter"
            AutomaticSmsProcessingStage.LOADING_MODEL -> "Prompt prep"
            AutomaticSmsProcessingStage.GENERATING -> "Decoding"
            AutomaticSmsProcessingStage.PERSISTING -> "Persisting"
            else -> "Processing"
        }
        return LiveEngineActiveSummary(
            target = SmsProcessingTarget.Automatic(
                claimToken = auto.owner.claimToken,
                candidateKey = auto.owner.candidateKey
            ),
            senderLabel = auto.sender.ifBlank { "Unknown sender" },
            bodySnippet = auto.body.takeIf(String::isNotBlank),
            position = 1,
            total = 1,
            stageSummary = stageText,
            isActive = true
        )
    }

    return null
}

/**
 * Home's single quiet ~40dp active-engine strip. Rendered ONLY while work is
 * running; disappears completely when idle.
 */
@Composable
fun HomeLiveEngineStrip(
    summary: LiveEngineActiveSummary,
    onInspect: (SmsProcessingTarget?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .testTag("home-live-engine-strip")
            .semantics {
                liveRegion = LiveRegionMode.Polite
                stateDescription = "Local engine active. ${summary.progressLabel}"
            },
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PulsingVermilionDot()
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Local engine active",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = summary.progressLabel,
                        color = colors.inkMuted,
                        style = AppTypography.timestamp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(DirectionBRadii.chip))
                    .background(colors.vermilionSoft)
                    .clickable(
                        role = Role.Button,
                        onClick = { onInspect(summary.target) }
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("home-live-inspect-button")
            ) {
                Text(
                    text = "Inspect →",
                    color = colors.vermilion,
                    style = AppTypography.eyebrowBold,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Transactions' single deduplicated live processing row rendered above
 * Needs Review. Opens the exact same root [LiveEngineInspectorSheet].
 */
@Composable
fun TransactionsLiveEngineRow(
    summary: LiveEngineActiveSummary,
    onInspect: (SmsProcessingTarget?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("transactions-live-engine-row")
            .semantics {
                liveRegion = LiveRegionMode.Polite
                stateDescription = "Processing ${summary.senderLabel}. ${summary.progressLabel}"
            },
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PulsingVermilionDot()
                    Text(
                        text = "PROCESSING · ${summary.senderLabel.uppercase()}",
                        color = colors.inkPrimary,
                        style = AppTypography.eyebrowBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                        .background(colors.vermilionSoft)
                        .clickable(
                            role = Role.Button,
                            onClick = { onInspect(summary.target) }
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("transactions-live-tokens-button")
                ) {
                    Text(
                        text = "Live Tokens →",
                        color = colors.vermilion,
                        style = AppTypography.eyebrowBold,
                        maxLines = 1
                    )
                }
            }

            summary.bodySnippet?.let { snippet ->
                Text(
                    text = snippet,
                    color = colors.inkMuted,
                    style = AppTypography.monoBody,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = summary.progressLabel,
                    color = colors.inkMuted,
                    style = AppTypography.timestamp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "100% On-device",
                    color = colors.inkMuted,
                    style = AppTypography.timestamp,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Single canonical root modal sheet for inspecting on-device SMS extraction
 * from either Home or Transactions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveEngineInspectorSheet(
    model: SmsTelemetryUiModel,
    position: Int = 1,
    total: Int = 1,
    onStop: (SmsProcessingTarget) -> Unit,
    onClose: () -> Unit
) {
    val colors = PocketFinancerTheme.colors

    ModalBottomSheet(
        onDismissRequest = onClose,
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
        val contentKey = when (val content = model.content) {
            is SmsTelemetryContent.Candidate -> content.candidateKey
            is SmsTelemetryContent.Gap -> "gap:${model.target.runId}"
        }
        key(contentKey) {
            LiveEngineInspectorContent(
                model = model,
                position = position,
                total = total,
                onStop = onStop,
                onClose = onClose
            )
        }
    }
}

@Composable
fun LiveEngineInspectorContent(
    model: SmsTelemetryUiModel,
    position: Int = 1,
    total: Int = 1,
    onStop: (SmsProcessingTarget) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val stages = mapLiveEngineStages(model)
    val safeTotal = total.coerceAtLeast(1)
    val safePosition = position.coerceIn(1, safeTotal)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .testTag("live-engine-inspector-sheet")
    ) {
        // ── Sheet Header ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            ) {
                PulsingVermilionDot()
                Column {
                    Text(
                        text = "Live Engine Inspector",
                        color = colors.inkPrimary,
                        style = AppTypography.titleSmallBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "SINGLE CANONICAL SHEET · ANDROID",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                    .clickable(
                        role = Role.Button,
                        onClick = onClose
                    )
                    .semantics { contentDescription = "Close Live Engine Inspector" }
                    .testTag("live-inspector-close"),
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
            // ── Source SMS Card ──
            InspectorSourceCard(
                model = model,
                position = safePosition,
                total = safeTotal
            )

            // ── 4-Stage Pipeline Card ──
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live-inspector-stages"),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    stages.forEachIndexed { idx, stage ->
                        val statusColor = when (stage.status) {
                            LiveEngineStageStatus.DONE -> colors.green
                            LiveEngineStageStatus.LIVE -> colors.vermilion
                            LiveEngineStageStatus.WAIT -> colors.inkMuted
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("live-inspector-stage-${stage.index}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stage.title,
                                    color = colors.inkPrimary,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                                Text(
                                    text = stage.description,
                                    color = colors.inkMuted,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = MaterialTheme.typography.bodySmall.fontFamily
                                    )
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stage.status.label,
                                color = statusColor,
                                style = AppTypography.eyebrowBold.copy(fontSize = 10.sp),
                                maxLines = 1
                            )
                        }
                        if (idx < stages.lastIndex) {
                            HorizontalDivider(
                                thickness = DirectionBRadii.hairline,
                                color = colors.rule
                            )
                        }
                    }
                }
            }

            // ── Live Decoded Tokens Terminal Box ──
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LIVE DECODED TOKENS",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow
                    )
                    Text(
                        text = model.performanceText ?: "On-device · llama.cpp",
                        color = colors.inkMuted,
                        style = AppTypography.timestamp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val streamedContent = when {
                    model.cumulativeStructuredOutput.isNotEmpty() ->
                        model.cumulativeStructuredOutput.withLiveOutputTruncationNotice(
                            model.jsonOutputTruncated
                        )
                    model.decodedTokenDelta.isNotEmpty() -> model.decodedTokenDelta
                    else -> "Waiting for decode stage…"
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp)
                        .background(
                            colors.surfaceRecessed,
                            RoundedCornerShape(DirectionBRadii.row)
                        )
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.row)
                        )
                        .padding(12.dp)
                        .testTag("live-inspector-token-box")
                ) {
                    Text(
                        text = streamedContent,
                        color = colors.inkPrimary,
                        style = AppTypography.monoBody
                    )
                }
            }

            // ── Stop Active Sync (only when stoppable / in stop transition) ──
            if (model.stopState != SmsStopUiState.HIDDEN) {
                val enabled = model.stopState == SmsStopUiState.AVAILABLE
                val label = when (model.stopState) {
                    SmsStopUiState.AVAILABLE -> "Stop Active Sync"
                    SmsStopUiState.STOPPING -> "Stopping safely…"
                    SmsStopUiState.COMMIT_UNAVAILABLE ->
                        "Stop unavailable during final commit"
                    SmsStopUiState.HIDDEN -> ""
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(DirectionBRadii.row))
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClick = { onStop(model.target) }
                        )
                        .testTag("live-inspector-stop"),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(
                        DirectionBRadii.hairline,
                        if (enabled) colors.rule else colors.rule
                    ),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (enabled) colors.vermilion else colors.inkMuted,
                            style = AppTypography.eyebrowBold.copy(fontSize = 12.sp),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorSourceCard(
    model: SmsTelemetryUiModel,
    position: Int,
    total: Int
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live-inspector-source-card"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (val content = model.content) {
                is SmsTelemetryContent.Gap -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SOURCE · PREPARING",
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow
                        )
                        Text(
                            text = "ALERT $position/$total",
                            color = colors.inkMuted,
                            style = AppTypography.timestamp
                        )
                    }
                    Text(
                        text = content.title,
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = content.detail,
                        color = colors.inkMuted,
                        style = AppTypography.monoBody
                    )
                }

                is SmsTelemetryContent.Candidate -> {
                    when (val source = content.source) {
                        is SmsTelemetrySource.Available -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SOURCE · ${source.sender.ifBlank { "Unknown sender" }}",
                                    color = colors.inkMuted,
                                    style = AppTypography.eyebrow,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "ALERT $position/$total",
                                    color = colors.inkMuted,
                                    style = AppTypography.timestamp,
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = source.body,
                                color = colors.inkPrimary,
                                style = AppTypography.monoBody
                            )
                        }

                        is SmsTelemetrySource.Unavailable -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SOURCE · UNAVAILABLE",
                                    color = colors.inkMuted,
                                    style = AppTypography.eyebrow
                                )
                                Text(
                                    text = "ALERT $position/$total",
                                    color = colors.inkMuted,
                                    style = AppTypography.timestamp
                                )
                            }
                            Text(
                                text = source.detail,
                                color = colors.inkMuted,
                                style = AppTypography.monoBody
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PulsingVermilionDot(modifier: Modifier = Modifier) {
    val colors = PocketFinancerTheme.colors
    val transition = rememberInfiniteTransition(label = "vermilionPulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "vermilionPulseAlpha"
    )
    Box(
        modifier = modifier
            .size(8.dp)
            .alpha(alpha)
            .background(colors.vermilion, CircleShape)
    )
}
